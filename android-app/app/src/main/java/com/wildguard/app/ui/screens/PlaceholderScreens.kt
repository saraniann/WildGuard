
package com.wildguard.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wildguard.app.ui.components.WgCard

@Composable
fun LiveDetectionScreen() {
    PlaceholderScreen(
        title = "Live Detection",
        description = "Monitor the road using the rear camera",
        message = "Camera integration pending"
    )
}

@Composable
fun VideoAnalysisScreen() {
    PlaceholderScreen(
        title = "Video Analysis",
        description = "Analyze recorded road footage",
        message = "Video processing pending"
    )
}

@Composable
fun HistoryScreen() {
    PlaceholderScreen(
        title = "Detection History",
        description = "Review previously confirmed alerts",
        message = "History module pending"
    )
}

@Composable
fun SettingsScreen(
    darkTheme: Boolean,
    onThemeChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Application preferences",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        WgCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Dark mode",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text(
                        text = "Use the dark Canopy theme",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = darkTheme,
                    onCheckedChange = onThemeChange
                )
            }
        }

        WgCard {
            Text(
                text = "About WildGuard",
                style = MaterialTheme.typography.titleMedium
            )

            Text("Version 1.0 Prototype")
            Text("CAT304 - Group 39")

            HorizontalDivider()

            Text(
                text = "WildGuard is a supplementary driver-awareness prototype.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PlaceholderScreen(
    title: String,
    description: String,
    message: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = description,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(modifier = Modifier.height(16.dp))

        WgCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "Coming soon",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
