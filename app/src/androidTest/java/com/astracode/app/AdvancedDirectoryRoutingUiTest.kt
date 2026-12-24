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
import kotlinx.coroutines.sync.Mutex
import java.nio.file.Files
import java.util.UUID
import com.astracode.filesystem.FileManagementSystem

class AdvancedDirectoryRoutingUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun focusedLateStationResetsScrollAndOpensRealHeader(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-route").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
            val id=UUID.randomUUID().toString()
            val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("advanced-route",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
            var terminal=false
            val access=ChatAccess(null,root.path,{error("Unexpected command")},{},shelf=run.shelf)
            run.latest={access}
            compose.setContent{AstraCodeTheme{
                val scroll=rememberScrollState()
                Column(Modifier.verticalScroll(scroll)){
                    Workbench(run,rememberCoroutineScope(),access,openTerminal={terminal=true},scrollTop={scroll.scrollTo(0)}){}
                }
            }}
            compose.onNodeWithTag("workbench-category-advanced").performScrollTo().performClick()
            compose.onNodeWithTag("workbench-open-zero").performScrollTo().performClick()
            compose.onNodeWithTag("workbench-focused-header").assertIsDisplayed()
            compose.onNodeWithTag("astra-zero-status").assertExists()
            compose.onNodeWithTag("workbench-back-directory").performClick()
            compose.onNodeWithTag("workbench-open-git-pro").performScrollTo().performClick()
            compose.onNodeWithTag("workbench-focused-header").assertIsDisplayed()
            compose.onNodeWithText("Stage").assertExists()
            compose.onNodeWithTag("workbench-back-directory").performClick()
            compose.onNodeWithTag("workbench-open-terminal-pro").performScrollTo().performClick()
            compose.runOnIdle{assertEquals(true,terminal)}
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun newSystemsCanBeFilteredAndDedicatedTerminalAndGitActionsOpen() {
        var category by mutableStateOf("All")
        var query by mutableStateOf("")
        var selected=""
        compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
            WorkbenchDirectory(AstraExperiencePrefs(),category,query,{category=it},{query=it},true,{selected=it.id},{})
        }}}
        compose.onNodeWithTag("workbench-category-advanced").performScrollTo().performClick()
        compose.onNodeWithTag("workbench-open-mind").assertDoesNotExist()
        val ids=listOf("terminal-pro","git-pro","network-pro","toolchain-pro","preview-pro","editor-x","assets","architect","device-pro","workspace-pro","kernel","sandbox","doctor","blocks","bench","zero","test-evidence","workspace-problems")
        ids.forEach{id->
            compose.onNodeWithTag("workbench-open-"+id).performScrollTo().performClick()
            compose.runOnIdle{assertEquals(id,selected)}
        }
    }
}
