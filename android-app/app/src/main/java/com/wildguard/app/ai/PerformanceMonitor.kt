package com.wildguard.app.ai

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject

/**
 * Local performance measurements for Driving Mode.
 *
 * Detector latency includes preprocessing, inference and postprocessing.
 * FPS uses elapsed monitoring time, not theoretical inference throughput.
 * Alert delay starts at the first tracked observation.
 */
class PerformanceMonitor {

    companion object {
        const val PREFS = "wildguard_performance"
        const val LAST_SESSION = "last_session"

        private const val TAG = "WildGuardPerformance"

        fun loadLastSession(context: Context): JSONObject? {
            return try {
                val raw = context.applicationContext
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(LAST_SESSION, null)

                raw?.let { JSONObject(it) }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to read performance data", e)
                null
            }
        }
    }

    private var active = false

    private var benchmarkBackend: String? = null
    private var benchmarkThreads: Int? = null
    private var benchmarkNnapi: Boolean? = null
    private var benchmarkCautious: Boolean? = null
    private var startedAt = 0L
    private var startedWallTime = 0L

    private var frames = 0L
    private var totalLatencyNs = 0L
    private var minimumNs = Long.MAX_VALUE
    private var maximumNs = 0L

    private var initialAlerts = 0L
    private var escalations = 0L

    private var delaySumMs = 0L
    private var delaySamples = 0L
    private var maximumDelayMs = 0L

    // Rounded-up millisecond buckets.
    // Memory depends on distinct latency values, not frame count.
    private val latencyBuckets = mutableMapOf<Long, Long>()

    @Synchronized
    fun start() {
        if (active) return

        startedAt = SystemClock.elapsedRealtime()
        startedWallTime = System.currentTimeMillis()

        frames = 0L
        totalLatencyNs = 0L
        minimumNs = Long.MAX_VALUE
        maximumNs = 0L

        initialAlerts = 0L
        escalations = 0L

        delaySumMs = 0L
        delaySamples = 0L
        maximumDelayMs = 0L

        benchmarkBackend = null
        benchmarkThreads = null
        benchmarkNnapi = null
        benchmarkCautious = null

        latencyBuckets.clear()
        active = true

        Log.i(TAG, "Performance monitoring started")
    }

    @Synchronized
    fun recordFrame(
        durationNs: Long,
        detector: WildGuardDetector? = null
    ) {
        if (!active || durationNs < 0L) return

        if (frames == 0L && detector != null) {
            benchmarkBackend = detector.activeBackend
            benchmarkThreads = detector.configuredThreads
            benchmarkNnapi = detector.requestedNnapi
            benchmarkCautious = detector.experimentalConfidence
        }

        frames++
        totalLatencyNs += durationNs

        minimumNs = minOf(minimumNs, durationNs)
        maximumNs = maxOf(maximumNs, durationNs)

        val bucketMs = (durationNs + 999_999L) / 1_000_000L

        latencyBuckets[bucketMs] =
            (latencyBuckets[bucketMs] ?: 0L) + 1L
    }

    @Synchronized
    fun recordAlert(
        firstSeenMillis: Long,
        decisionMillis: Long,
        escalation: Boolean
    ) {
        if (!active) return

        if (escalation) {
            escalations++
            return
        }

        initialAlerts++

        if (decisionMillis >= firstSeenMillis) {
            val delay = decisionMillis - firstSeenMillis

            delaySumMs += delay
            delaySamples++
            maximumDelayMs = maxOf(maximumDelayMs, delay)
        }
    }

    private fun p95Millis(): Long {
        if (frames == 0L) return 0L

        val target = (frames * 95L + 99L) / 100L
        var cumulative = 0L

        for ((milliseconds, count) in latencyBuckets.toSortedMap()) {
            cumulative += count

            if (cumulative >= target) {
                return milliseconds
            }
        }

        return (maximumNs + 999_999L) / 1_000_000L
    }

    @Synchronized
    fun finish(context: Context) {
        if (!active) return

        active = false

        val elapsedMs = (
            SystemClock.elapsedRealtime() - startedAt
        ).coerceAtLeast(1L)

        if (frames == 0L) {
            Log.i(TAG, "No processed frames; previous results retained")
            return
        }

        try {
            val durationSeconds = elapsedMs / 1000.0
            val averageMs = totalLatencyNs / frames.toDouble() / 1_000_000.0
            val minimumMs = minimumNs / 1_000_000.0
            val maximumMs = maximumNs / 1_000_000.0

            val fps = frames / durationSeconds
            val p95 = p95Millis()

            val totalAlerts = initialAlerts + escalations
            val alertsPerHour = totalAlerts * 3600.0 / durationSeconds

            val report = JSONObject().apply {
                put("schemaVersion", 2)
                put("sessionStart", startedWallTime)
                put("sessionEnd", System.currentTimeMillis())

                put("durationSeconds", durationSeconds)
                put("processedFrames", frames)
                put("averageLatencyMs", averageMs)
                put("minimumLatencyMs", minimumMs)
                put("maximumLatencyMs", maximumMs)
                put("p95LatencyMs", p95)
                put("effectiveFps", fps)

                put("initialAlerts", initialAlerts)
                put("escalations", escalations)
                put("totalAlertDecisions", totalAlerts)
                put("alertDecisionsPerHour", alertsPerHour)
                put("delaySamples", delaySamples)

                if (delaySamples > 0L) {
                    put(
                        "averageAlertDelayMs",
                        delaySumMs / delaySamples.toDouble()
                    )
                    put("maximumAlertDelayMs", maximumDelayMs)
                } else {
                    put("averageAlertDelayMs", JSONObject.NULL)
                    put("maximumAlertDelayMs", JSONObject.NULL)
                }

                put("deviceManufacturer", android.os.Build.MANUFACTURER)
                put("deviceModel", android.os.Build.MODEL)
                put("androidVersion", android.os.Build.VERSION.RELEASE)
                put("modelAsset", WildGuardDetector.MODEL_NAME)
                put("sessionBackend", benchmarkBackend ?: JSONObject.NULL)
                put("cpuThreads", benchmarkThreads ?: JSONObject.NULL)
                put("nnapiRequested", benchmarkNnapi ?: JSONObject.NULL)
                put("cautiousLabels", benchmarkCautious ?: JSONObject.NULL)
            }

            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(LAST_SESSION, report.toString())
                .apply()

            Log.i(TAG, "Session results: $report")

        } catch (e: Exception) {
            Log.e(TAG, "Unable to save performance results", e)
        }
    }
}
