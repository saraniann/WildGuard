package com.wildguard.app.ai

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

data class DetectionHistoryEntry(
    val id: Long,
    val label: String,
    val confidence: Float,
    val timestamp: Long,
    val encounterId: String? = null,
    val hazardScore: Int? = null,
    val hazardLevel: String? = null,
    val location: EncounterLocation? = null
)

object DetectionHistoryStore {

    private const val PREFS = "wildguard_history"
    private const val KEY_ENTRIES = "detections"
    private const val MAX_ENTRIES = 100
    private const val UNTRACKED_COOLDOWN = 10000L

    private val lastRecorded = mutableMapOf<String, Long>()

    // Preserve the existing behavior of still-image analysis and Scan Mode.
    @Synchronized
    fun record(context: Context, detections: List<Detection>) {
        if (detections.isEmpty()) return
        val elapsed = SystemClock.elapsedRealtime()
        val entries = load(context).toMutableList()
        val timestamp = System.currentTimeMillis()
        var nextId = nextId(entries, timestamp)
        var changed = false
        for (detection in detections) {
            val previous = lastRecorded[detection.label]
            if (previous != null && elapsed - previous < UNTRACKED_COOLDOWN) continue
            entries.add(DetectionHistoryEntry(nextId++, detection.label, detection.confidence, timestamp))
            lastRecorded[detection.label] = elapsed
            changed = true
        }
        if (changed) save(context, entries)
    }

    // Store one row per encounter, updating that row on a higher-level alert.
    // The score is the latest alerted visual score, not a calibrated probability.
    @Synchronized
    fun recordHazardAlerts(context: Context, sessionId: String, encounters: List<AssessedEncounter>, location: EncounterLocation? = null) {
        val alerts = encounters.filter { it.shouldAlert }
        if (alerts.isEmpty()) return
        val entries = load(context).toMutableList()
        val timestamp = System.currentTimeMillis()
        var nextId = nextId(entries, timestamp)
        for (encounter in alerts) {
            val observation = encounter.observation
            val encounterId = "$sessionId:${observation.trackId}"
            val assessment = encounter.assessment
            val index = entries.indexOfFirst { it.encounterId == encounterId }
            if (index >= 0) {
                entries[index] = entries[index].copy(
                    hazardScore = assessment.score,
                    hazardLevel = assessment.level.displayName
                )
            } else {
                val detection = observation.detection
                entries.add(DetectionHistoryEntry(
                    nextId++, detection.label, detection.confidence, timestamp, encounterId,
                    assessment.score, assessment.level.displayName, location
                ))
            }
        }
        save(context, entries)
    }

    private fun nextId(entries: List<DetectionHistoryEntry>, now: Long): Long =
        maxOf(now, (entries.maxOfOrNull { it.id } ?: 0L) + 1L)

    private fun save(context: Context, entries: List<DetectionHistoryEntry>) {
        val array = JSONArray()
        entries.sortedWith(compareByDescending<DetectionHistoryEntry> { it.timestamp }
            .thenByDescending { it.id }).take(MAX_ENTRIES).forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("label", entry.label)
                put("confidence", entry.confidence.toDouble())
                put("timestamp", entry.timestamp)
                entry.encounterId?.let { put("encounterId", it) }
                entry.hazardScore?.let { put("hazardScore", it) }
                entry.hazardLevel?.let { put("hazardLevel", it) }
                entry.location?.let { location ->
                    put("location", JSONObject().apply {
                        put("latitude", location.latitude)
                        put("longitude", location.longitude)
                        put("accuracyMeters", location.accuracyMeters.toDouble())
                        put("fixAgeMillis", location.fixAgeMillis)
                        put("approximate", location.approximate)
                    })
                }
            })
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENTRIES, array.toString()).apply()
    }

    @Synchronized
    fun load(context: Context): List<DetectionHistoryEntry> {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try {
            val array = JSONArray(preferences.getString(KEY_ENTRIES, "[]") ?: "[]")
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                DetectionHistoryEntry(
                    item.getLong("id"),
                    item.getString("label"),
                    item.getDouble("confidence").toFloat(),
                    item.getLong("timestamp"),
                    item.optString("encounterId", "").takeIf { it.isNotEmpty() },
                    if (item.has("hazardScore") && !item.isNull("hazardScore")) item.getInt("hazardScore") else null,
                    item.optString("hazardLevel", "").takeIf { it.isNotEmpty() },
                    item.optJSONObject("location")?.let { saved ->
                        runCatching {
                            EncounterLocation(
                                saved.getDouble("latitude"),
                                saved.getDouble("longitude"),
                                saved.getDouble("accuracyMeters").toFloat(),
                                saved.getLong("fixAgeMillis"),
                                saved.getBoolean("approximate")
                            ).takeIf {
                                it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 &&
                                    it.accuracyMeters.isFinite() && it.accuracyMeters > 0f &&
                                    it.fixAgeMillis in 0L..LocationFixPolicy.MAX_AGE_MILLIS
                            }
                        }.getOrNull()
                    }
                )
            }.sortedWith(compareByDescending<DetectionHistoryEntry> { it.timestamp }.thenByDescending { it.id })
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun removeOne(context: Context, recordId: Long): Boolean {
        val entries = load(context)
        if (entries.count { it.id == recordId } != 1) return false
        save(context, entries.filterNot { it.id == recordId })
        return true
    }

    @Synchronized
    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_ENTRIES).apply()
        lastRecorded.clear()
    }
}
