
package com.wildguard.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

import com.wildguard.app.ai.DetectionHistoryEntry
import com.wildguard.app.ai.DetectionHistoryStore

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen() {

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var history by remember {
        mutableStateOf<List<DetectionHistoryEntry>>(emptyList())
    }

    var showClearDialog by remember {
        mutableStateOf(false)
    }

    var selectedFilter by remember {
        mutableStateOf("All")
    }

    fun refreshHistory() {
        history = DetectionHistoryStore.load(context)
    }

    DisposableEffect(lifecycleOwner) {

        val observer = LifecycleEventObserver { _, event ->

            if (event == Lifecycle.Event.ON_RESUME) {
                refreshHistory()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val filters = listOf(
        "All",
        "Cow",
        "Monkey",
        "Tapir",
        "Dog",
        "Deer"
    )

    val filteredHistory = remember(history, selectedFilter) {

        if (selectedFilter == "All") {
            history
        } else {
            history.filter {
                it.label.equals(selectedFilter, ignoreCase = true)
            }
        }
    }

    val animalCount = history
        .map { it.label.lowercase(Locale.ROOT) }
        .distinct()
        .size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {

        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            Column {

                Text(
                    text = "Detection History",
                    style = MaterialTheme.typography.headlineMedium
                )

                Text(
                    text = "Review your recorded detections",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "${history.size} records",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge
            )
        }

        // Statistics
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            StatisticCard(
                title = "Total",
                count = history.size,
                modifier = Modifier.weight(1f)
            )

            StatisticCard(
                title = "Categories",
                count = animalCount,
                modifier = Modifier.weight(1f)
            )

            StatisticCard(
                title = "Animals",
                count = history.count {
                    it.label.lowercase(Locale.ROOT) != "person"
                },
                modifier = Modifier.weight(1f)
            )
        }

        // Animal category counts
        Text(
            text = "Detection Categories",
            style = MaterialTheme.typography.titleMedium
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            filters.forEach { filter ->

                val count = if (filter == "All") {
                    history.size
                } else {
                    history.count {
                        it.label.equals(filter, ignoreCase = true)
                    }
                }

                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = {
                        selectedFilter = filter
                    },
                    label = {
                        Text("$filter ($count)")
                    }
                )
            }
        }

        // Clear history
        if (history.isNotEmpty()) {

            OutlinedButton(
                onClick = {
                    showClearDialog = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clear History")
            }
        }

        HorizontalDivider()

        // History records
        if (filteredHistory.isEmpty()) {

            Box(
                modifier = Modifier
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {

                    Text(
                        text = if (history.isEmpty())
                            "No detections yet"
                        else
                            "No ${selectedFilter.lowercase()} detections",

                        style = MaterialTheme.typography.titleLarge
                    )

                    Text(
                        text = if (history.isEmpty())
                            "Detected animals will appear here."
                        else
                            "Try selecting another category.",

                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

        } else {

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {

                items(
                    items = filteredHistory,
                    key = { it.id }
                ) { entry ->

                    HistoryCard(entry)
                }
            }
        }
    }

    // Clear confirmation
    if (showClearDialog) {

        AlertDialog(

            onDismissRequest = {
                showClearDialog = false
            },

            title = {
                Text("Clear detection history?")
            },

            text = {
                Text(
                    "All saved detection records will be permanently deleted."
                )
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        DetectionHistoryStore.clear(context)

                        history = emptyList()
                        selectedFilter = "All"
                        showClearDialog = false
                    }
                ) {
                    Text("Clear")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        showClearDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StatisticCard(
    title: String,
    count: Int,
    modifier: Modifier = Modifier
) {

    Card(
        modifier = modifier
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text(
                text = count.toString(),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary
            )

            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HistoryCard(
    entry: DetectionHistoryEntry
) {

    val dateFormat = remember {
        SimpleDateFormat(
            "dd MMM yyyy, hh:mm a",
            Locale.getDefault()
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {

                Text(
                    text = entry.label.replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(Locale.getDefault())
                        else it.toString()
                    },
                    style = MaterialTheme.typography.titleLarge
                )

                Text(
                    text = "${(entry.confidence * 100).toInt()}%",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (entry.hazardLevel != null && entry.hazardScore != null) {
                Text(
                    text = "Visual attention: ${entry.hazardLevel} (${entry.hazardScore}/100)",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            EncounterLocationDetails(entry)
            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Text(
                    text = "Confidence",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = "${"%.1f".format(Locale.US, entry.confidence * 100)}%"
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Text(
                    text = "Detection time",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = dateFormat.format(Date(entry.timestamp)),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
