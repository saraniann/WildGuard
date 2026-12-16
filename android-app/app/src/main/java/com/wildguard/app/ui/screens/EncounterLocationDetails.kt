package com.wildguard.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.wildguard.app.ai.DetectionHistoryEntry
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun EncounterLocationDetails(entry: DetectionHistoryEntry) {
    val location = entry.location
    if (location == null) {
        if (entry.encounterId != null) {
            Text("Location not recorded", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val context = LocalContext.current
    val coordinates = String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude)
    Text("Phone location at encounter: $coordinates",
        style = MaterialTheme.typography.bodyMedium)
    val accuracyPrefix = if (location.approximate) "Approximate · " else ""
    Text("${accuracyPrefix}Reported accuracy ±${location.accuracyMeters.roundToInt()} m · Fix age ${location.fixAgeMillis / 1000f}s",
        style = MaterialTheme.typography.bodySmall)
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
