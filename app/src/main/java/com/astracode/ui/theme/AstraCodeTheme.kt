package com.astracode.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Shared workspace colors, including the editor and modal surfaces.
val AtelierBackground = Color(0xFF080812)
val AtelierSurface = Color(0xFF171629)
val AtelierSurfaceRaised = Color(0xFF242039)
val AtelierChampagne = Color(0xFFD1ABFF)
val AtelierText = Color(0xFFF5F2FF)
val AtelierMutedText = Color(0xFFC3BDD9)
val AtelierSage = Color(0xFF82DAFD)
val AtelierBorder = Color(0xFF423A60)
val AtelierWarning = Color(0xFFFFD48E)
val AtelierError = Color(0xFFFFADA8)
val AtelierErrorSurface = Color(0xFF48252D)

private val AtelierColorScheme = darkColorScheme(
    primary = AtelierChampagne,
    onPrimary = AtelierBackground,
    primaryContainer = Color(0xFF45246C),
    onPrimaryContainer = AtelierText,
    secondary = AtelierSage,
    onSecondary = AtelierBackground,
    secondaryContainer = Color(0xFF2E2550),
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
    surfaceBright = Color(0xFF3B345A),
    surfaceContainerLowest = Color(0xFF070711),
    surfaceContainerLow = Color(0xFF100F1F),
    surfaceContainer = AtelierSurface,
    surfaceContainerHigh = AtelierSurfaceRaised,
    surfaceContainerHighest = Color(0xFF332B4E),
)

private val AtelierShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

private val plum = AtelierColorScheme.copy(
    primary = Color(0xFFD7AEFF), surfaceTint = Color(0xFFD7AEFF),
    primaryContainer = Color(0xFF472F65), secondary = Color(0xFFF3B8CB),
    secondaryContainer = Color(0xFF58324C), background = Color(0xFF17131E),
    surface = Color(0xFF17131E), surfaceDim = Color(0xFF17131E),
    surfaceVariant = Color(0xFF2A2235), surfaceContainerLowest = Color(0xFF100D16),
    surfaceContainerLow = Color(0xFF201929), surfaceContainer = Color(0xFF2A2235),
    surfaceContainerHigh = Color(0xFF352945), surfaceContainerHighest = Color(0xFF433451),
    outline = Color(0xFF695678), outlineVariant = Color(0xFF483855),
)

private val ink = AtelierColorScheme.copy(
    primary = Color(0xFFFFCE84), surfaceTint = Color(0xFFFFCE84),
    primaryContainer = Color(0xFF493218), secondary = Color(0xFFA9CEFF),
    secondaryContainer = Color(0xFF223850), background = Color.Black,
    surface = Color.Black, surfaceDim = Color.Black, surfaceVariant = Color(0xFF1A1A1B),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF101011),
    surfaceContainer = Color(0xFF1A1A1B), surfaceContainerHigh = Color(0xFF252526),
    surfaceContainerHighest = Color(0xFF333334), outline = Color(0xFF626261),
    outlineVariant = Color(0xFF424242),
)

@Composable
fun AstraCodeTheme(content: @Composable () -> Unit) {
    val appearance = observeAppearance()
    val experience=com.astracode.app.rememberAstraExperience()
    val motion=com.astracode.app.rememberAstraMotionAllowed(experience)
    val baseColors = when (appearance.palette) {
        Palette.HARBOR -> AtelierColorScheme
        Palette.PLUM -> plum
        Palette.INK -> ink
    }
    val colors=experienceColors(baseColors,experience)
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        com.astracode.app.LocalAstraExperience provides experience,
        com.astracode.app.LocalAstraMotionAllowed provides motion,
        androidx.compose.material3.LocalContentColor provides colors.onBackground,
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = experienceTypography(Typography(),experience,androidx.compose.ui.platform.LocalDensity.current.fontScale),
            shapes = experienceShapes(AtelierShapes,experience.shape),
            content = content,
        )
    }
}
