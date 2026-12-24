package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AdvancedDirectoryRoutingUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun newSystemsCanBeFilteredAndDedicatedTerminalAndGitActionsOpen() {
        var category by mutableStateOf("All")
        var query by mutableStateOf("")
        var selected=""
        compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
            WorkbenchDirectory(AstraExperiencePrefs(),category,query,{category=it},{query=it},true,{selected=it.id},{})
        }}}
        compose.onNodeWithTag("workbench-category-advanced").performScrollTo().performClick()
        compose.onNodeWithTag("workbench-open-mind").assertDoesNotExist()
        val ids=listOf("terminal-pro","git-pro","network-pro","toolchain-pro","preview-pro","editor-x","assets","architect","device-pro","workspace-pro","kernel","sandbox","doctor","blocks","bench","zero")
        ids.forEach{id->
            compose.onNodeWithTag("workbench-open-"+id).performScrollTo().performClick()
            compose.runOnIdle{assertEquals(id,selected)}
        }
    }
}
