package com.astracode.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.astracode.ui.theme.*
import org.junit.Assert.assertTrue
import org.junit.Test

class BlueprintThemeTest {
    private fun contrast(a:Color,b:Color):Float {
        val first=a.luminance()
        val second=b.luminance()
        return (maxOf(first,second)+.05f)/(minOf(first,second)+.05f)
    }
    @Test fun blueprintDefaultReadingAndActionColorsAreLegible() {
        for(surface in listOf(AtelierBackground,AtelierSurface,AtelierSurfaceRaised)) {
            for(ink in listOf(AtelierText,AtelierMutedText,AtelierChampagne,AtelierSage,AtelierWarning,AtelierError)) {
                assertTrue("Default UI ink $ink on $surface needs 4.5:1 contrast",contrast(ink,surface)>=4.5f)
            }
        }
        assertTrue(contrast(AtelierText,AtelierErrorSurface)>=4.5f)
        assertTrue(contrast(AtelierBackground,AtelierChampagne)>=4.5f)
    }
}
