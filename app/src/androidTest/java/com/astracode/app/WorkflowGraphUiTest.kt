package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WorkflowGraphUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun visualEdgesCanBeEditedWithoutChangingConfirmationOrRunningSteps() {
        val draft = mutableStateOf(listOf(FlowNode("Navigator", "", emptySet(), true),
            FlowNode("Dependencies", "", setOf(1), true)))
        compose.setContent {
            AstraCodeTheme {
                Column { WorkflowGraphDesigner(draft.value, editable = true) { draft.value = it } }
            }
        }
        compose.onNodeWithText("Open workflow graph").performClick()
        compose.onNodeWithTag("workflow-dependency-graph").assertExists()
        compose.onNodeWithTag("workflow-graph-node-2").performClick()
        compose.onNodeWithText("Step 2 prerequisites").assertIsDisplayed()
        compose.onNodeWithText("After step 1").assertIsSelected().performClick().assertIsNotSelected()
        compose.runOnIdle {
            assertEquals(emptySet<Int>(), draft.value[1].after)
            assertTrue(draft.value[1].confirm)
        }
    }
}
