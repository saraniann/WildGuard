
package com.wildguard.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildguard.app.ui.screens.*

enum class WildGuardTab(
    val label: String,
    val symbol: String
) {
    HOME("Home", "⌂"),
    LIVE("Live", "◎"),
    VIDEO("Video", "▷"),
    HISTORY("History", "↶"),
    SETTINGS("Settings", "⚙")
}

@Composable
fun WildGuardNavigation(
    darkTheme: Boolean,
    onThemeChange: (Boolean) -> Unit
) {
    var selectedTab by rememberSaveable {
        mutableStateOf(WildGuardTab.HOME)
    }

    BackHandler(
        enabled = selectedTab != WildGuardTab.HOME
    ) {
        selectedTab = WildGuardTab.HOME
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,

        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                WildGuardTab.entries.forEach { tab ->

                    NavigationBarItem(
                        selected = selectedTab == tab,

                        onClick = {
                            selectedTab = tab
                        },

                        icon = {
                            Text(
                                text = tab.symbol,
                                fontSize = 24.sp
                            )
                        },

                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },

                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor =
                                MaterialTheme.colorScheme.primary,

                            selectedTextColor =
                                MaterialTheme.colorScheme.primary,

                            indicatorColor =
                                MaterialTheme.colorScheme.primaryContainer,

                            unselectedIconColor =
                                MaterialTheme.colorScheme.onSurfaceVariant,

                            unselectedTextColor =
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }
    ) { innerPadding ->

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {

                WildGuardTab.HOME -> HomeScreen(
                    onLiveClick = {
                        selectedTab = WildGuardTab.LIVE
                    },

                    onVideoClick = {
                        selectedTab = WildGuardTab.VIDEO
                    },

                    onHistoryClick = {
                        selectedTab = WildGuardTab.HISTORY
                    }
                )

                WildGuardTab.LIVE ->
                    LiveDetectionScreen()

                WildGuardTab.VIDEO ->
                    VideoAnalysisScreen()

                WildGuardTab.HISTORY ->
                    HistoryScreen()

                WildGuardTab.SETTINGS ->
                    SettingsScreen(
                        darkTheme = darkTheme,
                        onThemeChange = onThemeChange
                    )
            }
        }
    }
}
