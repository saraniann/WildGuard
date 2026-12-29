package com.wildguard.app.ai

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class DetectionHistoryEntry(
    val id: Long,
    val label: String,
    val confidence: Float,
    val timestamp: Long,
    val encounterId: String? = null,
    val hazardScore: Int? = null,
    val hazardLevel: String? = null,
    val location: EncounterLocation? = null,
    val snapshotFile: String? = null,
    val feedbackReason: String? = null,
    val correctedLabel: String? = null,
    val feedbackTimestamp: Long? = null
)

object DetectionHistoryStore {

    private const val PREFS = "wildguard_history"
    private const val KEY_ENTRIES = "detections"
    private const val MAX_ENTRIES = 100
    private const val KEY_SNAPSHOTS = "snapshots_enabled"
    private const val SNAPSHOT_DIR = "encounter_snapshots"

    private val cleanupExecutor =
        Executors.newSingleThreadExecutor()

    private val snapshotPattern =
        Regex("wg_[a-f0-9-]{36}[.]jpg")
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
        val sorted = entries.sortedWith(
            compareByDescending<DetectionHistoryEntry> { it.timestamp }
                .thenByDescending { it.id }
        )

        val retained = sorted.take(MAX_ENTRIES)

        retained.forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("label", entry.label)
                put("confidence", entry.confidence.toDouble())
                put("timestamp", entry.timestamp)
                entry.snapshotFile?.let { put("snapshotFile", it) }
                entry.feedbackReason?.let { put("feedbackReason", it) }
                entry.correctedLabel?.let { put("correctedLabel", it) }
                entry.feedbackTimestamp?.let {
                    put("feedbackTimestamp", it)
                }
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

        sorted.drop(MAX_ENTRIES).forEach { old ->
            deleteSnapshot(context, old.snapshotFile)
        }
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
                    },
                    item.optString("snapshotFile", "")
                        .takeIf { snapshotPattern.matches(it) },
                    item.optString("feedbackReason", "")
                        .takeIf { it.isNotBlank() },
                    item.optString("correctedLabel", "")
                        .takeIf { it.isNotBlank() },
                    item.optLong("feedbackTimestamp", 0L)
                        .takeIf { it > 0L }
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
        val removed = entries.first { it.id == recordId }
        save(context, entries.filterNot { it.id == recordId })
        deleteSnapshot(context, removed.snapshotFile)
        return true
    }

    @Synchronized
    fun clear(context: Context) {
        val entries = load(context)
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_ENTRIES).apply()

        entries.forEach {
            deleteSnapshot(context, it.snapshotFile)
        }

        lastRecorded.clear()
    }

    // Snapshot privacy preference: explicit opt-in.
    @Synchronized
    fun snapshotsEnabled(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SNAPSHOTS, false)
    }

    @Synchronized
    fun setSnapshotsEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SNAPSHOTS, enabled)
            .apply()
    }

    private fun snapshotDirectory(context: Context): File {
        return File(
            context.applicationContext.noBackupFilesDir,
            SNAPSHOT_DIR
        )
    }

    fun snapshotPath(
        context: Context,
        name: String?
    ): File? {
        if (name == null || !snapshotPattern.matches(name)) {
            return null
        }

        return File(snapshotDirectory(context), name)
    }

    private fun deleteSnapshot(
        context: Context,
        name: String?
    ) {
        if (name == null || !snapshotPattern.matches(name)) return

        val app = context.applicationContext

        cleanupExecutor.execute {
            runCatching {
                snapshotPath(app, name)?.delete()
            }
        }
    }

    @Synchronized
    fun needsSnapshot(
        context: Context,
        encounterId: String
    ): Boolean {
        if (!snapshotsEnabled(context)) return false

        return load(context).any {
            it.encounterId == encounterId &&
                it.snapshotFile == null
        }
    }

    // Call only from a background worker with encoded JPEG bytes.
    fun attachSnapshot(
        context: Context,
        encounterId: String,
        jpeg: ByteArray
    ): Boolean {

        if (jpeg.isEmpty() || jpeg.size > 2_000_000) return false

        val app = context.applicationContext

        if (!needsSnapshot(app, encounterId)) return false

        val name = "wg_${UUID.randomUUID()}.jpg"
        val target = snapshotPath(app, name) ?: return false

        return try {
            val directory = snapshotDirectory(app)

            if (!directory.exists() && !directory.mkdirs()
                && !directory.isDirectory) {
                return false
            }

            target.writeBytes(jpeg)

            val attached = synchronized(this) {
                val entries = load(app).toMutableList()

                val index = entries.indexOfFirst {
                    it.encounterId == encounterId
                }

                if (index < 0 ||
                    entries[index].snapshotFile != null ||
                    !snapshotsEnabled(app)) {
                    false
                } else {
                    entries[index] = entries[index].copy(
                        snapshotFile = name
                    )

                    save(app, entries)
                    true
                }
            }

            if (!attached) {
                runCatching { target.delete() }
            }

            attached

        } catch (e: Exception) {
            runCatching { target.delete() }
            false
        }
    }

    // Preserve the original detection and store user feedback separately.
    @Synchronized
    fun markIncorrect(
        context: Context,
        recordId: Long,
        reason: String,
        correctedLabel: String? = null
    ): Boolean {

        val validReasons = setOf(
            "Wrong category",
            "No object present",
            "Duplicate detection",
            "Other"
        )

        if (reason !in validReasons) return false

        val categories = setOf(
            "Cow", "Monkey", "Tapir", "Dog",
            "Person", "Deer", "Elephant",
            "Monitor Lizard", "Cat"
        )

        val correction = correctedLabel
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (correction != null &&
            (reason != "Wrong category" ||
             correction !in categories)) {
            return false
        }

        val entries = load(context).toMutableList()
        val index = entries.indexOfFirst { it.id == recordId }

        if (index < 0) return false

        if (correction != null &&
            correction.equals(entries[index].label, ignoreCase = true)) {
            return false
        }

        entries[index] = entries[index].copy(
            feedbackReason = reason,
            correctedLabel = correction,
            feedbackTimestamp = System.currentTimeMillis()
        )

        save(context, entries)
        return true
    }

    @Synchronized
    fun undoFeedback(
        context: Context,
        recordId: Long
    ): Boolean {

        val entries = load(context).toMutableList()
        val index = entries.indexOfFirst { it.id == recordId }

        if (index < 0) return false

        entries[index] = entries[index].copy(
            feedbackReason = null,
            correctedLabel = null,
            feedbackTimestamp = null
        )

        save(context, entries)
        return true
    }

    fun incorrectCount(context: Context): Int {
        return load(context).count {
            it.feedbackReason != null
        }
    }
}
