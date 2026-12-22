package com.astracode.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class MissionDependenciesUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dependencyPanelShowsActualWaitingAndResumableTasks() {
        val tasks = listOf(Assignment("Write data",listOf("Data.kt")),Assignment("Render output",listOf("View.kt"),setOf(1)))
        val state = mutableStateOf(MissionState(MissionSpec(),"Fixture","id",phase = MissionPhase.IMPLEMENT,
            assignmentGraph = missionAssignmentGraph(tasks,assignmentWaves(tasks,2))))
        compose.setContent { AstraCodeTheme { MissionAssignmentGraphPanel(state.value,false) } }
        compose.onNodeWithTag("mission-dependency-graph").performClick()
        compose.onNodeWithText("Waiting for prerequisites",substring = true).assertIsDisplayed()
        compose.onNodeWithText("Prerequisites: #1",substring = true).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(wave = 1,validatedWorkers = setOf(0)) }
        compose.onNodeWithText("Validated proposal",substring = true).assertIsDisplayed()
        compose.onNodeWithText("Ready to resume",substring = true).assertIsDisplayed()
    }
}
