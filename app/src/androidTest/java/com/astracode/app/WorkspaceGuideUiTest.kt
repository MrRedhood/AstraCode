package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.app.ui.drawer.DrawerAction
import com.astracode.app.ui.drawer.WorkspaceGuide
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WorkspaceGuideUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun helpDescribesCurrentProjectPickerAndLocalBuildRoutes(){
        var visible by mutableStateOf(true)
        var action:DrawerAction?=null
        compose.setContent {
            AstraCodeTheme {
                if(visible)WorkspaceGuide({visible=false}){action=it}
            }
        }
        compose.onNodeWithText("Start a project").performScrollTo().performClick()
        compose.onNodeWithText("Framework, Language and Target device",substring=true).assertExists()
        compose.onNodeWithText("New project").performClick()
        compose.runOnIdle{
            assertEquals(DrawerAction.CreateWorkspace,action);visible=true
        }
        compose.onNodeWithText("Build an APK").performScrollTo().performClick()
        compose.onNodeWithText("External Termux is optional",substring=true).assertExists()
        compose.onNodeWithText("Toolchains").performClick()
        compose.runOnIdle{assertEquals(DrawerAction.Toolchains,action)}
    }
}
