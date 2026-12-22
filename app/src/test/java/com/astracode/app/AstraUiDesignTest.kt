package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AstraUiDesignTest {
    @Test fun offlineRequestsOnlyChangeTheSelectedScreenAndKnownControls() {
        val chat = ScreenDesign(DesignScreen.Chat)
        assertEquals(110, localDesignRequest(chat, "Make chat text bigger").zoom)
        assertEquals(125, localDesignRequest(chat.copy(zoom = 125), "zoom in").zoom)
        assertEquals(80, localDesignRequest(chat.copy(zoom = 80), "zoom out").zoom)
        assertEquals(120, localDesignRequest(chat, "set zoom to 120%").zoom)
        assertEquals(DesignPalette.HighContrast, localDesignRequest(chat, "use dark high contrast").palette)
        assertEquals(DesignSpacing.Compact, localDesignRequest(ScreenDesign(DesignScreen.Editor), "compact editor").spacing)
        assertTrue(runCatching { localDesignRequest(chat, "compact editor") }.isFailure)
        assertTrue(runCatching { localDesignRequest(chat, "install a live market widget") }.isFailure)
        assertTrue(runCatching { localDesignRequest(chat, "zoom to 500%") }.isFailure)
    }

    @Test fun moveShowAndHideNeverRemoveEssentialSemantics() {
        val editor = ScreenDesign(DesignScreen.Editor)
        val moved = localDesignRequest(editor, "move Find or replace before Snippets")
        assertEquals(listOf("find", "snippets", "source", "save"), moved.order)
        val hidden = localDesignRequest(moved, "hide Snippets")
        assertEquals(listOf("find", "source"), hidden.visibleOrder)
        assertEquals(moved.order, hidden.order)
        assertEquals(moved, localDesignRequest(hidden, "add Snippets"))
        assertTrue(runCatching { localDesignRequest(editor, "remove Find or replace") }.isFailure)
        assertTrue(runCatching { localDesignRequest(editor, "hide nonexistent") }.isFailure)
    }

    @Test fun addShowsAnExistingShortcutAndPreservesStoredVersionOneDesigns() {
        val initial = ScreenDesign(DesignScreen.Editor)
        assertFalse("save" in initial.visibleOrder)
        assertTrue("save" in localDesignRequest(initial, "add Save file").visibleOrder)
        assertFalse("save" in localDesignRequest(initial.visible("save", true), "hide Save file").visibleOrder)
        val legacy = """{"version":1,"screen":"Editor","zoom":110,"spacing":"Roomy","palette":"Mint","order":["find","snippets","source"],"labels":{},"hidden":["snippets"]}"""
        val imported = ScreenDesign.decode(legacy, DesignScreen.Editor)
        assertEquals(110, imported.zoom)
        assertEquals(listOf("find", "source"), imported.visibleOrder)
        assertEquals(setOf("snippets", "save"), imported.hidden)
    }

    @Test fun designRoundTripsAndRejectsUnexpectedOrMissingControls() {
        val spec = ScreenDesign(DesignScreen.Terminal).move("logs", -2)
            .relabel("logs", "Build output").visible("tasks", false).copy(zoom = 115)
        assertEquals(spec, ScreenDesign.decode(spec.encode(), DesignScreen.Terminal))
        assertTrue(runCatching { ScreenDesign.decode(spec.encode(), DesignScreen.Chat) }.isFailure)
        assertTrue(runCatching { ScreenDesign.decode(spec.encode().replace("\"logs\"", "\"unknown\""), DesignScreen.Terminal) }.isFailure)
        assertTrue(runCatching { ScreenDesign.decode(spec.encode().replace("{", "{\"execute\":\"bad\",", ignoreCase = false), DesignScreen.Terminal) }.isFailure)
        assertEquals(1.5f, designerFontScale(1.5f, 80), .001f)
        assertEquals(1.875f, designerFontScale(1.5f, 125), .001f)
    }
}
