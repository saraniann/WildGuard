package com.wildguard.app.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wildguard.app.ai.PerformanceMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun PerformanceDashboard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var report by remember {
        mutableStateOf(PerformanceMonitor.loadLastSession(ctx))
    }

    var pending by rememberSaveable {
        mutableStateOf<String?>(null)
    }

    var exporting by remember {
        mutableStateOf(false)
    }

    val prefs = remember(ctx) {
        ctx.getSharedPreferences(
            PerformanceMonitor.PREFS,
            Context.MODE_PRIVATE
        )
    }

    DisposableEffect(prefs) {
        val listener =
            android.content.SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
                if (key == PerformanceMonitor.LAST_SESSION) {
                    report = PerformanceMonitor.loadLastSession(ctx)
                }
            }

        prefs.registerOnSharedPreferenceChangeListener(listener)

        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val snapshot = pending
        pending = null

        if (uri != null && snapshot != null) {
            exporting = true

            scope.launch {
                val success = withContext(Dispatchers.IO) {
                    try {
                        val csv = buildPerformanceCsv(JSONObject(snapshot))

                        val stream = ctx.contentResolver
                            .openOutputStream(uri, "wt")
                            ?: return@withContext false

                        stream.bufferedWriter(Charsets.UTF_8).use {
                            it.write(csv)
                        }

                        true
                    } catch (_: Exception) {
                        false
                    }
                }

                exporting = false

                Toast.makeText(
                    ctx,
                    if (success) "Performance CSV exported"
                    else "Unable to export CSV",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val data = report

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (data == null) {
            BenchmarkSection("No completed session") {
                Text(
                    "Start Driving Mode and stop monitoring after " +
                        "the camera has processed frames to generate a report."
                )
            }
        } else {

            fun number(key: String, decimals: Int = 1): String {
                if (data.isNull(key)) return "N/A"

                val value = data.optDouble(key, Double.NaN)

                if (!value.isFinite()) return "N/A"

                return String.format(
                    Locale.US,
                    "%.${decimals}f",
                    value
                )
            }

            fun ms(key: String): String {
                val value = number(key)
                return if (value == "N/A") value else "$value ms"
            }

            val seconds = data.optDouble("durationSeconds", 0.0)

            val date = SimpleDateFormat(
                "dd MMM yyyy, HH:mm:ss",
                Locale.getDefault()
            ).format(Date(data.optLong("sessionStart")))

            Text(
                "Last completed session",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                date,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BenchmarkHighlight(
                    "Effective FPS",
                    number("effectiveFps", 2),
                    Modifier.weight(1f)
                )

                BenchmarkHighlight(
                    "Avg. detection",
                    ms("averageLatencyMs"),
                    Modifier.weight(1f)
                )
            }

            BenchmarkSection("Session overview") {
                BenchmarkRow(
                    "Duration",
                    number("durationSeconds") + " s"
                )

                BenchmarkRow(
                    "Processed frames",
                    data.optLong("processedFrames").toString()
                )

                BenchmarkRow(
                    "Device",
                    data.optString("deviceManufacturer") +
                        " " + data.optString("deviceModel")
                )

                BenchmarkRow(
                    "Android version",
                    data.optString("androidVersion")
                )

                BenchmarkRow(
                    "AI model",
                    data.optString("modelAsset")
                )
            }

            BenchmarkSection("Processing configuration") {

                BenchmarkRow(
                    "Session backend",
                    if (data.isNull("sessionBackend")) "Not recorded"
                    else data.optString("sessionBackend")
                )

                BenchmarkRow(
                    "CPU threads",
                    if (data.isNull("cpuThreads")) "Not recorded"
                    else data.optInt("cpuThreads").toString()
                )

                BenchmarkRow(
                    "NNAPI requested",
                    if (data.isNull("nnapiRequested")) "Not recorded"
                    else if (data.optBoolean("nnapiRequested")) "Yes"
                    else "No"
                )

                BenchmarkRow(
                    "Cautious labels",
                    if (data.isNull("cautiousLabels")) "Not recorded"
                    else if (data.optBoolean("cautiousLabels")) "Enabled"
                    else "Disabled"
                )

                Text(
                    "NNAPI session creation does not guarantee hardware execution.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            BenchmarkSection("Detection performance") {
                BenchmarkRow(
                    "Average latency",
                    ms("averageLatencyMs")
                )

                BenchmarkRow(
                    "Minimum latency",
                    ms("minimumLatencyMs")
                )

                BenchmarkRow(
                    "Maximum latency",
                    ms("maximumLatencyMs")
                )

                BenchmarkRow(
                    "P95 latency",
                    ms("p95LatencyMs")
                )

                BenchmarkRow(
                    "Effective FPS",
                    number("effectiveFps", 2)
                )

                Text(
                    "Latency includes preprocessing, inference and " +
                        "postprocessing. FPS uses the full session duration.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            BenchmarkSection("Alert performance") {
                BenchmarkRow(
                    "Initial alerts",
                    data.optLong("initialAlerts").toString()
                )

                BenchmarkRow(
                    "Escalations",
                    data.optLong("escalations").toString()
                )

                BenchmarkRow(
                    "Total alert decisions",
                    data.optLong("totalAlertDecisions").toString()
                )

                BenchmarkRow(
                    "Decisions per hour",
                    number("alertDecisionsPerHour")
                )

                BenchmarkRow(
                    "Average alert delay",
                    ms("averageAlertDelayMs")
                )

                BenchmarkRow(
                    "Maximum alert delay",
                    ms("maximumAlertDelayMs")
                )

                BenchmarkRow(
                    "Delay samples",
                    data.optLong("delaySamples").toString()
                )

                Text(
                    "Delay measures first tracked observation to initial " +
                        "alert dispatch, not audible playback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (seconds < 300.0) {
                    Text(
                        "Short session. Hourly alert rates may not be representative.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            BenchmarkSection("Export results") {

                Button(
                    onClick = {
                        pending = data.toString()

                        launcher.launch(
                            "WildGuard-performance-" +
                                data.optLong("sessionStart") + ".csv"
                        )
                    },
                    enabled = !exporting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (exporting) "Exporting..."
                        else "Export performance CSV"
                    )
                }

                Text(
                    "Export before completing another monitoring session " +
                        "to preserve these results.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedButton(
            onClick = {
                report = PerformanceMonitor.loadLastSession(ctx)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Refresh results")
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun BenchmarkSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun BenchmarkRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            value,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun BenchmarkHighlight(
    title: String,
    value: String,
    modifier: Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

private fun buildPerformanceCsv(data: JSONObject): String {

    val fields = listOf(
        "sessionStart",
        "sessionEnd",
        "deviceManufacturer",
        "deviceModel",
        "androidVersion",
        "modelAsset",
        "sessionBackend",
        "cpuThreads",
        "nnapiRequested",
        "cautiousLabels",
        "durationSeconds",
        "processedFrames",
        "effectiveFps",
        "averageLatencyMs",
        "minimumLatencyMs",
        "maximumLatencyMs",
        "p95LatencyMs",
        "initialAlerts",
        "escalations",
        "totalAlertDecisions",
        "alertDecisionsPerHour",
        "delaySamples",
        "averageAlertDelayMs",
        "maximumAlertDelayMs"
    )

    fun escape(value: String): String {
        val safe = if (
            value.startsWith("=") ||
            value.startsWith("+") ||
            value.startsWith("-") ||
            value.startsWith("@")
        ) {
            "'" + value
        } else {
            value
        }

        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    val header = fields.joinToString(",") { escape(it) }

    val values = fields.joinToString(",") { key ->
        if (data.isNull(key)) {
            ""
        } else {
            escape(data.get(key).toString())
        }
    }

    return header + "\r\n" + values + "\r\n"
}
