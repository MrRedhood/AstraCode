package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidLayoutDraftTest {
    @Test fun restoresIdsLabelsOrderSelectionAndNextIdWithoutWritingXml() {
        val draft = AndroidLayoutDraft(listOf(Widget(7, "Button", "Go: now"), Widget(2, "Space", "")), 9, 7, "notes")
        assertEquals(draft, AndroidLayoutDraft.decode(draft.encode()))
        assertEquals("widget_0", draft.encode().keys.first { it.startsWith("widget_") })
        assertEquals(2, draft.widgets.size)
    }

    @Test fun rejectsCorruptedStoredStateRatherThanRestoringInvalidViews() {
        val draft = AndroidLayoutDraft(listOf(Widget(1, "TextView", "Title")), 2, 1, "valid").encode()
        assertNull(AndroidLayoutDraft.decode(draft + ("widget_0" to "1:WebView:Invalid")))
        assertNull(AndroidLayoutDraft.decode(draft + ("widget_1" to "1:Button:Duplicate")))
        assertNull(AndroidLayoutDraft.decode(draft + ("next" to "1")))
        assertNull(AndroidLayoutDraft.decode(draft + ("selection" to "99")))
        assertNull(AndroidLayoutDraft.decode(emptyMap()))
    }
}
