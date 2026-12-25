package com.wildguard.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wildguard.app.ai.DetectionHistoryEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun EncounterLocationDetails(entry: DetectionHistoryEntry) {
    val location = entry.location
    val context = LocalContext.current
    val dateFormat = remember {
        SimpleDateFormat(
            "dd MMM yyyy, hh:mm a",
            Locale.getDefault()
        )
    }

    if (location != null) {
        val coordinates = String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude)
        Text("Phone location at encounter: $coordinates",
            style = MaterialTheme.typography.bodyMedium)
        val accuracyPrefix = if (location.approximate) "Approximate · " else ""
        Text("${accuracyPrefix}Reported accuracy ±${location.accuracyMeters.roundToInt()} m · Fix age ${location.fixAgeMillis / 1000f}s",
            style = MaterialTheme.typography.bodySmall)
    } else if (entry.encounterId != null) {
        Text("Location not recorded", style = MaterialTheme.typography.bodySmall)
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (location != null) {
            TextButton(onClick = {
                // Explicit user action only. The chosen maps app handles the coordinates.
                val point = "${location.latitude},${location.longitude}"
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$point?q=$point")))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, "No maps app installed", Toast.LENGTH_SHORT).show()
                } catch (e: SecurityException) {
                    Toast.makeText(context, "Unable to open maps app", Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("Open in maps")
            }
        }

        OutlinedButton(onClick = {
            val animalName = entry.label.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            }
            val timeStr = dateFormat.format(Date(entry.timestamp))
            val shareText = buildString {
                append("⚠️ WildGuard Wildlife Encounter Alert!\n\n")
                append("• Animal/Object: $animalName\n")
                if (entry.hazardLevel != null && entry.hazardScore != null) {
                    append("• Visual Attention: ${entry.hazardLevel} (${entry.hazardScore}/100)\n")
                }
                append("• Confidence: ${"%.1f".format(Locale.US, entry.confidence * 100)}%\n")
                append("• Time: $timeStr\n")
                if (location != null) {
                    append("• Location: %.5f, %.5f\n".format(Locale.US, location.latitude, location.longitude))
                    append("• Google Maps Pin: https://maps.google.com/?q=${location.latitude},${location.longitude}\n")
                } else {
                    append("• Location: Not recorded\n")
                }
            }

            val sendIntent = Intent().apply {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_TEXT, shareText)
                type = "text/plain"
            }
            val shareIntent = Intent.createChooser(sendIntent, "Share Wildlife Encounter")
            try {
                context.startActivity(shareIntent)
            } catch (e: Exception) {
                Toast.makeText(context, "Unable to share encounter", Toast.LENGTH_SHORT).show()
            }
        }) {
            Text("Share Encounter")
        }
    }
}
