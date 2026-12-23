package com.astracode.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ProjectCorrectionMemoryUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun explicitCorrectionSurvivesReopenButDoesNotCrossWorkspace() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val memory=ProjectCorrectionMemory(context,workspace)
        val include=mutableStateOf(false)
        val show=mutableStateOf(true)
        compose.setContent {
            AstraCodeTheme { if(show.value) ProjectCorrectionDialog(memory,include.value,{include.value=it},{show.value=false}) }
        }
        compose.waitUntil(15_000) { runCatching{compose.onNodeWithText("Task topic").assertIsEnabled()}.isSuccess }
        compose.onNodeWithText("Task topic").performTextInput("Gradle wrapper")
        compose.onNodeWithText("Approved correction").performTextInput("Keep the pinned version")
        compose.onNodeWithText("Save approved correction").performScrollTo().performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Remove correction").fetchSemanticsNodes().isNotEmpty() }
        val saved=ProjectCorrectionMemory(context,workspace).list().single()
        assertEquals("Gradle wrapper",saved.trigger)
        assertEquals("Keep the pinned version",saved.correction)
        assertFalse(include.value)
        assertTrue(ProjectCorrectionMemory(context,workspace+"other").list().isEmpty())
        compose.onNodeWithText("Remove correction").performScrollTo().performClick()
        compose.waitUntil(15_000) { ProjectCorrectionMemory(context,workspace).list().isEmpty() }
        compose.runOnIdle { show.value=false }
        compose.waitForIdle()
    }
}
