package com.wildguard.app.ui.screens

import com.wildguard.app.ai.Detection
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaReviewTest {
    private val deer = Detection(5,"Deer",0.85f,10f,10f,60f,60f)
    @Test fun oneFrameIsTentative() {
        val review = MediaReview()
        review.accept(0,100,100,listOf(deer))
        assertEquals(0,review.timeline().size)
    }
    @Test fun repeatedTrackUsesStrongestConfirmedSample() {
        val review = MediaReview()
        for (t in 0L..1500L step 500L) {
            review.accept(t,100,100,listOf(if (t == 1000L) deer.copy(confidence=0.95f) else deer))
        }
        assertEquals(1000L,review.timeline().single().time)
    }
    @Test fun longGapStartsNewEncounter() {
        val review = MediaReview()
        for (t in listOf(0L,500L,5000L,5500L)) review.accept(t,100,100,listOf(deer))
        assertEquals(2,review.timeline().size)
    }
}
