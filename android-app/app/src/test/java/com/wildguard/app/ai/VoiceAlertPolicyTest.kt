package com.wildguard.app.ai

import org.junit.Assert.*
import org.junit.Test

class VoiceAlertPolicyTest {
    private fun encounter(label: String, level: HazardLevel, score: Int,
                          alert: Boolean = true) = AssessedEncounter(
        TrackedDetection(1L, Detection(5, label, .9f, 0f, 0f, 100f, 100f),
            true, true, 2, 0L, 0L, .01f),
        HazardAssessment(score, level, "test", 0f, 0f, 0f), alert, false
    )

    @Test fun choosesHighestAlertLevel() {
        val choice = VoiceAlertPolicy.select(listOf(
            encounter("Cow", HazardLevel.OBSERVATION, 35),
            encounter("Deer", HazardLevel.HIGH, 88)
        ))
        assertEquals("High alert. Deer ahead. Drive safely.", choice?.message)
        assertEquals("Deer", choice?.label)
        assertEquals(HazardLevel.HIGH, choice?.level)
        assertEquals(88, choice?.score)
    }

    @Test fun choosesHighestScoreAtSameLevel() {
        val choice = VoiceAlertPolicy.select(listOf(
            encounter("Deer", HazardLevel.ELEVATED, 55),
            encounter("Tapir", HazardLevel.ELEVATED, 65)
        ))
        assertEquals("Tapir", choice?.label)
    }

    @Test fun unidentifiedObjectUsesExactMessageAtEveryLevel() {
        for (level in HazardLevel.values()) {
            val choice = VoiceAlertPolicy.select(listOf(
                encounter("Unidentified object", level, 75)
            ))
            assertEquals("Object detected ahead.", choice?.message)
            assertEquals("Unidentified object", choice?.label)
            assertEquals(level, choice?.level)
        }
    }

    @Test fun unidentifiedObjectWithoutAlertEligibilityIsSilent() {
        assertNull(VoiceAlertPolicy.select(listOf(
            encounter("Unidentified object", HazardLevel.HIGH, 90, false)
        )))
    }

    @Test fun ignoresEncountersThatDoNotRequireAlerts() {
        assertNull(VoiceAlertPolicy.select(listOf(
            encounter("Deer", HazardLevel.HIGH, 90, false)
        )))
    }

    @Test fun globalCooldownDoesNotBlockHigherLevel() {
        val gate = VoiceAlertGate()
        assertTrue(gate.canSpeak(HazardLevel.OBSERVATION, 0, null))
        gate.markSpoken(HazardLevel.OBSERVATION, 0)
        assertFalse(gate.canSpeak(HazardLevel.OBSERVATION, 500, null))
        assertTrue(gate.canSpeak(HazardLevel.HIGH, 500, HazardLevel.OBSERVATION))
        assertTrue(gate.canSpeak(HazardLevel.OBSERVATION, 3000, null))
    }

    @Test fun neverQueuesEqualOrLowerLevelDuringSpeech() {
        val gate = VoiceAlertGate()
        gate.markSpoken(HazardLevel.HIGH, 0)
        assertFalse(gate.canSpeak(HazardLevel.HIGH, 4000, HazardLevel.HIGH))
        assertFalse(gate.canSpeak(HazardLevel.ELEVATED, 4000, HazardLevel.HIGH))
    }
}
