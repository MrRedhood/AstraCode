package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ScreenPixelBaselineTest {
    private fun uniform(width: Int = 48, height: Int = 64, color: Int = 0xff000000.toInt()) =
        ScreenPixelBaseline.sample(width,height) { _,_ -> color }

    @Test fun storesAndReopensAnExactSample() {
        val saved = requireNotNull(ScreenPixelBaseline.decode(uniform().record()))
        assertEquals(0,saved.compare(uniform()).basisPoints)
        assertTrue(saved.compare(uniform()).passes(0))
        assertFalse(saved.compare(uniform(width = 49)).passes(10))
        assertEquals(10_000,saved.compare(uniform(color = -1)).basisPoints)
    }

    @Test fun ignoresTinyChannelNoiseButDetectsAVisibleBlock() {
        val baseline = uniform()
        assertEquals(0,baseline.compare(uniform(color = 0xff0a0a0a.toInt())).basisPoints)
        val change = ScreenPixelBaseline.sample(48,64) { x,y ->
            if (x < 10 && y < 10) -1 else 0xff000000.toInt()
        }
        assertTrue(baseline.compare(change).basisPoints in 320..335)
        assertFalse(baseline.compare(change).passes(3))
        assertTrue(baseline.compare(change).passes(5))
    }
}
