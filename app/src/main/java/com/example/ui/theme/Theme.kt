package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val AiRingDarkColorScheme = darkColorScheme(
    primary = AlabasterPrimary,
    onPrimary = InkOnPrimary,
    primaryContainer = ElevatedSurface,
    onPrimaryContainer = AlabasterPrimary,
    secondary = PewterSecondary,
    onSecondary = InkOnPrimary,
    secondaryContainer = GraphiteSurfaceVariant,
    onSecondaryContainer = AlabasterPrimary,
    tertiary = ZincTertiary,
    onTertiary = AlabasterPrimary,
    background = ObsidianBg,
    onBackground = AlabasterPrimary,
    surface = CharcoalSurface,
    onSurface = AlabasterPrimary,
    surfaceVariant = GraphiteSurfaceVariant,
    onSurfaceVariant = PewterSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = GraphiteSurfaceVariant,
    surfaceContainerHigh = ElevatedSurface,
    surfaceContainerHighest = HairlineOutline,
    outline = HairlineOutline,
    outlineVariant = SubtleOutlineVariant,
    error = CallDeclineRed,
    onError = AlabasterPrimary
)

private val AiRingShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AiRingTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = AiRingDarkColorScheme,
        typography = AiRingTypography,
        shapes = AiRingShapes,
        content = content
    )
}
