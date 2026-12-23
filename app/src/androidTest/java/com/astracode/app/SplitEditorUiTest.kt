package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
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

    @Test fun wideEditorFrameRoutesEditsAndSecondarySaveToTheirOwnOpenBuffers() {
        var tabs by mutableStateOf(listOf(
            EditorTab("Primary.kt",text="primary",savedText="primary",isLoading=false),
            EditorTab("Secondary.kt",text="secondary",savedText="secondary",isLoading=false)))
        var primary = "Primary.kt"
        var saved: Pair<String,String>? = null
        fun update(path: String, value: String): Boolean {
            tabs = tabs.map { if (it.path == path) it.copy(text=value) else it }
            return true
        }
        compose.setContent {
            AstraCodeTheme {
                // Use logical wide-screen constraints even on the portrait CI emulator.
                CompositionLocalProvider(LocalDensity provides Density(.4f,1f)) {
                    EditorFrame(primary,tabs.first { it.path == primary }.text,0,false,"","",emptyList(),
                        openIssue = {},go = {},jump = {},sourceTools = {},
                        comparisonTabs = tabs,comparisonWorkspace = "fixture",
                        selectPrimary = { primary = it },editSecondary = ::update,
                        saveSecondary = { path -> saved = path to tabs.first { it.path == path }.text },
                        explorer = {}) {
                        BasicTextField(tabs.first { it.path == primary }.text,
                            { update(primary,it) },modifier=Modifier.testTag("primary-editor-fixture"))
                    }
                }
            }
        }
        compose.onNodeWithText("Open split reference").performClick()
        compose.onNodeWithText("Secondary.kt").performClick()
        compose.onNodeWithTag("primary-editor-fixture").performTextReplacement("primary changed")
        compose.onNodeWithTag("split-editor-input").performTextReplacement("secondary changed")
        compose.onNodeWithText("Save split").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("primary changed",tabs.first { it.path == primary }.text)
            assertEquals("secondary changed",tabs.first { it.path == "Secondary.kt" }.text)
            assertEquals("Secondary.kt" to "secondary changed",saved)
            assertEquals("Primary.kt",primary)
        }
    }

    @Test fun editableSplitWritesItsOwnBufferAndSavesWithoutPromotingPrimary() {
        val primary = "Primary.kt"
        var active = primary
        var tab by mutableStateOf(EditorTab("Secondary.kt", text = "previous", savedText = "previous", isLoading = false))
        var saved = ""
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.fillMaxSize()) {
                    SplitEditorReference(tab,edit = { active = tab.path },close = {},
                        onTextChange = { changed -> tab = tab.copy(text = changed); true },
                        save = { saved = tab.text; tab = tab.copy(savedText = tab.text) })
                }
            }
        }
        compose.onNodeWithTag("split-editor-input").performTextReplacement("val separate = 42")
        compose.onNodeWithText("Save split").performClick()
        compose.runOnIdle {
            assertEquals(primary,active)
            assertEquals("val separate = 42",saved)
            assertEquals(tab.text,tab.savedText)
        }
        compose.onNodeWithText("Edit this file").performClick()
        compose.runOnIdle { assertEquals("Secondary.kt",active) }
    }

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
