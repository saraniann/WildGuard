package com.wildguard.app.ai

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class HazardLevel(val displayName: String) {
    OBSERVATION("Observation"),
    ELEVATED("Elevated"),
    HIGH("High")
}

data class HazardAssessment(
    val score: Int,
    val level: HazardLevel,
    val reason: String,
    val forwardRegionScore: Float,
    val imageSizeScore: Float,
    val apparentGrowthScore: Float
)

data class AssessedEncounter(
    val observation: TrackedDetection,
    val assessment: HazardAssessment,
    val shouldAlert: Boolean,
    val escalation: Boolean
)

/**
 * Experimental visual attention heuristic, not a distance estimator,
 * road segmentation model, time-to-collision predictor or safety guarantee.
 */
class HazardEngine {
    private data class Sample(val time: Long, val smoothedSize: Float)
    private data class State(
        var lastSeen: Long,
        val samples: ArrayDeque<Sample> = ArrayDeque(),
        var highestAlerted: HazardLevel? = null,
        var pendingLevel: HazardLevel? = null,
        var pendingCount: Int = 0
    )

    private val states = mutableMapOf<Long, State>()

    /**
     * Use the same monotonic timestamp as the tracker. Call on every analyzed frame.
     * A confirmed encounter can alert only inside the estimated forward image region.
     * All observations still receive an assessment, including outside-region detections.
     */
    @Synchronized
    fun update(
        observations: List<TrackedDetection>,
        frameWidth: Int,
        frameHeight: Int,
        nowMillis: Long
    ): List<AssessedEncounter> {
        require(frameWidth > 0 && frameHeight > 0)
        states.entries.removeAll { (_, state) -> nowMillis - state.lastSeen > 4000L }
        val seen = observations.mapTo(mutableSetOf()) { it.trackId }
        for ((id, state) in states) {
            if (id !in seen) {
                // Require consecutive analyzed observations for escalation.
                state.pendingLevel = null
                state.pendingCount = 0
            }
        }

        return observations.map { observation ->
            val state = states.getOrPut(observation.trackId) { State(nowMillis) }
            state.lastSeen = nowMillis
            val linearSize = sqrt(observation.boxAreaFraction.coerceIn(0f, 1f))
            val previous = state.samples.lastOrNull()?.smoothedSize
            val smoothedSize = if (previous == null) linearSize else previous * 0.65f + linearSize * 0.35f
            state.samples.addLast(Sample(nowMillis, smoothedSize))
            while (state.samples.size > 12 ||
                (state.samples.size > 1 && nowMillis - state.samples.first().time > 2000L)
            ) state.samples.removeFirst()

            val assessment = assess(observation, frameWidth, frameHeight, state.samples)
            val previousLevel = state.highestAlerted
            var shouldAlert = false
            var escalation = false

            // The existing tapered region has a positive forward score only inside
            // its edges (using the bounding box bottom-center). Keep relevance
            // scoring separate from this binary eligibility decision.
            val insideMonitoredRegion = assessment.forwardRegionScore > 0f
            if (observation.confirmed && insideMonitoredRegion) {
                if (previousLevel == null) {
                    // First eligible confirmed encounter; no minimum overall score.
                    shouldAlert = true
                } else if (assessment.level.ordinal > previousLevel.ordinal) {
                    if (state.pendingLevel == assessment.level) state.pendingCount++
                    else {
                        state.pendingLevel = assessment.level
                        state.pendingCount = 1
                    }
                    if (state.pendingCount >= 2) {
                        shouldAlert = true
                        escalation = true
                    }
                } else {
                    state.pendingLevel = null
                    state.pendingCount = 0
                }
            } else {
                // Leaving the region or losing confirmation breaks escalation evidence.
                // Do not consume the initial alert or forget an already-alerted level.
                state.pendingLevel = null
                state.pendingCount = 0
            }

            if (shouldAlert) {
                state.highestAlerted = assessment.level
                state.pendingLevel = null
                state.pendingCount = 0
            }
            AssessedEncounter(observation, assessment, shouldAlert, escalation)
        }
    }

    private fun assess(
        track: TrackedDetection,
        frameWidth: Int,
        frameHeight: Int,
        samples: ArrayDeque<Sample>
    ): HazardAssessment {
        val detection = track.detection
        val centerX = ((detection.left + detection.right) / (2f * frameWidth)).coerceIn(0f, 1f)
        val bottomY = (detection.bottom / frameHeight).coerceIn(0f, 1f)
        // A tapered, camera-centered image region. It does NOT identify the real road.
        val forward = if (bottomY < 0.30f) 0f else {
            val progress = ((bottomY - 0.30f) / 0.70f).coerceIn(0f, 1f)
            val halfWidth = 0.10f + 0.35f * progress
            (1f - abs(centerX - 0.5f) / halfWidth).coerceIn(0f, 1f)
        }

        val imageSize = (sqrt(track.boxAreaFraction.coerceIn(0f, 1f)) / 0.35f).coerceIn(0f, 1f)
        val first = samples.first()
        val last = samples.last()
        val spanSeconds = (last.time - first.time) / 1000f
        val growth = if (samples.size >= 3 && spanSeconds >= 0.4f && first.smoothedSize >= 0.02f) {
            val rate = (last.smoothedSize / first.smoothedSize - 1f) / spanSeconds
            (rate / 0.5f).coerceIn(0f, 1f)
        } else 0f

        // Explainable prototype weights. Not calibrated probabilities.
        val score = (45f * forward + 35f * imageSize + 20f * growth).roundToInt().coerceIn(0, 100)
        val level = when {
            score >= 70 && forward >= 0.65f && (imageSize >= 0.5f || growth >= 0.5f) -> HazardLevel.HIGH
            score >= 45 -> HazardLevel.ELEVATED
            else -> HazardLevel.OBSERVATION
        }
        val reasons = buildList {
            if (forward >= 0.65f) add("Within estimated forward image region")
            if (imageSize >= 0.55f) add("Large image footprint")
            if (growth >= 0.40f) add("Increasing apparent image size")
        }
        return HazardAssessment(
            score, level, reasons.joinToString("; ").ifEmpty { "Visual detection; context uncertain" },
            forward, imageSize, growth
        )
    }
}
