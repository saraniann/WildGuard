package com.wildguard.app.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.wildguard.app.ai.AssessedEncounter
import com.wildguard.app.ai.HazardLevel
import com.wildguard.app.ai.VoiceAlertGate
import com.wildguard.app.ai.VoiceAlertPolicy
import java.util.Locale

class DrivingVoiceAlerts(context: Context) : TextToSpeech.OnInitListener {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val preferences = appContext.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE)
    private val gate = VoiceAlertGate()
    private var tts: TextToSpeech? = null
    private var activeLevel: HazardLevel? = null
    private var closed = false
    private var hasFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var generation = 0L
    private var diagnostic = "TTS initializing..."
    private var ttsReady = false

    @Volatile
    var enabled: Boolean = preferences.getBoolean("enabled", true)
        private set

    var onDiagnostic: ((String) -> Unit)? = null
        set(value) {
            field = value
            value?.invoke(diagnostic)
        }

    private fun report(message: String) {
        diagnostic = message
        Log.d(TAG, message)
        onDiagnostic?.invoke(message)
    }

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == "enabled") main.post {
            if (!closed) setEnabled(prefs.getBoolean("enabled", true))
        }
    }

    init {
        preferences.registerOnSharedPreferenceChangeListener(listener)
        tts = TextToSpeech(appContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    main.post {
                        activeLevel = null
                        releaseFocus()
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    main.post {
                        activeLevel = null
                        releaseFocus()
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    main.post {
                        activeLevel = null
                        releaseFocus()
                    }
                }
            })
            ttsReady = true
            report("TTS ready.")
        } else {
            report("TTS initialization failed.")
        }
    }

    private fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) {
            tts?.stop()
            activeLevel = null
            releaseFocus()
            report("Voice alerts muted.")
        } else {
            gate.reset()
        }
    }

    fun toggle(): Boolean {
        if (closed) return false
        setEnabled(!enabled)
        preferences.edit().putBoolean("enabled", enabled).apply()
        return enabled
    }

    fun testSpeech() {
        if (closed) return
        if (!enabled) { report("Voice alerts are muted."); return }
        if (!ttsReady) { report("TTS not ready yet."); return }
        speakWithChime("Test alert. WildGuard is active.")
    }

    fun offer(encounters: List<AssessedEncounter>) {
        val candidate = VoiceAlertPolicy.select(encounters) ?: return
        val offeredAt = SystemClock.elapsedRealtime()
        main.post {
            val now = SystemClock.elapsedRealtime()
            if (closed || !enabled || now - offeredAt > 3000L) return@post
            if (!gate.canSpeak(candidate.level, now, activeLevel)) return@post
            if (!ttsReady) { report("TTS not ready."); return@post }
            if (speakWithChime(candidate.message)) {
                activeLevel = candidate.level
                gate.markSpoken(candidate.level, now)
            }
        }
    }

    private fun speakWithChime(message: String): Boolean {

        val manager = audio ?: run {
            report("Audio service unavailable.")
            return false
        }

        val engine = tts ?: run {
            report("Speech engine unavailable.")
            return false
        }

        val mediaRoute = preferences.getBoolean(
            "media_route", true
        )

        if (mediaRoute &&
            (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
                manager.isStreamMute(AudioManager.STREAM_MUSIC))
        ) {
            report("Media volume muted. Raise media volume and retry.")
            return false
        }

        val attrs = AudioAttributes.Builder()
            .setUsage(
                if (mediaRoute) AudioAttributes.USAGE_MEDIA
                else AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        if (!requestFocus(attrs)) {
            report("Audio focus denied. Try again while app is visible.")
            return false
        }

        return try {
            val result = engine.speak(
                message,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "wg-alert"
            )

            if (result == TextToSpeech.SUCCESS) {
                report("Speech queued: $message")
                true
            } else {
                activeLevel = null
                releaseFocus()
                report("Unable to queue speech.")
                false
            }
        } catch (e: Exception) {
            activeLevel = null
            releaseFocus()
            Log.w(TAG, "Speech request failed", e)
            report("Speech request failed.")
            false
        }
    }

    private fun requestFocus(attrs: AudioAttributes): Boolean {
        val manager = audio ?: return false
        val epoch = ++generation
        val callback = AudioManager.OnAudioFocusChangeListener { change ->
            if (change < 0) main.post {
                if (epoch == generation && hasFocus) {
                    tts?.stop()
                    report("Audio interrupted by another app.")
                }
            }
        }
        focusListener = callback
        return try {
            val result = if (Build.VERSION.SDK_INT >= 26) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs).setOnAudioFocusChangeListener(callback, main).build()
                focusRequest = request
                manager.requestAudioFocus(request)
            } else manager.requestAudioFocus(callback, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) { focusRequest = null; focusListener = null }
            hasFocus
        } catch (e: Exception) {
            Log.w(TAG, "Focus request failed", e)
            hasFocus = false; focusRequest = null; focusListener = null
            false
        }
    }

    private fun releaseFocus() {
        if (!hasFocus) return
        hasFocus = false
        generation++
        try {
            if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { audio?.abandonAudioFocusRequest(it) }
            else focusListener?.let { audio?.abandonAudioFocus(it) }
        } catch (e: Exception) { Log.w(TAG, "Focus release failed", e) }
        finally { focusRequest = null; focusListener = null }
    }

    fun close() {
        if (closed) return
        closed = true
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        tts?.stop()
        tts?.shutdown()
        tts = null
        releaseFocus()
        onDiagnostic = null
    }

    companion object {
        private const val TAG = "DrivingVoiceAlerts"
    }
}