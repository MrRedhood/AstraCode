package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WorkbenchDirectoryUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun systemCardsSearchFilterAndOpenOnlyAnEnabledRoute() {
        var category by mutableStateOf("All")
        var query by mutableStateOf("")
        var opened=""
        var legacy=""
        val settings=AstraExperiencePrefs(disabled=setOf(ExperienceModule.AGENTS,ExperienceModule.VISUAL))
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    WorkbenchDirectory(settings,category,query,{category=it},{query=it},true,
                        open={opened=it.id},legacy={legacy=it})
                }
            }
        }
        compose.onNodeWithTag("workbench-open-swarm").assertDoesNotExist()
        compose.onNodeWithTag("workbench-open-bridge").assertDoesNotExist()
        compose.onNodeWithTag("workbench-open-canvas").assertDoesNotExist()
        compose.onNodeWithTag("workbench-system-search").performTextInput("runtime")
        compose.onNodeWithTag("workbench-open-runtime").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("runtime",opened) }
        compose.onNodeWithTag("workbench-open-data").assertDoesNotExist()
        compose.onNodeWithTag("workbench-system-search").performScrollTo().performTextReplacement("")
        compose.onNodeWithTag("workbench-category-builds").performScrollTo().performClick()
        compose.onNodeWithTag("workbench-open-engine").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("workbench-legacy-builds").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Builds",legacy) }
    }
}
