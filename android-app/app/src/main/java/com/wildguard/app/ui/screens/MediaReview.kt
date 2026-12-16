package com.wildguard.app.ui.screens

import com.wildguard.app.ai.*

internal data class Sighting(
    val time: Long, val label: String, val confidence: Float,
    val level: HazardLevel, val score: Int, val boxes: List<Detection>
)

internal class MediaReview {
    private val tracker = AnimalTracker()
    private val engine = HazardEngine()
    private val events = linkedMapOf<Long, Sighting>()

    // Retain one representative frame per confirmed track, not a bitmap per sample.
    fun accept(time: Long, width: Int, height: Int, boxes: List<Detection>) {
        val tracks = tracker.update(boxes, width, height, time)
        for (item in engine.update(tracks, width, height, time)) {
            val track = item.observation
            if (!track.confirmed) continue
            val d = track.detection
            val prior = events[track.trackId]
            if (prior == null || d.confidence > prior.confidence) {
                events[track.trackId] = Sighting(time, d.label, d.confidence,
                    item.assessment.level, item.assessment.score, boxes)
            }
        }
    }

    fun timeline() = events.values.sortedBy { it.time }
}
