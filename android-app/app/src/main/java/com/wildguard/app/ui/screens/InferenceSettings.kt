package com.wildguard.app.ui.screens

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wildguard.app.ai.InferenceProfile

@Composable
internal fun InferenceSettings() {

    val context = LocalContext.current

    var profile by remember {
        mutableStateOf(InferenceProfile.load(context))
    }

    var saved by remember {
        mutableStateOf(false)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        DetectionConfigCard("CPU processing") {

            Text(
                "Choose the number of CPU threads used for AI inference.",
                style = MaterialTheme.typography.bodyMedium
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (count in 1..4) {
                    FilterChip(
                        selected = profile.threads == count,
                        onClick = {
                            profile = profile.copy(threads = count)
                            saved = false
                        },
                        label = {
                            Text(
                                if (count == 1) "1 thread"
                                else "$count threads"
                            )
                        }
                    )
                }
            }

            Text(
                "Default: 4 threads. Compare processing speed " +
                    "and device temperature before changing the default.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DetectionConfigCard("Hardware acceleration") {

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    "NNAPI (experimental)",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium
                )

                Switch(
                    checked = profile.nnapi,
                    enabled = Build.VERSION.SDK_INT >= 29,
                    onCheckedChange = {
                        profile = profile.copy(nnapi = it)
                        saved = false
                    }
                )
            }

            Text(
                "Requests Android hardware acceleration when available. " +
                    "The detector falls back to CPU if session creation fails.",
                style = MaterialTheme.typography.bodySmall
            )

            Text(
                "Acceleration depends on device support and may be slower " +
                    "than CPU processing. Test while stationary.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DetectionConfigCard("Classification confidence") {

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    "Cautious person labels",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium
                )

                Switch(
                    checked = profile.cautiousLabels,
                    onCheckedChange = {
                        profile = profile.copy(
                            cautiousLabels = it
                        )
                        saved = false
                    }
                )
            }

            Text(
                if (profile.cautiousLabels) {
                    "Person detections below 70% confidence are labelled " +
                        "as unidentified objects."
                } else {
                    "Standard classification threshold: 52%."
                },
                style = MaterialTheme.typography.bodyMedium
            )

            Text(
                "Experimental setting. May reduce incorrect person labels " +
                    "but may also prevent correct pedestrian identification. " +
                    "This does not retrain the model.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        DetectionConfigCard("Selected configuration") {

            Text(
                "Processing: " +
                    if (profile.nnapi) {
                        "NNAPI requested"
                    } else {
                        "CPU"
                    }
            )

            Text("CPU threads: ${profile.threads}")

            Text(
                "Person naming threshold: " +
                    if (profile.cautiousLabels) "70%" else "52%"
            )

            Text("Detection threshold: 40%")

            Text("Model: WildGuard V3")

            Text("Supported classes: 9")
        }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                InferenceProfile.save(context, profile)
                saved = true

                Toast.makeText(
                    context,
                    "Settings saved. Restart detection to apply.",
                    Toast.LENGTH_LONG
                ).show()
            }
        ) {
            Text("Save configuration")
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                profile = InferenceProfile()

                InferenceProfile.save(context, profile)

                saved = true

                Toast.makeText(
                    context,
                    "Original configuration restored",
                    Toast.LENGTH_SHORT
                ).show()
            }
        ) {
            Text("Restore defaults")
        }

        if (saved) {
            Text(
                "Configuration saved. Stop monitoring and restart the " +
                    "app to ensure all detectors use the new settings.",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun DetectionConfigCard(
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
