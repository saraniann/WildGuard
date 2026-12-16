package com.wildguard.app.ai

import org.junit.Assert.*
import org.junit.Test

class LocationFixPolicyTest {
    private val now = 20_000_000_000L
    private fun fix(ageMs: Long, accuracy: Float = 15f) =
        LocationFix(5.35, 100.30, accuracy, now - ageMs * 1_000_000L)

    @Test fun acceptsRecentCoordinates() {
        val result = LocationFixPolicy.select(listOf(fix(2000)), now, true)
        assertNotNull(result)
        assertEquals(2000L, result!!.fixAgeMillis)
        assertEquals(15f, result.accuracyMeters, 0.001f)
        assertFalse(result.approximate)
    }

    @Test fun rejectsStaleAndFutureFixes() {
        assertNull(LocationFixPolicy.select(listOf(fix(5001), fix(-100)), now, true))
    }

    @Test fun rejectsInvalidCoordinatesAndAccuracy() {
        assertNull(LocationFixPolicy.select(listOf(
            LocationFix(100.0, 100.0, 10f, now),
            fix(0, Float.NaN), fix(0, -1f), fix(0, 4000f)
        ), now, true))
    }

    @Test fun labelsCoarsePermissionOrLowAccuracy() {
        assertTrue(LocationFixPolicy.select(listOf(fix(0)), now, false)!!.approximate)
        assertTrue(LocationFixPolicy.select(listOf(fix(0, 150f)), now, true)!!.approximate)
    }

    @Test fun selectsNewestAndUsesAccuracyForTies() {
        val result = LocationFixPolicy.select(listOf(fix(3000, 5f), fix(500, 50f), fix(500, 10f)), now, true)
        assertEquals(500L, result!!.fixAgeMillis)
        assertEquals(10f, result.accuracyMeters, 0.01f)
    }
}
