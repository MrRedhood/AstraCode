package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SplitEditorTest {
    @Test fun excludesPrimaryLoadingAndOversizedTabsWithoutDiscardingDirtySecondary() {
        val dirty = EditorTab("dirty.kt", text = "val unsaved = 5", savedText = "val original = 4", isLoading = false)
        val options = splitEditorTabs(listOf(
            EditorTab("active.kt", isLoading = false),
            EditorTab("pending.kt"),
            EditorTab("huge.kt", "a".repeat(SPLIT_SOURCE_MAX_CHARS + 1), isLoading = false),
            dirty,
        ), "active.kt")
        assertEquals(listOf(dirty), options)
        assertEquals("val unsaved = 5", options.single().text)
    }
}
