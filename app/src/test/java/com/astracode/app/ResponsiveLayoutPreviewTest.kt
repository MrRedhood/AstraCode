package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ResponsiveLayoutPreviewTest {
    @Test fun fitsWideLogicalLayoutsIntoPhoneWithoutUpscaling() {
        assertEquals(.5f,viewportScale(400f,ResponsiveViewport.Tablet),.001f)
        assertEquals(1f,viewportScale(700f,ResponsiveViewport.Phone),.001f)
        assertTrue(ResponsiveViewport.Unfolded.width>ResponsiveViewport.Folded.width)
        assertTrue(ResponsiveViewport.Landscape.width>ResponsiveViewport.Landscape.height)
    }
}
