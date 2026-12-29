package com.wildguard.app.ai

data class VoiceAlert(
    val label: String,
    val level: HazardLevel,
    val score: Int,
    val message: String
)

class VoiceAlertGate(private val cooldownMs: Long = 1500L) {
    private var lastSpokenTime: Long = -cooldownMs

    fun canSpeak(level: HazardLevel, nowMs: Long, activeLevel: HazardLevel?): Boolean {
        if (activeLevel != null) {
            return level.ordinal > activeLevel.ordinal
        }
        return nowMs - lastSpokenTime >= cooldownMs
    }

    fun markSpoken(level: HazardLevel, nowMs: Long) {
        lastSpokenTime = nowMs
    }

    fun reset() {
        lastSpokenTime = -cooldownMs
    }
}

object VoiceAlertPolicy {
    fun select(encounters: List<AssessedEncounter>): VoiceAlert? {
        val selected = encounters.filter { it.shouldAlert }.maxWithOrNull(
            compareBy<AssessedEncounter> { it.assessment.level.ordinal }
                .thenBy { it.assessment.score }
        ) ?: return null

        val detection = selected.observation.detection
        val isUnidentified = detection.label.equals("Unidentified object", ignoreCase = true)

        val message = when {
            isUnidentified -> "Object detected ahead."
            selected.assessment.level == HazardLevel.HIGH -> "High alert. ${detection.label} ahead. Drive safely."
            selected.assessment.level == HazardLevel.ELEVATED -> "Caution. ${detection.label} nearby. Stay aware."
            else -> "${detection.label} detected."
        }

        return VoiceAlert(detection.label, selected.assessment.level, selected.assessment.score, message)
    }
}