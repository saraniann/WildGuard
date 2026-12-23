package com.wildguard.app.ai

/** Speech supplements notifications for alert-eligible encounters. */
data class VoiceAlert(val label: String, val level: HazardLevel, val score: Int, val message: String)

object VoiceAlertPolicy {
    fun select(encounters: List<AssessedEncounter>): VoiceAlert? {
        val selected = encounters.filter { it.shouldAlert }.maxWithOrNull(
            compareBy<AssessedEncounter> { it.assessment.level.ordinal }
                .thenBy { it.assessment.score }
        ) ?: return null
        val label = selected.observation.detection.label
        val prefix = when (selected.assessment.level) {
            HazardLevel.OBSERVATION -> ""
            HazardLevel.ELEVATED -> "Caution. "
            HazardLevel.HIGH -> "High alert. "
        }
        // The generic warning must use the same exact phrase at every level.
        // Keep prioritization and the existing phrase for all recognized classes.
        val message = if (label.equals("Unidentified object", ignoreCase = true)) {
            "Object detected ahead."
        } else {
            "$prefix$label detected."
        }
        return VoiceAlert(label, selected.assessment.level, selected.assessment.score, message)
    }
}

/** A global limiter keeps many simultaneous detections from filling a speech queue. */
class VoiceAlertGate(private val cooldownMillis: Long = 3000L) {
    private var lastStart: Long? = null
    private var lastLevel: HazardLevel? = null

    fun canSpeak(level: HazardLevel, now: Long, activeLevel: HazardLevel?): Boolean {
        // A higher-level alert may interrupt lower-level speech. Other narration is dropped.
        if (activeLevel != null) return level.ordinal > activeLevel.ordinal
        val previous = lastStart ?: return true
        val oldLevel = lastLevel ?: return true
        return now - previous >= cooldownMillis || level.ordinal > oldLevel.ordinal
    }

    fun markSpoken(level: HazardLevel, now: Long) {
        lastStart = now
        lastLevel = level
    }

    fun reset() {
        lastStart = null
        lastLevel = null
    }
}
