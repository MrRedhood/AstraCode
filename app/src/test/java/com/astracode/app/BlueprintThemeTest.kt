package com.astracode.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.astracode.ui.theme.*
import com.astracode.ui.screens.entryColor
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class BlueprintThemeTest {
    private fun contrast(a:Color,b:Color):Float {
        val first=a.luminance()
        val second=b.luminance()
        return (maxOf(first,second)+.05f)/(minOf(first,second)+.05f)
    }
    @Test fun sapphireDefaultReadingAndActionColorsAreLegible() {
        for(surface in listOf(AtelierBackground,AtelierSurface,AtelierSurfaceRaised)) {
            for(ink in listOf(AtelierText,AtelierMutedText,AtelierChampagne,AtelierSage,AtelierWarning,AtelierError)) {
                assertTrue("Default UI ink $ink on $surface needs 4.5:1 contrast",contrast(ink,surface)>=4.5f)
            }
        }
        assertTrue(contrast(AtelierText,AtelierErrorSurface)>=4.5f)
        assertTrue(contrast(AtelierBackground,AtelierChampagne)>=4.5f)
    }

    @Test fun sapphireMaterialSchemeUsesActualAccessibleSurfaceAndActionPairs() {
        val colors = paletteColorScheme(Palette.HARBOR)
        assertEquals("Sapphire", Palette.HARBOR.label)
        assertEquals(Color(0xFF0A0D14), colors.background)
        assertEquals(Color(0xFF8CB9FF), colors.primary)
        assertEquals(Color(0xFF63D8EF), colors.secondary)
        val surfaces = listOf(
            colors.background, colors.surface, colors.surfaceVariant, colors.surfaceBright,
            colors.surfaceContainerLowest, colors.surfaceContainerLow, colors.surfaceContainer,
            colors.surfaceContainerHigh, colors.surfaceContainerHighest,
        )
        for (surface in surfaces) {
            for (ink in listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary, colors.secondary,
                colors.tertiary, colors.error)) {
                assertTrue("Default Material UI ink $ink on $surface needs 4.5:1 contrast", contrast(ink, surface) >= 4.5f)
            }
        }
        for ((ink, surface) in listOf(
            colors.onPrimary to colors.primary,
            colors.onPrimaryContainer to colors.primaryContainer,
            colors.onSecondary to colors.secondary,
            colors.onSecondaryContainer to colors.secondaryContainer,
            colors.onError to colors.error,
            colors.onErrorContainer to colors.errorContainer,
            colors.onBackground to colors.background,
        )) assertTrue("Filled action or status contrast needs 4.5:1", contrast(ink, surface) >= 4.5f)
        assertTrue("Interactive outline remains visible", contrast(colors.outline, colors.surfaceContainerHighest) >= 3f)
        assertEquals(colors.primary to colors.secondary, paletteSwatches(Palette.HARBOR))
        assertEquals(Color(0xFFFFB987), paletteSwatches(Palette.PLUM).first)
        assertEquals(Color(0xFFFFCE84), paletteSwatches(Palette.INK).first)
    }

    @Test fun explorerFileGroupAccentsFollowSelectedPalette() {
        for (palette in Palette.entries) {
            val colors = paletteColorScheme(palette)
            assertEquals(colors.primary, entryColor("Main.kt", false, colors))
            assertEquals(colors.secondary, entryColor("index.html", false, colors))
            assertEquals(colors.onSurfaceVariant, entryColor("archive.zip", false, colors))
            assertEquals(colors.primary, entryColor("app", true, colors))
            assertEquals(colors.secondary, entryColor("src", true, colors))
            assertEquals(colors.onSurfaceVariant, entryColor("assets", true, colors))
        }
    }

}
