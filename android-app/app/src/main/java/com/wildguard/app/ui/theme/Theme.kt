package com.wildguard.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    secondary = DarkAccent,
    onSecondary = DarkOnPrimary,
    tertiary = DarkAccent,
    background = DarkBackground,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkContainer,
    onSurfaceVariant = DarkMutedText,
    surfaceContainer = DarkContainer,
    surfaceContainerLow = DarkSurface,
    surfaceContainerHigh = DarkContainer,
    surfaceContainerHighest = DarkContainer,
    outline = DarkOutline,
    outlineVariant = DarkOutline,
    primaryContainer = DarkContainer,
    onPrimaryContainer = DarkPrimary,
    secondaryContainer = DarkContainer,
    onSecondaryContainer = DarkText,
    error = HazardRed,
    onError = OnHazardRed
)

private val LightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    secondary = LightAccent,
    onSecondary = LightText,
    tertiary = LightAccent,
    background = LightBackground,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightContainer,
    onSurfaceVariant = LightMutedText,
    surfaceContainer = LightContainer,
    surfaceContainerLow = LightSurface,
    surfaceContainerHigh = LightContainer,
    surfaceContainerHighest = LightContainer,
    outline = LightOutline,
    outlineVariant = LightOutline,
    primaryContainer = LightContainer,
    onPrimaryContainer = LightPrimary,
    secondaryContainer = LightContainer,
    onSecondaryContainer = LightText,
    error = HazardRed,
    onError = OnHazardRed
)

@Composable
fun WildGuardTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        DarkColorScheme
    } else {
        LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
