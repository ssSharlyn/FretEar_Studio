package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val FretEarDarkColorScheme = darkColorScheme(
    primary = TonicAmberGold,
    onPrimary = TonicTextDark,
    primaryContainer = StudioSurfaceElevated,
    onPrimaryContainer = StudioTextPrimary,
    secondary = ScaleKleinBlue,
    onSecondary = StudioTextPrimary,
    secondaryContainer = StudioSurfaceElevated,
    onSecondaryContainer = StudioTextPrimary,
    tertiary = MasteryEmerald,
    onTertiary = StudioCharcoal,
    background = StudioCharcoal,
    onBackground = StudioTextPrimary,
    surface = StudioCharcoal,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = StudioTextSecondary,
    outline = StudioBorder,
    error = FeedbackCoralRed,
    onError = StudioTextPrimary
)

@Composable
fun FretEarTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = FretEarDarkColorScheme,
        typography = Typography,
        content = content
    )
}
