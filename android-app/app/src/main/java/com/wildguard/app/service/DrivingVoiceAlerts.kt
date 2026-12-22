package com.wildguard.app.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.wildguard.app.R
import com.wildguard.app.ai.AssessedEncounter
import com.wildguard.app.ai.HazardLevel
import com.wildguard.app.ai.VoiceAlertGate
import com.wildguard.app.ai.VoiceAlertPolicy
import java.util.Locale

/** Bundled speech; all playback/focus state is owned by the main thread. */
class DrivingVoiceAlerts(context: Context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val preferences = appContext.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE)
    private val gate = VoiceAlertGate()
    private var player: MediaPlayer? = null
    private var activeLevel: HazardLevel? = null
    private var closed = false
    private var timeout: Runnable? = null
    private var hasFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var generation = 0L
    private var diagnostic = "Offline clips ready. No speech engine needed."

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

    init { preferences.registerOnSharedPreferenceChangeListener(listener) }

    private fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) stopPlayback("Voice alerts muted.") else gate.reset()
    }

    fun toggle(): Boolean {
        if (closed) return false
        setEnabled(!enabled)
        preferences.edit().putBoolean("enabled", enabled).apply()
        return enabled
    }

    /** A test clip is never recorded as a detection and does not change the alert gate. */
    fun testSpeech() {
        if (closed) return
        if (!enabled) { report("Voice alerts are muted."); return }
        if (player != null) { report("A clip is already playing."); return }
        play(R.raw.wg_test_voice, HazardLevel.OBSERVATION, true)
    }

    fun offer(encounters: List<AssessedEncounter>) {
        val candidate = VoiceAlertPolicy.select(encounters) ?: return
        val offeredAt = SystemClock.elapsedRealtime()
        main.post {
            val now = SystemClock.elapsedRealtime()
            if (closed || !enabled || now - offeredAt > 3000L) return@post
            if (!gate.canSpeak(candidate.level, now, activeLevel)) return@post
            if (player != null) stopPlayback(null)
            if (play(resourceFor(candidate.label, candidate.level), candidate.level, false)) {
                gate.markSpoken(candidate.level, now)
            }
        }
    }

    private fun attributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(if (preferences.getBoolean("media_route", true))
            AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun play(resource: Int, level: HazardLevel, test: Boolean): Boolean {
        val manager = audio ?: run { report("Audio service unavailable."); return false }
        if (preferences.getBoolean("media_route", true) &&
            (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || manager.isStreamMute(AudioManager.STREAM_MUSIC))) {
            report("Media volume muted. Raise media volume and retry.")
            return false
        }
        val attrs = attributes()
        if (!requestFocus(attrs)) { report("Audio focus denied. Try again while app is visible."); return false }
        return try {
            val sessionId = manager.generateAudioSessionId().coerceAtLeast(0)
            val fresh = MediaPlayer.create(appContext, resource, attrs, sessionId)
                ?: error("MediaPlayer could not open bundled clip")
            player = fresh
            activeLevel = level
            fresh.setOnCompletionListener { completed ->
                if (player === completed) stopPlayback(if (test) "Clip finished. Did you hear it?" else "Offline clip finished.")
            }
            fresh.setOnErrorListener { failed, what, extra ->
                if (player === failed) stopPlayback("Audio playback error ($what/$extra).")
                true
            }
            fresh.setVolume(1f, 1f)
            fresh.start()
            report(if (test) "Playing bundled test clip…" else "Playing offline alert…")
            timeout = Runnable { if (player === fresh) stopPlayback("Playback timed out.") }.also {
                main.postDelayed(it, 9000L)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Bundled playback failed", e)
            stopPlayback("Offline clip failed to play (${e.javaClass.simpleName}).")
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(attrs: AudioAttributes): Boolean {
        val manager = audio ?: return false
        val epoch = ++generation
        val callback = AudioManager.OnAudioFocusChangeListener { change ->
            if (change < 0) main.post {
                if (epoch == generation && hasFocus) stopPlayback("Audio interrupted by another app.")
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

    @Suppress("DEPRECATION")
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

    private fun stopPlayback(message: String?) {
        val old = player
        player = null
        activeLevel = null
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        try { old?.release() }
        catch (e: Exception) { Log.w(TAG, "Player release failed", e) }
        finally { releaseFocus() }
        if (message != null) report(message)
    }

    fun close() {
        if (closed) return
        closed = true
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        stopPlayback(null)
        onDiagnostic = null
    }

    private fun resourceFor(label: String, level: HazardLevel): Int {
        val index = when (label.trim().lowercase(Locale.ROOT)) {
            "cow" -> 0; "monkey" -> 1; "tapir" -> 2; "dog" -> 3
            "person", "human" -> 4; "deer" -> 5; else -> 6
        }
        return when (level) {
            HazardLevel.OBSERVATION -> OBSERVATION[index]
            HazardLevel.ELEVATED -> ELEVATED[index]
            HazardLevel.HIGH -> HIGH[index]
        }
    }

    companion object {
        private const val TAG = "DrivingVoiceAlerts"
        private val OBSERVATION = intArrayOf(R.raw.wg_observation_cow, R.raw.wg_observation_monkey,
            R.raw.wg_observation_tapir, R.raw.wg_observation_dog, R.raw.wg_observation_person,
            R.raw.wg_observation_deer, R.raw.wg_observation_unknown)
        private val ELEVATED = intArrayOf(R.raw.wg_elevated_cow, R.raw.wg_elevated_monkey,
            R.raw.wg_elevated_tapir, R.raw.wg_elevated_dog, R.raw.wg_elevated_person,
            R.raw.wg_elevated_deer, R.raw.wg_elevated_unknown)
        private val HIGH = intArrayOf(R.raw.wg_high_cow, R.raw.wg_high_monkey,
            R.raw.wg_high_tapir, R.raw.wg_high_dog, R.raw.wg_high_person,
            R.raw.wg_high_deer, R.raw.wg_high_unknown)
    }
}
