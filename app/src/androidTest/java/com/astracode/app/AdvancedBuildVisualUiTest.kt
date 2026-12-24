package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class AdvancedBuildVisualUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun statusShowsOnlyActualReceiptAndCounts() {
        var running by mutableStateOf(true)
        var complete by mutableStateOf(false)
        var artifacts by mutableIntStateOf(0)
        compose.setContent { AstraCodeTheme{VisualBuildReceipt(running,complete,artifacts,0,false)} }
        compose.onNodeWithTag("build-visual-summary").assertIsDisplayed()
        compose.onNodeWithText("Executing").assertExists()
        compose.onNodeWithText("Build exited successfully").assertDoesNotExist()
        compose.runOnIdle{running=false;complete=true;artifacts=1}
        compose.onNodeWithText("Build exited successfully").assertExists()
        compose.onNodeWithText("Valid archives").assertExists()
        compose.runOnIdle{running=true;complete=false;artifacts=0}
        compose.onNodeWithText("Executing").assertExists()
    }
}
