package com.wildguard.app.ai

import org.junit.Assert.*
import org.junit.Test

class HazardEngineTest {
    private fun track(
        center: Float = 500f,
        side: Float = 100f,
        time: Long = 0L,
        confirmed: Boolean = true,
        id: Long = 1L
    ): TrackedDetection {
        val bottom = 800f
        val box = Detection(5, "Deer", 0.9f, center - side / 2,
            bottom - side, center + side / 2, bottom)
        return TrackedDetection(id, box, confirmed, confirmed, 2, 0L, time,
            side * side / 1_000_000f)
    }

    @Test fun centerReceivesMoreAttentionThanEdge() {
        val center = HazardEngine().update(listOf(track(center = 500f)), 1000, 1000, 0).single()
        val edge = HazardEngine().update(listOf(track(center = 100f)), 1000, 1000, 0).single()
        assertTrue(center.assessment.score > edge.assessment.score)
        assertTrue(edge.shouldAlert) // The heuristic must never suppress a new confirmed encounter.
    }

    @Test fun largerImageFootprintIncreasesScore() {
        val small = HazardEngine().update(listOf(track(side = 70f)), 1000, 1000, 0).single()
        val large = HazardEngine().update(listOf(track(side = 350f)), 1000, 1000, 0).single()
        assertTrue(large.assessment.score > small.assessment.score)
        assertEquals(HazardLevel.HIGH, large.assessment.level)
        assertTrue(large.assessment.score in 0..100)
    }

    @Test fun growthRequiresTemporalEvidence() {
        val engine = HazardEngine()
        val first = engine.update(listOf(track(side = 80f)), 1000, 1000, 0).single()
        assertEquals(0f, first.assessment.apparentGrowthScore, 0.0001f)
        engine.update(listOf(track(side = 120f, time = 500)), 1000, 1000, 500)
        val third = engine.update(listOf(track(side = 200f, time = 1000)), 1000, 1000, 1000).single()
        assertTrue(third.assessment.apparentGrowthScore > 0f)
    }

    @Test fun tentativeTrackDoesNotAlert() {
        val engine = HazardEngine()
        val tentative = engine.update(listOf(track(confirmed = false)), 1000, 1000, 0).single()
        assertFalse(tentative.shouldAlert)
        val confirmed = engine.update(listOf(track(time = 200)), 1000, 1000, 200).single()
        assertTrue(confirmed.shouldAlert)
        assertFalse(confirmed.escalation)
    }

    @Test fun sustainedEscalationAlertsOnce() {
        val engine = HazardEngine()
        assertTrue(engine.update(listOf(track(side = 70f)), 1000, 1000, 0).single().shouldAlert)
        val firstHigh = engine.update(listOf(track(side = 350f, time = 200)), 1000, 1000, 200).single()
        assertFalse(firstHigh.shouldAlert)
        val secondHigh = engine.update(listOf(track(side = 350f, time = 400)), 1000, 1000, 400).single()
        assertTrue(secondHigh.shouldAlert)
        assertTrue(secondHigh.escalation)
        assertFalse(engine.update(listOf(track(side = 350f, time = 600)), 1000, 1000, 600).single().shouldAlert)
    }

    @Test fun missingFrameResetsEscalationEvidence() {
        val engine = HazardEngine()
        engine.update(listOf(track(side = 70f)), 1000, 1000, 0)
        engine.update(listOf(track(side = 350f, time = 200)), 1000, 1000, 200)
        engine.update(emptyList(), 1000, 1000, 400)
        assertFalse(engine.update(listOf(track(side = 350f, time = 600)), 1000, 1000, 600).single().shouldAlert)
    }
}
