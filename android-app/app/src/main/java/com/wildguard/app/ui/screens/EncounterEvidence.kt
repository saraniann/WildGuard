package com.wildguard.app.ui.screens

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wildguard.app.ai.DetectionHistoryEntry
import com.wildguard.app.ai.DetectionHistoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EncounterEvidencePanel(
    photoCount: Int,
    reportedCount: Int
) {
    val context = LocalContext.current

    var enabled by remember(context) {
        mutableStateOf(
            DetectionHistoryStore.snapshotsEnabled(context)
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Encounter snapshots",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text(
                        if (enabled) "Enabled" else "Disabled",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Switch(
                    checked = enabled,
                    onCheckedChange = { checked ->
                        DetectionHistoryStore.setSnapshotsEnabled(
                            context, checked
                        )
                        enabled = checked
                    }
                )
            }

            Text(
                "Save a camera image with Driving Mode alerts. " +
                    "Photos stay on this device and may include people or vehicles.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!enabled && photoCount > 0) {
                Text(
                    "Existing photos remain until their records are deleted.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            HorizontalDivider()

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        photoCount.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Saved photos",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        reportedCount.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Reported detections",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
internal fun EncounterEvidence(
    entry: DetectionHistoryEntry,
    onChanged: () -> Unit
) {
    val context = LocalContext.current

    var preview by remember(entry.id) {
        mutableStateOf(false)
    }

    var reporting by remember(entry.id) {
        mutableStateOf(false)
    }

    val filename = entry.snapshotFile

    if (filename != null) {
        Spacer(Modifier.height(4.dp))

        EncounterPhoto(
            filename = filename,
            label = entry.label,
            expanded = false,
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { preview = true }
        )

        TextButton(onClick = { preview = true }) {
            Text("View snapshot")
        }

        if (preview) {
            Dialog(onDismissRequest = { preview = false }) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            entry.label,
                            style = MaterialTheme.typography.titleLarge
                        )

                        EncounterPhoto(
                            filename = filename,
                            label = entry.label,
                            expanded = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 480.dp)
                        )

                        Text(
                            "Model confidence: ${(entry.confidence * 100).toInt()}%"
                        )

                        TextButton(
                            onClick = { preview = false },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Close")
                        }
                    }
                }
            }
        }
    }

    HorizontalDivider()

    val reason = entry.feedbackReason

    if (reason == null) {
        TextButton(onClick = { reporting = true }) {
            Text("Report incorrect detection")
        }
    } else {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "Reported: $reason",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )

                entry.correctedLabel?.let { corrected ->
                    Text(
                        "Suggested correction: $corrected",
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }

                TextButton(
                    onClick = {
                        val success = DetectionHistoryStore.undoFeedback(
                            context, entry.id
                        )

                        Toast.makeText(
                            context,
                            if (success) "Report removed"
                            else "Could not update this record",
                            Toast.LENGTH_SHORT
                        ).show()

                        onChanged()
                    }
                ) {
                    Text("Undo report")
                }
            }
        }
    }

    if (reporting) {
        DetectionFeedbackDialog(
            entry = entry,
            onDismiss = { reporting = false },
            onSaved = {
                reporting = false
                onChanged()
            }
        )
    }
}

@Composable
private fun EncounterPhoto(
    filename: String,
    label: String,
    expanded: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var loading by remember(filename, expanded) {
        mutableStateOf(true)
    }

    var image by remember(filename, expanded) {
        mutableStateOf<ImageBitmap?>(null)
    }

    LaunchedEffect(filename, expanded) {
        image = withContext(Dispatchers.IO) {
            try {
                val file = DetectionHistoryStore.snapshotPath(
                    context, filename
                )

                if (file == null || !file.isFile) {
                    null
                } else {
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = if (expanded) 1 else 2
                    }

                    BitmapFactory.decodeFile(
                        file.absolutePath, options
                    )?.asImageBitmap()
                }
            } catch (_: Exception) {
                null
            }
        }

        loading = false
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val bitmap = image

        when {
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = "Saved encounter: $label",
                modifier = Modifier.fillMaxWidth(),
                contentScale = if (expanded) {
                    ContentScale.Fit
                } else {
                    ContentScale.Crop
                }
            )

            loading -> CircularProgressIndicator(
                modifier = Modifier.size(28.dp)
            )

            else -> Text(
                "Snapshot unavailable",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun DetectionFeedbackDialog(
    entry: DetectionHistoryEntry,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current

    val reasons = listOf(
        "Wrong category",
        "No object present",
        "Duplicate detection",
        "Other"
    )

    val labels = listOf(
        "Cow", "Monkey", "Tapir", "Dog",
        "Person", "Deer", "Elephant",
        "Monitor Lizard", "Cat"
    ).filterNot {
        it.equals(
            entry.label.trim().replace("_", " "),
            ignoreCase = true
        )
    }

    var selected by remember { mutableStateOf("") }
    var correction by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,

        title = {
            Text("Report detection")
        },

        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Detected: ${entry.label}",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    "What went wrong?",
                    style = MaterialTheme.typography.bodyMedium
                )

                for (reason in reasons) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = reason
                                correction = null
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected == reason,
                            onClick = null
                        )

                        Spacer(Modifier.width(10.dp))

                        Text(reason)
                    }
                }

                if (selected == "Wrong category") {
                    HorizontalDivider()

                    Text(
                        "Correct category (optional)",
                        style = MaterialTheme.typography.titleSmall
                    )

                    for (group in labels.chunked(2)) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (label in group) {
                                FilterChip(
                                    selected = correction == label,
                                    onClick = {
                                        correction =
                                            if (correction == label) null
                                            else label
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }

                Text(
                    "Feedback is saved locally. It does not change the AI model.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },

        confirmButton = {
            Button(
                enabled = selected.isNotEmpty(),
                onClick = {
                    val success = DetectionHistoryStore.markIncorrect(
                        context,
                        entry.id,
                        selected,
                        if (selected == "Wrong category") correction else null
                    )

                    Toast.makeText(
                        context,
                        if (success) "Feedback saved"
                        else "Could not save feedback",
                        Toast.LENGTH_SHORT
                    ).show()

                    if (success) onSaved()
                }
            ) {
                Text("Save report")
            }
        },

        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
