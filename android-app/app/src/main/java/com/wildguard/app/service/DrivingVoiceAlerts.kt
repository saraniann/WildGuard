package com.wildguard.app.service

import android.content.Context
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
import com.wildguard.app.ai.VoiceAlert
import com.wildguard.app.ai.VoiceAlertGate
import com.wildguard.app.ai.VoiceAlertPolicy
import java.util.Locale

/**
 * Service-owned speech controller. All TTS and audio-focus state is confined to the main thread.
 * Normal notifications remain independent of speech availability, volume and permissions.
 */
class DrivingVoiceAlerts(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val preferences = appContext.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val gate = VoiceAlertGate()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var closed = false
    private var current: VoiceAlert? = null
    private var currentId: String? = null
    private var nextId = 0L
    private var hasFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var activeFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var focusGeneration = 0L
    private var pending: Pair<VoiceAlert, Long>? = null
    private var timeout: Runnable? = null

    @Volatile
    var enabled: Boolean = preferences.getBoolean("enabled", true)
        private set

    init {
        // Deferring even an immediate initialization callback ensures tts is assigned first.
        try {
            tts = TextToSpeech(appContext) { status -> main.post { onInitialized(status) } }
        } catch (e: Exception) {
            failed = true
            Log.w(TAG, "Speech engine unavailable", e)
        }
    }

    private fun onInitialized(status: Int) {
        if (closed) return
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            pending = null
            Log.w(TAG, "Speech initialization failed")
            return
        }
        try {
            // Use an installed English voice that does not require a network connection.
            val voice = engine.voices.orEmpty()
                .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                .sortedByDescending { it.locale.country == Locale.getDefault().country }
                .firstOrNull()
            if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
                failed = true
                pending = null
                Log.w(TAG, "No installed offline English speech voice; notifications remain active")
                return
            }
            engine.setAudioAttributes(attributes)
            engine.setSpeechRate(1.0f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    main.post { finish(utteranceId) }
                }
                @Deprecated("Legacy callback")
                override fun onError(utteranceId: String?) {
                    main.post { finish(utteranceId) }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    main.post { finish(utteranceId) }
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    main.post { finish(utteranceId) }
                }
            })
            ready = true
            val deferred = pending
            pending = null
            if (deferred != null && enabled && SystemClock.elapsedRealtime() - deferred.second <= 3000L) {
                play(deferred.first)
            }
        } catch (e: Exception) {
            failed = true
            ready = false
            pending = null
            Log.w(TAG, "Speech configuration failed", e)
        }
    }

    /** Called from the camera analyzer. Choose one notification-worthy encounter per frame. */
    fun offer(encounters: List<AssessedEncounter>) {
        val candidate = VoiceAlertPolicy.select(encounters) ?: return
        val offeredAt = SystemClock.elapsedRealtime()
        main.post {
            val now = SystemClock.elapsedRealtime()
            if (closed || !enabled || failed || now - offeredAt > 3000L) return@post
            if (!ready) {
                val existing = pending
                if (existing == null || now - existing.second > 3000L ||
                    candidate.level.ordinal >= existing.first.level.ordinal) {
                    pending = candidate to offeredAt
                }
                return@post
            }
            play(candidate)
        }
    }

    // Called on the main thread by service notification actions.
    fun toggle(): Boolean {
        if (closed) return false
        enabled = !enabled
        preferences.edit().putBoolean("enabled", enabled).apply()
        pending = null
        if (!enabled) stopSpeech()
        else gate.reset()
        return enabled
    }

    private fun play(candidate: VoiceAlert) {
        val engine = tts ?: return
        if (!enabled || closed || !ready || failed) return
        val now = SystemClock.elapsedRealtime()
        if (!gate.canSpeak(candidate.level, now, current?.level)) return
        if (current != null) stopSpeech()
        if (!requestFocus()) {
            Log.d(TAG, "Audio focus unavailable; retaining visual alert only")
            return
        }
        val id = "wildguard-speech-${++nextId}"
        current = candidate
        currentId = id
        try {
            val result = engine.speak(candidate.message, TextToSpeech.QUEUE_FLUSH, null, id)
            if (result != TextToSpeech.SUCCESS) {
                finish(id)
                return
            }
            gate.markSpoken(candidate.level, now)
            // Bound the lifetime even if a TTS engine never sends its completion callback.
            timeout = Runnable { if (currentId == id) stopSpeech() }.also {
                main.postDelayed(it, 8000L)
            }
            Log.d(TAG, "Voice alert: ${candidate.level} ${candidate.label}")
        } catch (e: Exception) {
            Log.w(TAG, "Unable to speak alert", e)
            stopSpeech()
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        val manager = audio ?: return false
        val generation = ++focusGeneration
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change < 0) main.post {
                if (generation == focusGeneration && hasFocus) stopSpeech()
            }
        }
        activeFocusListener = listener
        return try {
            val result = if (Build.VERSION.SDK_INT >= 26) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(listener, main)
                    .build()
                focusRequest = request
                manager.requestAudioFocus(request)
            } else {
                manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
            hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!hasFocus) {
                focusRequest = null
                activeFocusListener = null
            }
            hasFocus
        } catch (e: Exception) {
            hasFocus = false
            focusRequest = null
            activeFocusListener = null
            Log.w(TAG, "Audio focus request failed", e)
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseFocus() {
        if (!hasFocus) return
        hasFocus = false
        focusGeneration++
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest?.let { audio?.abandonAudioFocusRequest(it) }
            } else activeFocusListener?.let { audio?.abandonAudioFocus(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to release audio focus", e)
        } finally {
            focusRequest = null
            activeFocusListener = null
        }
    }

    private fun finish(id: String?) {
        if (id == null || id != currentId) return
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        current = null
        currentId = null
        releaseFocus()
    }

    private fun stopSpeech() {
        val id = currentId
        currentId = null
        current = null
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        try {
            if (id != null) tts?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to stop speech", e)
        } finally {
            releaseFocus()
        }
    }

    // Service lifecycle callback, on the main thread.
    fun close() {
        if (closed) return
        closed = true
        pending = null
        stopSpeech()
        try {
            tts?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to close speech engine", e)
        }
        tts = null
        ready = false
    }

    companion object {
        private const val TAG = "DrivingVoiceAlerts"
    }
}
