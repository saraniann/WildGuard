package com.wildguard.app.ai

/**
 * Keeps speech classification separate from detection history.
 *
 * This checks consecutive labels for the same tracked object.
 * It does not suppress encounters or modify hazard assessments.
 */
internal class SpokenLabelHistory {

    private var previous = emptyMap<Long, String>()
    private var consistent = emptySet<Long>()

    @Synchronized
    fun update(observations: List<TrackedDetection>) {

        val current = mutableMapOf<Long, String>()
        val agreed = mutableSetOf<Long>()

        for (observation in observations) {

            val id = observation.trackId
            val label = observation.detection.label

            current[id] = label

            if (previous[id] == label &&
                !label.equals(
                    "Unidentified object",
                    ignoreCase = true
                )
            ) {
                agreed.add(id)
            }
        }

        previous = current
        consistent = agreed
    }

    @Synchronized
    fun forSpeech(
        encounters: List<AssessedEncounter>
    ): List<AssessedEncounter> {

        return encounters.map { encounter ->

            val observation = encounter.observation
            val detection = observation.detection

            when {
                !encounter.shouldAlert -> encounter

                encounter.assessment.level !=
                    HazardLevel.OBSERVATION -> encounter

                observation.trackId in consistent -> encounter

                else -> encounter.copy(
                    observation = observation.copy(
                        detection = detection.copy(
                            label = "Unidentified object"
                        )
                    )
                )
            }
        }
    }

    @Synchronized
    fun reset() {
        previous = emptyMap()
        consistent = emptySet()
    }
}
