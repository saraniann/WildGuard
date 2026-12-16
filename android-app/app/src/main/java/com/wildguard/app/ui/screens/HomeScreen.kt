
package com.wildguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wildguard.app.ai.DetectionHistoryEntry
import com.wildguard.app.ai.DetectionHistoryStore
import com.wildguard.app.ui.theme.WildGuardTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    onLiveClick: () -> Unit = {},
    onVideoClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = MaterialTheme.colorScheme

    var history by remember {
        mutableStateOf<List<DetectionHistoryEntry>>(emptyList())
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

    val todayCount = remember(history) {

        val calendar = Calendar.getInstance()

        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)

        val startOfDay = calendar.timeInMillis

        history.count {
            it.timestamp >= startOfDay
        }
    }

    val categoryCount = remember(history) {

        history
            .map { it.label.lowercase(Locale.ROOT) }
            .distinct()
            .size
    }

    val averageConfidence = remember(history) {

        if (history.isEmpty()) {
            0
        } else {
            (history.map { it.confidence }.average() * 100).toInt()
        }
    }

    val recentDetections = remember(history) {
        history.take(4)
    }

    val dateFormat = remember {
        SimpleDateFormat(
            "dd MMM, hh:mm a",
            Locale.getDefault()
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {

        // WildGuard branding
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        colors.primary,
                        RoundedCornerShape(14.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = "W",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Column {

                Text(
                    text = "WildGuard",
                    color = colors.onBackground,
                    style = MaterialTheme.typography.headlineMedium
                )

                Text(
                    text = "Wildlife & road awareness",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        // Dashboard heading
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {

            Text(
                text = "Dashboard",
                style = MaterialTheme.typography.titleLarge
            )

            Text(
                text = "Your wildlife detection overview",
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        // Statistics
        Text(
            text = "Detection Statistics",
            style = MaterialTheme.typography.titleMedium
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            DashboardStatCard(
                title = "Total Detections",
                value = history.size.toString(),
                modifier = Modifier.weight(1f)
            )

            DashboardStatCard(
                title = "Today's Detections",
                value = todayCount.toString(),
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {

            DashboardStatCard(
                title = "Categories",
                value = categoryCount.toString(),
                modifier = Modifier.weight(1f)
            )

            DashboardStatCard(
                title = "Avg. Confidence",
                value = if (history.isEmpty()) "--"
                else "$averageConfidence%",
                modifier = Modifier.weight(1f)
            )
        }

        // Main live detection card
        Card(
            onClick = onLiveClick,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 150.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = colors.primary
            )
        ) {

            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {

                    Text(
                        text = "LIVE MONITORING",
                        color = colors.onPrimary,
                        style = MaterialTheme.typography.labelMedium
                    )

                    Text(
                        text = "↗",
                        color = colors.onPrimary,
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                Text(
                    text = "Scan & Driving Mode",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Scan wildlife or monitor while using navigation apps.",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.bodyMedium
                )

                Text(
                    text = "Open Live Detection →",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        // Other features
        Text(
            text = "Quick Access",
            style = MaterialTheme.typography.titleMedium
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            HomeFeatureCard(
                title = "Video Analysis",
                description = "Analyse recorded clips",
                symbol = "▷",
                onClick = onVideoClick,
                modifier = Modifier.weight(1f)
            )

            HomeFeatureCard(
                title = "History",
                description = "Review detections",
                symbol = "↶",
                onClick = onHistoryClick,
                modifier = Modifier.weight(1f)
            )
        }

        // Recent activity
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = "Recent Activity",
                style = MaterialTheme.typography.titleMedium
            )

            TextButton(
                onClick = onHistoryClick
            ) {
                Text("View All")
            }
        }

        if (recentDetections.isEmpty()) {

            Card(
                modifier = Modifier.fillMaxWidth()
            ) {

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {

                    Text(
                        text = "No recent activity",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text(
                        text = "Your detected animals will appear here.",
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

        } else {

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                recentDetections.forEach { entry ->

                    RecentDetectionCard(
                        entry = entry,
                        formattedDate = dateFormat.format(
                            Date(entry.timestamp)
                        )
                    )
                }
            }
        }

        // Supported detection classes
        Text(
            text = "Supported Detections",
            style = MaterialTheme.typography.titleMedium
        )

        val classes = listOf(
            "Cow",
            "Monkey",
            "Tapir",
            "Dog",
            "Person",
            "Deer"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            classes.take(3).forEach { animal ->

                ClassChip(name = animal)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            classes.drop(3).forEach { animal ->

                ClassChip(name = animal)
            }
        }

        // Safety disclaimer
        Text(
            text = "WildGuard is a supplementary driver-awareness prototype. It cannot guarantee collision prevention or measure precise distance.",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        HorizontalDivider(color = colors.outline)

        Text(
            text = "CAT304 · Group 39",
            modifier = Modifier.fillMaxWidth(),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun DashboardStatCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp)
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {

            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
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
private fun RecentDetectionCard(
    entry: DetectionHistoryEntry,
    formattedDate: String
) {

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = entry.label.take(1).uppercase(),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {

                Text(
                    text = entry.label.replaceFirstChar {
                        it.titlecase(Locale.getDefault())
                    },
                    style = MaterialTheme.typography.titleSmall
                )

                Text(
                    text = formattedDate,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Text(
                text = "${(entry.confidence * 100).toInt()}%",
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun HomeFeatureCard(
    title: String,
    description: String,
    symbol: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {

    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = 126.dp),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline
        )
    ) {

        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {

            Text(
                text = symbol,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.headlineMedium
            )

            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall
            )

            Text(
                text = description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ClassChip(
    name: String
) {

    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {

        Text(
            text = name,
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 7.dp
            ),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {

    WildGuardTheme {
        HomeScreen()
    }
}
