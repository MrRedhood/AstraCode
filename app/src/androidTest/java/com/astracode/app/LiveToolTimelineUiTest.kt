package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LiveToolTimelineUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun liveCommandFileAndSkillRowsExpandIndependentlyWithoutRawResults() {
        val events = mutableStateOf(listOf(MessageActivity(ActivityKind.COMMAND,"gradle · Exit 0",39,true,operationLabel = "Run in terminal")))
        var selected = ""
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { ChatTrace(events.value, openFile = { selected = it }, live = true) }
            }
        }
        compose.onNodeWithTag("live-work-timeline").performClick()
        compose.onNodeWithTag("chat-tool-action-0").performScrollTo().performClick()
        compose.onNodeWithText("Raw command output is not stored in this timeline.").assertExists()
        compose.runOnIdle {
            events.value = events.value + listOf(
                MessageActivity(ActivityKind.EDITED,"src/One.kt",20,true,operationLabel = "Write file"),
                MessageActivity(ActivityKind.OTHER,"Local project guide",12,true,operationLabel = "Read skill"))
        }
        compose.onNodeWithTag("chat-tool-action-1").performScrollTo().performClick()
        compose.onNodeWithText("Open recorded file").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("src/One.kt", selected) }
        compose.onNodeWithTag("chat-tool-action-2").performScrollTo().performClick()
        compose.onNodeWithText("Read skill · Reported complete").assertExists()
        compose.onNodeWithTag("chat-tool-detail-1").assertDoesNotExist()
    }
}
