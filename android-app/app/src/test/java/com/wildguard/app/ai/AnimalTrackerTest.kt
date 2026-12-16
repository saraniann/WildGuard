package com.wildguard.app.ai

import org.junit.Assert.*
import org.junit.Test

class AnimalTrackerTest {
    private fun deer(x: Float, id: Int = 5) =
        Detection(id, if (id == 5) "Deer" else "Cow", 0.9f, x, 100f, x + 100f, 200f)

    @Test fun sameAnimalConfirmedOnlyOnce() {
        val tracker = AnimalTracker()
        val first = tracker.update(listOf(deer(100f)), 640, 480, 0).single()
        assertFalse(first.confirmed)
        val second = tracker.update(listOf(deer(105f)), 640, 480, 200).single()
        assertEquals(first.trackId, second.trackId)
        assertTrue(second.newlyConfirmed)
        val third = tracker.update(listOf(deer(108f)), 640, 480, 400).single()
        assertEquals(first.trackId, third.trackId)
        assertTrue(third.confirmed)
        assertFalse(third.newlyConfirmed)
    }

    @Test fun twoDeerStayDistinct() {
        val tracker = AnimalTracker()
        val first = tracker.update(listOf(deer(50f), deer(400f)), 640, 480, 0)
        val second = tracker.update(listOf(deer(405f), deer(55f)), 640, 480, 200)
        assertEquals(2, second.map { it.trackId }.distinct().size)
        assertTrue(second.all { it.newlyConfirmed })
        assertEquals(first[0].trackId, second.single { it.detection.left < 200 }.trackId)
        assertEquals(first[1].trackId, second.single { it.detection.left > 200 }.trackId)
    }

    @Test fun briefMissKeepsIdButRestartsTentativeConfirmation() {
        val tracker = AnimalTracker()
        val first = tracker.update(listOf(deer(100f)), 640, 480, 0).single()
        tracker.update(emptyList(), 640, 480, 200)
        val next = tracker.update(listOf(deer(102f)), 640, 480, 400).single()
        assertEquals(first.trackId, next.trackId)
        assertFalse(next.confirmed)
        assertTrue(tracker.update(listOf(deer(105f)), 640, 480, 500).single().newlyConfirmed)
    }

    @Test fun expiredTrackReceivesNewId() {
        val tracker = AnimalTracker()
        val before = tracker.update(listOf(deer(100f)), 640, 480, 0).single()
        val after = tracker.update(listOf(deer(100f)), 640, 480, 3000).single()
        assertNotEquals(before.trackId, after.trackId)
        assertFalse(after.confirmed)
    }

    @Test fun differentClassesAreNotMerged() {
        val tracker = AnimalTracker()
        val first = tracker.update(listOf(deer(100f)), 640, 480, 0).single()
        val second = tracker.update(listOf(deer(100f, 0)), 640, 480, 200).single()
        assertNotEquals(first.trackId, second.trackId)
    }
}
