package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astra.canvas.AstraCanvasScreen
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ComponentCanvasUiTest {
    @get:Rule val composeRule=createComposeRule()
    @Test fun generatedComposeFixtureRendersAndInvokesRealActionId() {
        var called=0
        composeRule.setContent { AstraCodeTheme { AstraCanvasScreen { called=it } } }
        composeRule.onNodeWithText("Canvas fixture").assertExists()
        composeRule.onNodeWithText("Input fixture").assertExists()
        composeRule.onNodeWithText("Check fixture").assertExists()
        composeRule.onNodeWithText("Run fixture").performClick()
        composeRule.runOnIdle { assertEquals(2,called) }
    }
}
