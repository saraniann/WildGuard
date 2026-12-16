package com.wildguard.app.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wildguard.app.ai.DetectionHistoryStore
import com.wildguard.app.account.dashboardName
import java.text.DateFormat
import java.util.Date
import java.util.Calendar
import kotlin.math.roundToInt

@Composable
fun HomeScreen(
    onLiveClick: () -> Unit = {},
    onVideoClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val prefs = remember(context) { context.getSharedPreferences("wildguard_history", Context.MODE_PRIVATE) }
    var records by remember { mutableStateOf(DetectionHistoryStore.load(context)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            records = DetectionHistoryStore.load(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val name = dashboardName().trim().substringBefore(' ').take(22)
    val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("WildGuard", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        Text(if (name.isBlank()) greeting else "$greeting, $name", style = MaterialTheme.typography.headlineMedium)
        DrivePanel()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onLiveClick, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Live camera") }
            OutlinedButton(onClick = onVideoClick, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text("Review media") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent encounters", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onHistoryClick) { Text("History") }
        }
        Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.clickable(onClick = onHistoryClick).padding(horizontal = 16.dp)) {
                if (records.isEmpty()) Text("No saved encounters yet.", Modifier.padding(vertical = 20.dp), color = scheme.onSurfaceVariant)
                records.sortedByDescending { it.timestamp }.take(3).forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.label, style = MaterialTheme.typography.titleSmall)
                            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.timestamp)),
                                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                        Text("${(entry.confidence * 100).roundToInt()}% confidence", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Text("Detections can be wrong or missed. Stay focused on the road.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}
