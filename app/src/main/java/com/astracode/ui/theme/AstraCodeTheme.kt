package com.astracode.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Shared workspace colors, including the editor and modal surfaces.
val AtelierBackground = Color(0xFF0D131D)
val AtelierSurface = Color(0xFF182331)
val AtelierSurfaceRaised = Color(0xFF202E40)
val AtelierChampagne = Color(0xFF71E0CC)
val AtelierText = Color(0xFFE7EDF7)
val AtelierMutedText = Color(0xFFA3B2C6)
val AtelierSage = Color(0xFFACBFFF)
val AtelierBorder = Color(0xFF314359)
val AtelierWarning = Color(0xFFFFD48E)
val AtelierError = Color(0xFFFFADA8)
val AtelierErrorSurface = Color(0xFF48252D)

private val AtelierColorScheme = darkColorScheme(
    primary = AtelierChampagne,
    onPrimary = AtelierBackground,
    primaryContainer = Color(0xFF173A3E),
    onPrimaryContainer = AtelierText,
    secondary = AtelierSage,
    onSecondary = AtelierBackground,
    secondaryContainer = Color(0xFF263454),
    onSecondaryContainer = AtelierText,
    tertiary = AtelierWarning,
    onTertiary = AtelierBackground,
    error = AtelierError,
    onError = AtelierBackground,
    errorContainer = AtelierErrorSurface,
    onErrorContainer = AtelierText,
    background = AtelierBackground,
    onBackground = AtelierText,
    surface = AtelierBackground,
    onSurface = AtelierText,
    surfaceVariant = AtelierSurface,
    onSurfaceVariant = AtelierMutedText,
    surfaceTint = AtelierChampagne,
    outline = AtelierBorder,
    outlineVariant = AtelierBorder,
    inverseSurface = AtelierText,
    inverseOnSurface = AtelierBackground,
    inversePrimary = AtelierBackground,
    surfaceDim = AtelierBackground,
    surfaceBright = Color(0xFF35475D),
    surfaceContainerLowest = Color(0xFF080E17),
    surfaceContainerLow = Color(0xFF121B28),
    surfaceContainer = AtelierSurface,
    surfaceContainerHigh = AtelierSurfaceRaised,
    surfaceContainerHighest = Color(0xFF2A394C),
)

private val AtelierShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun AstraCodeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AtelierColorScheme,
        typography = Typography(),
        shapes = AtelierShapes,
        content = content,
    )
}
