
package com.wildguard.app.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DetectionHistoryEntry(
    val id: Long,
    val label: String,
    val confidence: Float,
    val timestamp: Long
)

object DetectionHistoryStore {

    private const val PREFS = "wildguard_history"
    private const val KEY_ENTRIES = "detections"
    private const val MAX_ENTRIES = 100

    private val lastRecorded = mutableMapOf<String, Long>()

    @Synchronized
    fun record(
        context: Context,
        detections: List<Detection>
    ) {
        if (detections.isEmpty()) return

        val preferences = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val entries = load(context).toMutableList()
        val now = System.currentTimeMillis()

        for (detection in detections) {

            val previous = lastRecorded[detection.label] ?: 0L

            // Avoid saving the same animal every camera frame.
            if (now - previous < 10000L) continue

            entries.add(
                DetectionHistoryEntry(
                    id = now,
                    label = detection.label,
                    confidence = detection.confidence,
                    timestamp = now
                )
            )

            lastRecorded[detection.label] = now
        }

        val jsonArray = JSONArray()

        entries.takeLast(MAX_ENTRIES).forEach { entry ->

            jsonArray.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("label", entry.label)
                    put("confidence", entry.confidence.toDouble())
                    put("timestamp", entry.timestamp)
                }
            )
        }

        preferences.edit()
            .putString(KEY_ENTRIES, jsonArray.toString())
            .apply()
    }

    fun load(context: Context): List<DetectionHistoryEntry> {

        val preferences = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        val json = preferences.getString(KEY_ENTRIES, "[]")
            ?: "[]"

        return try {

            val array = JSONArray(json)

            (0 until array.length()).map { index ->

                val item = array.getJSONObject(index)

                DetectionHistoryEntry(
                    id = item.getLong("id"),
                    label = item.getString("label"),
                    confidence = item.getDouble("confidence").toFloat(),
                    timestamp = item.getLong("timestamp")
                )
            }.sortedByDescending { it.timestamp }

        } catch (e: Exception) {

            emptyList()
        }
    }

    fun clear(context: Context) {

        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ENTRIES)
            .apply()

        synchronized(this) {
            lastRecorded.clear()
        }
    }
}
