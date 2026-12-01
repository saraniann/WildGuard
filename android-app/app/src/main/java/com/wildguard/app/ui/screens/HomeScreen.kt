
package com.wildguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wildguard.app.ui.components.*
import com.wildguard.app.ui.theme.WildGuardTheme
import androidx.compose.ui.tooling.preview.Preview

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    onLiveClick: () -> Unit = {},
    onVideoClick: () -> Unit = {},
    onHistoryClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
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

        Spacer(modifier = Modifier.height(4.dp))

        // System status
        WgCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(
                            colors.onSurfaceVariant,
                            CircleShape
                        )
                )

                Text(
                    text = "System initializing",
                    color = colors.onSurface,
                    style = MaterialTheme.typography.titleSmall
                )
            }

            HorizontalDivider(
                color = colors.outline
            )

            StatusRow(
                label = "Detection model",
                value = "Not connected"
            )

            StatusRow(
                label = "Camera",
                value = "Inactive"
            )

            StatusRow(
                label = "Target classes",
                value = "5 categories"
            )
        }

        // Live detection feature
        Card(
            onClick = onLiveClick,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 144.dp),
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
                    horizontalArrangement =
                        Arrangement.SpaceBetween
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
                    text = "Live Detection",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.headlineMedium
                )

                Text(
                    text = "Scan the road ahead with the rear camera",
                    color = colors.onPrimary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // Video and history feature cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HomeFeatureCard(
                title = "Video analysis",
                description = "Check a recorded clip",
                symbol = "▷",
                onClick = onVideoClick,
                modifier = Modifier.weight(1f)
            )

            HomeFeatureCard(
                title = "History",
                description = "Review confirmed alerts",
                symbol = "↶",
                onClick = onHistoryClick,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Supported detection classes
        SectionLabel(text = "Supported detections")

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "Cow",
                "Monkey",
                "Tapir",
                "Dog",
                "Person"
            ).forEach { animal ->
                ClassChip(name = animal)
            }
        }

        // Prototype safety disclaimer
        Text(
            text = "WildGuard is a supplementary driver-awareness " +
                    "prototype. It cannot guarantee collision " +
                    "prevention or measure precise distance.",
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        HorizontalDivider(
            color = colors.outline
        )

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
private fun StatusRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelMedium
        )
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
    val colors = MaterialTheme.colorScheme

    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = 126.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.surface
        ),
        border = BorderStroke(
            1.dp,
            colors.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {

            Text(
                text = symbol,
                color = colors.primary,
                style = MaterialTheme.typography.headlineMedium
            )

            Text(
                text = title,
                color = colors.onSurface,
                style = MaterialTheme.typography.titleSmall
            )

            Text(
                text = description,
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    WildGuardTheme {
        HomeScreen()
    }
}
