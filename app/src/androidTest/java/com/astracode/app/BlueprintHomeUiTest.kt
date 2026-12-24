package com.astracode.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.astracode.ui.screens.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BlueprintHomeUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun visibleBlueprintHomeRetainsModelPromptAndProjectControls() {
        var prompt by mutableStateOf("")
        var action=""
        compose.setContent {
            AstraCodeTheme {
                EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="Developer",model="Example model",
                    markPosition={},prompt=prompt,onPrompt={prompt=it},onContinue={action=it},
                    navigate={action=it.name},projects=emptyList(),onSelectProject={},
                    onWorkspaces={},onNewProject={action="new"},onNewFile={},onOpenExternalFile={},
                    recent=emptyList(),onResume={},onAttach={}
                )
            }
        }
        compose.onNodeWithText("WORKBENCH · START").assertIsDisplayed()
        compose.onNodeWithTag("home-model").performClick()
        compose.runOnIdle{assertEquals("MODELS",action)}
        compose.onNodeWithTag("home-prompt").performScrollTo().performTextInput("Build a demo")
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("Build a demo",prompt);assertEquals("Build",action)}
        compose.onNodeWithTag("home-workbench").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("WORKBENCH",action)}
        compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("new",action)}
    }
}
