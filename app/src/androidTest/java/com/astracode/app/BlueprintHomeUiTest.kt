package com.astracode.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertTextContains
import com.astracode.app.ui.drawer.WorkspaceKind
import com.astracode.app.ui.drawer.WorkspaceUi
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
        var model by mutableStateOf("Choose model")
        var action=""
        compose.setContent {
            AstraCodeTheme {
                EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="Developer",model=model,providerLabel="Example API",
                    markPosition={},prompt=prompt,onPrompt={prompt=it},onContinue={action=it},
                    navigate={action=it.name},projects=emptyList(),onSelectProject={},
                    onWorkspaces={},onNewProject={action="new"},onNewFile={},onOpenExternalFile={},
                    recent=emptyList(),onResume={},onAttach={}
                )
            }
        }
        compose.onNodeWithText("WORKBENCH · START").assertIsDisplayed()
        val modelCard=compose.onNodeWithTag("home-model").performScrollTo()
        modelCard.assertTextContains("AI model · Example API").assertTextContains("Choose model")
        compose.runOnIdle{model="Example model"}
        modelCard.assertTextContains("Example model").assertTextContains("AI model · Example API").performClick()
        compose.runOnIdle{assertEquals("MODELS",action)}
        compose.onNodeWithTag("home-prompt").performScrollTo().performTextInput("Build a demo")
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("Build a demo",prompt);assertEquals("Build",action)}
        compose.onNodeWithTag("home-workbench").assertDoesNotExist()
        compose.onNodeWithTag("home-agents").assertDoesNotExist()
        compose.onNodeWithTag("home-extensions").assertDoesNotExist()
        compose.onNodeWithTag("home-terminal-status").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("TERMINAL",action)}
        compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("new",action)}
    }

    @Test fun currentProjectAndActualOperationCardsNavigateAndReflectChanges() {
        var action=""
        var build by mutableStateOf(HomeOperationState.Working)
        var terminal by mutableStateOf(HomeOperationState.SessionOpen)
        val project=WorkspaceUi("app","Demo site",WorkspaceKind.Managed,"App-managed workspace","",2,true)
        compose.setContent {
            AstraCodeTheme {
                EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="",model="Example model",
                    markPosition={},prompt="",onPrompt={},onContinue={action=it},navigate={action=it.name},
                    projects=listOf(project),onSelectProject={action=it.id},onWorkspaces={action="manage"},
                    onNewProject={},onNewFile={},onOpenExternalFile={},recent=listOf("src/index.js"),
                    onResume={action=it},onAttach={},buildState=build,terminalState=terminal
                )
            }
        }
        compose.onNodeWithTag("home-active-workspace").performScrollTo().assertTextContains("Demo site").performClick()
        compose.runOnIdle { assertEquals("app",action) }
        val buildCard=compose.onNodeWithTag("home-build-status").performScrollTo().assertTextContains("In progress")
        val bounds=buildCard.getUnclippedBoundsInRoot()
        assertTrue("Operation cards stay at least 48dp tall",bounds.bottom-bounds.top>=48.dp)
        buildCard.performClick()
        compose.runOnIdle {
            assertEquals("BUILD",action)
            build=HomeOperationState.ArtifactReady
        }
        compose.onNodeWithTag("home-build-status").assertTextContains("Last artifact available")
        compose.onNodeWithTag("home-terminal-status").performScrollTo().assertTextContains("Session open").performClick()
        compose.runOnIdle {
            assertEquals("TERMINAL",action)
            terminal=HomeOperationState.ResultAvailable
        }
        compose.onNodeWithTag("home-terminal-status").assertTextContains("Last result available")
        compose.onNodeWithTag("home-git").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("GIT",action) }
        compose.onNodeWithText("src/index.js").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("src/index.js",action) }
    }
}
