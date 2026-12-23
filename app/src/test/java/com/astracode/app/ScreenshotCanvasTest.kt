package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ScreenshotCanvasTest {
    @Test fun responseIsStrictComponentDataNotExecutableSource() {
        val components=parseScreenshotCanvas("""{"items":[{"kind":"TITLE","label":"Welcome"},{"kind":"BUTTON","label":"Continue"}]}""")
        assertEquals(listOf(1,2),components.map{it.id})
        assertEquals(listOf(CanvasKind.TITLE,CanvasKind.BUTTON),components.map{it.kind})
        assertEquals(components,parseCanvas(CanvasFramework.COMPOSE,generateCanvas(CanvasDraft(CanvasFramework.COMPOSE,"com.astra.canvas",components)))?.items)
        assertTrue(runCatching{parseScreenshotCanvas("""{"items":[{"kind":"SCRIPT","label":"run"}]}""")}.isFailure)
        assertTrue(runCatching{parseScreenshotCanvas("""{"items":[{"kind":"TEXT","label":"x","command":"rm -rf ."}]}""")}.isFailure)
        assertTrue(runCatching{parseScreenshotCanvas("""{"items":[{"kind":"TEXT","label":"x"}],"source":"code"}""")}.isFailure)
    }
}
