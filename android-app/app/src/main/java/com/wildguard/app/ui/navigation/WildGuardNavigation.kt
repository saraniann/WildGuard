package com.wildguard.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import com.wildguard.app.ui.screens.*

enum class WildGuardTab(val label: String) {
    HOME("Home"), LIVE("Live"), VIDEO("Media"), HISTORY("History"), SETTINGS("Settings")
}

@Composable
private fun TabIcon(tab: WildGuardTab) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24f
        fun point(x: Int, y: Int) = Offset(x*u,y*u)
        fun line(a: Int,b: Int,c: Int,d: Int) =
            drawLine(ink,point(a,b),point(c,d),1.9f*u,androidx.compose.ui.graphics.StrokeCap.Round)
        val outline = Stroke(1.9f*u)
        when (tab) {
            WildGuardTab.HOME -> {
                line(2,11,12,3); line(12,3,22,11); line(5,9,5,21); line(19,9,19,21)
                line(5,21,10,21); line(14,21,19,21); line(10,21,10,15); line(14,21,14,15); line(10,15,14,15)
            }
            WildGuardTab.LIVE -> {
                drawCircle(ink,5*u,style=outline)
                for (x in listOf(3,21)) for (y in listOf(3,21)) {
                    line(x,y,if(x==3) 8 else 16,y); line(x,y,x,if(y==3) 8 else 16)
                }
            }
            WildGuardTab.VIDEO -> {
                drawRoundRect(ink,point(2,4),Size(20*u,16*u),androidx.compose.ui.geometry.CornerRadius(3*u),style=outline)
                line(10,9,15,12);line(15,12,10,15);line(10,15,10,9)
            }
            WildGuardTab.HISTORY -> {
                drawArc(ink,210f,300f,false,point(3,3),Size(18*u,18*u),style=outline)
                line(3,4,3,9);line(3,9,8,9);line(12,7,12,12);line(12,12,16,15)
            }
            WildGuardTab.SETTINGS -> {
                for ((y,x) in listOf(6 to 8,12 to 16,18 to 10)) {
                    line(3,y,x-2,y);line(x+2,y,21,y);drawCircle(ink,2*u,point(x,y),style=outline)
                }
            }
        }
    }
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

                        icon = { TabIcon(tab) },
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
