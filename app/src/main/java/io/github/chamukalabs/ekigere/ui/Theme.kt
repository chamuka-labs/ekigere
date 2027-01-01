package io.github.chamukalabs.ekigere.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val Scheme = lightColorScheme(
    primary = LandColors.INK,
    onPrimary = LandColors.PAPER,
    primaryContainer = LandColors.LINE,
    onPrimaryContainer = LandColors.INK,
    secondary = LandColors.MUTED,
    onSecondary = LandColors.PAPER,
    secondaryContainer = LandColors.BRAND_BLUE,
    onSecondaryContainer = LandColors.INK,
    tertiary = LandColors.MUTED,
    onTertiary = LandColors.PAPER,
    background = LandColors.PAPER,
    onBackground = LandColors.INK,
    surface = LandColors.PAPER,
    onSurface = LandColors.INK,
    surfaceVariant = LandColors.LINE,
    onSurfaceVariant = LandColors.INK,
    surfaceContainerLowest = LandColors.PAPER,
    surfaceContainerLow = LandColors.PAPER,
    surfaceContainer = LandColors.PAPER,
    surfaceContainerHigh = LandColors.PAPER,
    surfaceContainerHighest = LandColors.LINE,
    outline = LandColors.MUTED,
    error = LandColors.AVOID,
)

/** Always light: a dark screen is unreadable in the sun. */
@Composable
fun LandTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)
