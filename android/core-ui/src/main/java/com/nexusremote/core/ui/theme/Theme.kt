package com.nexusremote.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NexusDarkColorScheme = darkColorScheme(
    primary = NexusColors.AccentBlue,
    onPrimary = NexusColors.TextPrimary,
    primaryContainer = NexusColors.AccentBlueDim,
    onPrimaryContainer = NexusColors.TextPrimary,
    secondary = NexusColors.AccentViolet,
    onSecondary = NexusColors.TextPrimary,
    background = NexusColors.Background,
    onBackground = NexusColors.TextPrimary,
    surface = NexusColors.Surface,
    onSurface = NexusColors.TextPrimary,
    surfaceVariant = NexusColors.SurfaceElevated,
    onSurfaceVariant = NexusColors.TextSecondary,
    outline = NexusColors.Border,
    error = NexusColors.Error,
    onError = NexusColors.TextPrimary
)

@Composable
fun NexusRemoteTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = NexusDarkColorScheme,
        typography = NexusTypography,
        content = content
    )
}
