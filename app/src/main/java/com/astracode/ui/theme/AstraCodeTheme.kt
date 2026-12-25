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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

// Midnight Sapphire: neutral ink, layered slate, sapphire actions and ice-blue highlights.
// These stable token names preserve existing editor and theme integrations.
val AtelierBackground = Color(0xFF0A0D14)
val AtelierSurface = Color(0xFF151C28)
val AtelierSurfaceRaised = Color(0xFF202B3C)
val AtelierChampagne = Color(0xFF8CB9FF)
val AtelierText = Color(0xFFF1F4F9)
val AtelierMutedText = Color(0xFFB7C2D2)
val AtelierSage = Color(0xFF63D8EF)
val AtelierBorder = Color(0xFF7585A1)
val AtelierWarning = Color(0xFFFFD68A)
val AtelierError = Color(0xFFFFAAA8)
val AtelierErrorSurface = Color(0xFF4C2735)

private val AtelierColorScheme = darkColorScheme(
    primary = AtelierChampagne,
    onPrimary = AtelierBackground,
    primaryContainer = Color(0xFF263D65),
    onPrimaryContainer = AtelierText,
    secondary = AtelierSage,
    onSecondary = AtelierBackground,
    secondaryContainer = Color(0xFF163D4C),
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
    outlineVariant = Color(0xFF344258),
    inverseSurface = AtelierText,
    inverseOnSurface = AtelierBackground,
    inversePrimary = AtelierBackground,
    surfaceDim = AtelierBackground,
    surfaceBright = Color(0xFF31425B),
    surfaceContainerLowest = Color(0xFF070A10),
    surfaceContainerLow = Color(0xFF101620),
    surfaceContainer = AtelierSurface,
    surfaceContainerHigh = AtelierSurfaceRaised,
    surfaceContainerHighest = Color(0xFF29374C),
)

private val AtelierShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val SapphireType = Typography().let { stock ->
    stock.copy(
        titleLarge = stock.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp),
        titleMedium = stock.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = stock.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-.4).sp),
        labelSmall = stock.labelSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, letterSpacing = .15.sp),
        labelMedium = stock.labelMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

// Alternative palettes retain their existing stable IDs and explicit colors.
// Only the default HARBOR visual language has changed.
private val plum = AtelierColorScheme.copy(
    primary = Color(0xFFFFB987), onPrimary = Color(0xFF1C1714), onSecondary = Color(0xFF1C1714), surfaceTint = Color(0xFFFFB987),
    primaryContainer = Color(0xFF5B3528), secondary = Color(0xFFC9E3A0),
    secondaryContainer = Color(0xFF39452D), background = Color(0xFF1C1714),
    surface = Color(0xFF1C1714), surfaceDim = Color(0xFF1C1714),
    surfaceVariant = Color(0xFF302720), surfaceContainerLowest = Color(0xFF15110F),
    surfaceContainerLow = Color(0xFF221B17), surfaceContainer = Color(0xFF302720),
    surfaceContainerHigh = Color(0xFF3D3028), surfaceContainerHighest = Color(0xFF493B30),
    onSurface = Color(0xFFF9EFE4), onBackground = Color(0xFFF9EFE4),
    onSurfaceVariant = Color(0xFFD1BFAE), surfaceBright = Color(0xFF554438),
    outline = Color(0xFF766555), outlineVariant = Color(0xFF59483C),
)

private val ink = AtelierColorScheme.copy(
    primary = Color(0xFFFFCE84), onPrimary = Color.Black, onSecondary = Color.Black, surfaceTint = Color(0xFFFFCE84),
    primaryContainer = Color(0xFF493218), secondary = Color(0xFFA9CEFF),
    secondaryContainer = Color(0xFF223850), background = Color.Black,
    onBackground = Color(0xFFF2EFE8), onSurface = Color(0xFFF2EFE8), onSurfaceVariant = Color(0xFFB8C0CB),
    surface = Color.Black, surfaceDim = Color.Black, surfaceVariant = Color(0xFF1A1A1B),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF101011),
    surfaceContainer = Color(0xFF1A1A1B), surfaceContainerHigh = Color(0xFF252526),
    surfaceContainerHighest = Color(0xFF333334), outline = Color(0xFF626261),
    outlineVariant = Color(0xFF424242),
)

// Palette IDs are durable; both swatches and rendered surfaces share this source.
internal fun paletteColorScheme(palette:Palette) = when(palette) {
    Palette.HARBOR -> AtelierColorScheme
    Palette.PLUM -> plum
    Palette.INK -> ink
}
internal fun paletteSwatches(palette:Palette):Pair<Color,Color> =
    paletteColorScheme(palette).let { it.primary to it.secondary }

@Composable
fun AstraCodeTheme(content: @Composable () -> Unit) {
    val appearance = observeAppearance()
    val experience=com.astracode.app.rememberAstraExperience()
    val motion=com.astracode.app.rememberAstraMotionAllowed(experience)
    val baseColors = paletteColorScheme(appearance.palette)
    val colors=experienceColors(baseColors,experience)
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        com.astracode.app.LocalAstraExperience provides experience,
        com.astracode.app.LocalAstraMotionAllowed provides motion,
        androidx.compose.material3.LocalContentColor provides colors.onBackground,
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = experienceTypography(SapphireType,experience,androidx.compose.ui.platform.LocalDensity.current.fontScale),
            shapes = experienceShapes(AtelierShapes,experience.shape),
            content = content,
        )
    }
}
