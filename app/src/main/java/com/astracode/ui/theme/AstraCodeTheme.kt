package com.astracode.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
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

// Blueprint Workbench: graphite-petrol surfaces, warm copper actions, mint activity marks.
// These stable token names preserve existing editor and theme integrations.
val AtelierBackground = Color(0xFF0B151A)
val AtelierSurface = Color(0xFF14262B)
val AtelierSurfaceRaised = Color(0xFF20373C)
val AtelierChampagne = Color(0xFFF1BC90)
val AtelierText = Color(0xFFF4F1E8)
val AtelierMutedText = Color(0xFFAFC4C4)
val AtelierSage = Color(0xFF8DE1C4)
val AtelierBorder = Color(0xFF3C5558)
val AtelierWarning = Color(0xFFFBDD91)
val AtelierError = Color(0xFFFFAAA4)
val AtelierErrorSurface = Color(0xFF462A2A)

private val AtelierColorScheme = darkColorScheme(
    primary = AtelierChampagne,
    onPrimary = AtelierBackground,
    primaryContainer = Color(0xFF49352C),
    onPrimaryContainer = AtelierText,
    secondary = AtelierSage,
    onSecondary = AtelierBackground,
    secondaryContainer = Color(0xFF214238),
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
    surfaceBright = Color(0xFF32484B),
    surfaceContainerLowest = Color(0xFF071116),
    surfaceContainerLow = Color(0xFF0F1D21),
    surfaceContainer = AtelierSurface,
    surfaceContainerHigh = AtelierSurfaceRaised,
    surfaceContainerHighest = Color(0xFF2B4346),
)

private val AtelierShapes = Shapes(
    extraSmall = CutCornerShape(topEnd = 4.dp, bottomStart = 4.dp),
    small = CutCornerShape(topEnd = 8.dp, bottomStart = 8.dp),
    medium = CutCornerShape(topEnd = 12.dp, bottomStart = 12.dp),
    large = CutCornerShape(topEnd = 16.dp, bottomStart = 16.dp),
    extraLarge = CutCornerShape(topEnd = 22.dp, bottomStart = 22.dp),
)

private val BlueprintType = Typography().let { stock ->
    stock.copy(
        titleLarge = stock.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp),
        titleMedium = stock.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = stock.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-.4).sp),
        labelSmall = stock.labelSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, letterSpacing = .15.sp),
        labelMedium = stock.labelMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

// Historical Palette.PLUM ID remains readable; the associated preset now uses
// a warm ember workstation palette rather than the former violet decoration.
private val plum = AtelierColorScheme.copy(
    primary = Color(0xFFFFB987), surfaceTint = Color(0xFFFFB987),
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
    primary = Color(0xFFFFCE84), surfaceTint = Color(0xFFFFCE84),
    primaryContainer = Color(0xFF493218), secondary = Color(0xFFA9CEFF),
    secondaryContainer = Color(0xFF223850), background = Color.Black,
    onBackground = Color(0xFFF2EFE8), onSurface = Color(0xFFF2EFE8), onSurfaceVariant = Color(0xFFB8C0CB),
    surface = Color.Black, surfaceDim = Color.Black, surfaceVariant = Color(0xFF1A1A1B),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF101011),
    surfaceContainer = Color(0xFF1A1A1B), surfaceContainerHigh = Color(0xFF252526),
    surfaceContainerHighest = Color(0xFF333334), outline = Color(0xFF626261),
    outlineVariant = Color(0xFF424242),
)

// Palette IDs are durable; swatches describe the actual built-in preset.
internal fun paletteSwatches(palette:Palette):Pair<Color,Color> = when(palette) {
    Palette.HARBOR -> AtelierColorScheme.primary to AtelierColorScheme.secondary
    Palette.PLUM -> plum.primary to plum.secondary
    Palette.INK -> ink.primary to ink.secondary
}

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
            typography = experienceTypography(BlueprintType,experience,androidx.compose.ui.platform.LocalDensity.current.fontScale),
            shapes = experienceShapes(AtelierShapes,experience.shape),
            content = content,
        )
    }
}
