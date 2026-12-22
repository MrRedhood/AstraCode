package com.astracode.app

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class EditorMiniAstraBotUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun optionalMiniRobotOpensChatFromTheEditorAndDoesNotNeedAProvider() {
        val enabled = mutableStateOf(false)
        var destination: Destination? = null
        compose.setContent {
            AstraCodeTheme {
                EditorFrame("Fixture.kt","fun test() = Unit",0,false,"","",emptyList(),
                    openIssue = {}, go = { destination = it }, jump = {}, sourceTools = {},
                    miniMascot = if (enabled.value) EditorMascotState(AstraWorkspaceOptions(idleGestures = false),null,null) else null,
                    explorer = {}) { Text("Editor fixture") }
            }
        }
        compose.onNodeWithTag("editor-mini-astrabot").assertDoesNotExist()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithTag("editor-mini-astrabot").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Destination.CHAT,destination) }
    }
}
