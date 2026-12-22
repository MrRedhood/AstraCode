package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SplitEditorUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensExistingTabAsReadOnlyReferenceAndCanPromoteWithoutRewritingIt() {
        var promoted = ""
        val tab = EditorTab("ref.kt", text = "val current = 9", savedText = "val saved = 1", isLoading = false)
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.fillMaxSize()) {
                    var pinned by remember { mutableStateOf<String?>(null) }
                    if (pinned == null) SplitEditorPicker(listOf(tab)) { pinned = it }
                    else SplitEditorReference(tab, edit = { promoted = tab.path }, close = { pinned = null })
                }
            }
        }
        compose.onNodeWithText("Open split reference").performClick()
        compose.onNodeWithText("ref.kt").performClick()
        compose.onNodeWithText("Reference · read-only").assertIsDisplayed()
        compose.onNodeWithText("val current = 9").assertIsDisplayed()
        compose.onNodeWithText("val saved = 1").assertDoesNotExist()
        compose.onNodeWithText("Edit this file").performClick()
        compose.runOnIdle { assertEquals("ref.kt", promoted) }
        compose.onNodeWithText("Close split").performClick()
        compose.onNodeWithTag("split-editor-reference").assertDoesNotExist()
    }
}
