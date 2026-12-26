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
        // The release-specific guide must distinguish SDK archives from
        // authenticated native tools, and retain the optional external route.
        compose.onNodeWithText("Use Android SDK 36 manager to download and restore pinned Google platform/build-tools archives",substring=true).assertExists()
        compose.onNodeWithText("For in-app native JDK, AAPT2 and other authenticated packages use the owner-signed Direct Release in the primary Android profile",substring=true).assertExists()
        compose.onNodeWithText("Standard supports bundled commands and compatible SDK archives, but cannot execute newly downloaded native tools",substring=true).assertExists()
        compose.onNodeWithText("an explicitly authorized compatible external Termux runtime is another option",substring=true).assertExists()
        compose.onNodeWithText("Toolchains").performClick()
        compose.runOnIdle{assertEquals(DrawerAction.Toolchains,action)}
    }
}
