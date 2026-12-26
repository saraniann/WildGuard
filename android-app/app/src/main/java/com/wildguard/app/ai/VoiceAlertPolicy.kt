package com.wildguard.app.ai

data class VoiceAlert(
    val label: String,
    val level: HazardLevel,
    val score: Int,
    val message: String
)

class VoiceAlertGate(private val cooldownMs: Long = 2500L) {
    private var lastSpokenTime: Long = -cooldownMs

    fun canSpeak(level: HazardLevel, nowMs: Long): Boolean {
        return nowMs - lastSpokenTime >= cooldownMs
    }

    fun markSpoken(nowMs: Long) {
        lastSpokenTime = nowMs
    }

    fun reset() {
        lastSpokenTime = -cooldownMs
    }
}

object VoiceAlertPolicy {
    private const val POSSIBLE_FLOOR = 0.45f
    private val WILDLIFE = setOf("Cow", "Monkey", "Tapir", "Deer", "Elephant", "Monitor Lizard")

    fun select(encounters: List<AssessedEncounter>): VoiceAlert? {
        val selected = encounters.filter { it.shouldAlert }.maxWithOrNull(
            compareBy<AssessedEncounter> { it.assessment.level.ordinal }
                .thenBy { it.assessment.score }
        ) ?: return null

        val detection = selected.observation.detection
        val trueName = WildGuardDetector.CLASS_NAMES.getOrNull(detection.classId)
        val isUnidentified = detection.label.equals("Unidentified object", ignoreCase = true)
        val confident = !isUnidentified

        val message = when {
            // High confidence wildlife (>= 0.52)
            confident && trueName in WILDLIFE ->
                "Wild $trueName detected. Be cautious Drive Safe."

            // High confidence person, dog, cat (>= 0.52)
            confident && trueName != null ->
                "$trueName detected. Be cautious.Stay Alert"

            // Low confidence but we know the animal (0.45 to 0.52)
            trueName != null && detection.confidence >= POSSIBLE_FLOOR ->
                "Possible $trueName detected. Stay aware."

            // Unidentified / too low confidence (< 0.45)
            else ->
                "Possible object detected on road."
        }

        return VoiceAlert(detection.label, selected.assessment.level, selected.assessment.score, message)
    }
}