package com.astracode.app

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LocalEditorSyntaxUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun invalidTextShowsANavigableIssueAndTheFixClearsIt() {
        val source = mutableStateOf("{\n \"rows\": [1,]\n}")
        var selectedLine = 0
        compose.setContent {
            AstraCodeTheme {
                EditorFrame("fixture.json",source.value,0,true,"","",emptyList(),
                    openIssue = {}, go = {}, jump = { selectedLine = it }, sourceTools = {},
                    localSyntaxChecks = true, explorer = {}) { Text("Editor fixture") }
            }
        }
        compose.waitUntil(7_000) { compose.onAllNodesWithTag("local-editor-syntax-jump").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("local-editor-syntax-jump").performClick()
        compose.runOnIdle { assertEquals(2,selectedLine) }
        compose.runOnIdle { source.value = "{\"rows\":[1]}" }
        compose.onNodeWithTag("local-editor-syntax").assertDoesNotExist()
    }
}
