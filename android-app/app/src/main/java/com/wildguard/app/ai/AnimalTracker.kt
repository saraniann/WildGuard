package com.wildguard.app.ai

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A lightweight, class-aware tracker for one camera stream.
 * IDs are local to a monitoring session, not biological identities.
 */
data class TrackedDetection(
    val trackId: Long,
    val detection: Detection,
    val confirmed: Boolean,
    val newlyConfirmed: Boolean,
    val observations: Int,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    val boxAreaFraction: Float
)

class AnimalTracker(
    private val confirmationFrames: Int = 2,
    private val maxMissingFrames: Int = 4,
    private val timeoutMillis: Long = 2500L
) {
    init {
        require(confirmationFrames >= 1 && maxMissingFrames >= 0 && timeoutMillis > 0)
    }

    private data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = width * height
        val centerX get() = (left + right) / 2f
        val centerY get() = (top + bottom) / 2f
    }

    private data class Track(
        val id: Long,
        val classId: Int,
        var box: Box,
        val firstSeen: Long,
        var lastSeen: Long,
        var hits: Int = 1,
        var consecutiveHits: Int = 1,
        var missed: Int = 0,
        var confirmed: Boolean = false
    )

    private data class Candidate(val trackId: Long, val detectionIndex: Int, val score: Float)

    private val tracks = linkedMapOf<Long, Track>()
    private var nextId = 1L

    /**
     * Call once for every analyzed frame, including frames with no detections.
     * nowMillis must use a monotonic clock.
     */
    @Synchronized
    fun update(
        detections: List<Detection>,
        frameWidth: Int,
        frameHeight: Int,
        nowMillis: Long
    ): List<TrackedDetection> {
        require(frameWidth > 0 && frameHeight > 0)
        tracks.entries.removeAll { (_, track) -> nowMillis - track.lastSeen > timeoutMillis }

        val boxes = detections.map { detection ->
            if (!detection.left.isFinite() || !detection.top.isFinite() ||
                !detection.right.isFinite() || !detection.bottom.isFinite()
            ) null else Box(
                (detection.left / frameWidth).coerceIn(0f, 1f),
                (detection.top / frameHeight).coerceIn(0f, 1f),
                (detection.right / frameWidth).coerceIn(0f, 1f),
                (detection.bottom / frameHeight).coerceIn(0f, 1f)
            ).takeIf { it.width > 0f && it.height > 0f }
        }

        val candidates = mutableListOf<Candidate>()
        for (track in tracks.values) {
            detections.forEachIndexed { index, detection ->
                val box = boxes[index] ?: return@forEachIndexed
                if (track.classId != detection.classId) return@forEachIndexed
                val score = matchScore(track.box, box) ?: return@forEachIndexed
                candidates.add(Candidate(track.id, index, score))
            }
        }

        // Greedy, one-to-one matching with deterministic tie-breaking.
        val matchedTracks = mutableSetOf<Long>()
        val matchedDetections = mutableSetOf<Int>()
        val output = mutableListOf<TrackedDetection>()
        for (candidate in candidates.sortedWith(
            compareByDescending<Candidate> { it.score }
                .thenBy { it.trackId }.thenBy { it.detectionIndex }
        )) {
            if (candidate.trackId in matchedTracks ||
                candidate.detectionIndex in matchedDetections) continue
            val track = tracks.getValue(candidate.trackId)
            val box = boxes[candidate.detectionIndex] ?: continue
            val wasConfirmed = track.confirmed
            track.consecutiveHits = if (track.missed == 0) track.consecutiveHits + 1 else 1
            track.hits++
            track.missed = 0
            track.box = box
            track.lastSeen = nowMillis
            track.confirmed = wasConfirmed || track.consecutiveHits >= confirmationFrames
            matchedTracks.add(track.id)
            matchedDetections.add(candidate.detectionIndex)
            output.add(observation(track, detections[candidate.detectionIndex],
                track.confirmed && !wasConfirmed))
        }

        for (track in tracks.values) {
            if (track.id !in matchedTracks) {
                track.missed++
                track.consecutiveHits = 0
            }
        }
        tracks.entries.removeAll { (_, track) -> track.missed > maxMissingFrames }

        // An unmatched detection is a tentative new encounter.
        detections.forEachIndexed { index, detection ->
            val box = boxes[index] ?: return@forEachIndexed
            if (index in matchedDetections) return@forEachIndexed
            val track = Track(nextId++, detection.classId, box, nowMillis, nowMillis,
                confirmed = confirmationFrames == 1)
            tracks[track.id] = track
            output.add(observation(track, detection, track.confirmed))
        }
        return output.sortedBy { it.trackId }
    }

    private fun observation(track: Track, detection: Detection, newlyConfirmed: Boolean) =
        TrackedDetection(track.id, detection, track.confirmed, newlyConfirmed,
            track.hits, track.firstSeen, track.lastSeen, track.box.area)

    private fun matchScore(previous: Box, current: Box): Float? {
        val overlap = iou(previous, current)
        val centerDistance = hypot(
            (previous.centerX - current.centerX).toDouble(),
            (previous.centerY - current.centerY).toDouble()
        ).toFloat()
        val areaRatio = min(previous.area, current.area) / max(previous.area, current.area)
        val size = max(previous.width, previous.height)
        val gate = (size * 0.65f).coerceIn(0.025f, 0.12f)

        // Overlap is preferable; a bounded center-distance fallback handles small movements.
        if (overlap >= 0.20f) return 1f + overlap
        if (centerDistance <= gate && areaRatio >= 0.25f) {
            return 0.5f * (1f - centerDistance / gate) + 0.5f * areaRatio
        }
        return null
    }

    private fun iou(a: Box, b: Box): Float {
        val intersection = max(0f, min(a.right, b.right) - max(a.left, b.left)) *
            max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val union = a.area + b.area - intersection
        return if (union > 0f) intersection / union else 0f
    }
}
