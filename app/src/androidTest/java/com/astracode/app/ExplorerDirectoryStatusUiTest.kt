package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.models.AtelierFileItem
import com.astracode.ui.screens.FilesScreen
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ExplorerDirectoryStatusUiTest{
    @get:Rule val compose=createComposeRule()
    private fun row(name:String)=AtelierFileItem("src/"+name,name,"Text",false,10,"fixture")

    @Test fun pendingFailedAndSupersededListingsNeverActLikeEmptyOrCurrentFolder(){
        var phase by mutableStateOf(ExplorerDirectoryStatus.LOADING)
        var items by mutableStateOf(listOf(row("old.txt")))
        var readyToken by mutableStateOf(false)
        var selection by mutableStateOf(false)
        var refresh by mutableIntStateOf(1)
        var retries=0
        var creates=0
        var opened=""
        var bulk=""
        compose.setContent{
            AstraCodeTheme{
                CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                    FilesScreen(navigate={},rootName="Fixture",currentDirectory="src",storageLabel="Private",
                        items=items,expanded=emptySet(),setExpanded={},revision="fixture" to refresh,
                        loadBranch={emptyList()},selectedPaths=setOf("src/current.txt"),selectionMode=selection,
                        savedWorkspaceCount=1,onAddWorkspace={},onManageWorkspaces={},
                        onNewFile={creates++},onNewFolder={},onOpenStandaloneFile={},
                        onManageSavedDocuments={},onOpenSafetyTools={},onSelectionModeChanged={selection=it},
                        onToggleSelection={_,_->},onBulkAction={bulk=it},onOpenEntry={opened=it},
                        onInspectEntry={},onLongPressEntry={},onGoUp={},
                        listingStatus=phase,listingStillCurrent={readyToken},
                        onRetryListing={retries++;refresh++;phase=ExplorerDirectoryStatus.LOADING})
                }
            }
        }
        compose.onNodeWithTag("workspace-folder-loading").assertIsDisplayed()
        compose.onNodeWithTag("workspace-folder-loading-motion").assertDoesNotExist()
        compose.onNodeWithTag("entry-old.txt").assertDoesNotExist()
        compose.onNodeWithText("A clean workspace.").assertDoesNotExist()
        compose.onNodeWithTag("empty-workspace-create-file").assertDoesNotExist()

        compose.runOnIdle{phase=ExplorerDirectoryStatus.FAILED}
        compose.onNodeWithTag("workspace-folder-error").assertIsDisplayed()
        compose.onNodeWithTag("entry-old.txt").assertDoesNotExist()
        compose.onNodeWithTag("empty-workspace-create-file").assertDoesNotExist()
        compose.onNodeWithTag("workspace-folder-retry").performClick()
        compose.runOnIdle{assertEquals(1,retries);assertEquals("",opened);assertEquals(0,creates)}
        compose.onNodeWithTag("workspace-folder-loading").assertIsDisplayed()

        compose.runOnIdle{
            phase=ExplorerDirectoryStatus.READY
            items=listOf(row("current.txt"))
            readyToken=true
        }
        compose.onNodeWithTag("entry-current.txt").performClick()
        compose.runOnIdle{assertEquals("src/current.txt",opened);opened="";readyToken=false}
        // The old rendered action may still receive a tap before recomposition.
        // Its live listing token has expired, so it must not open anything.
        compose.onNodeWithTag("entry-current.txt").performClick()
        compose.runOnIdle{assertEquals("",opened);selection=true;phase=ExplorerDirectoryStatus.LOADING}
        compose.onNodeWithTag("entry-current.txt").assertDoesNotExist()
        compose.onNodeWithTag("workspace-bulk-copy").assertDoesNotExist()
        compose.onNodeWithTag("workspace-toggle-selection").assertIsEnabled()
        compose.runOnIdle{
            readyToken=true
            selection=false
            items=emptyList()
            phase=ExplorerDirectoryStatus.READY
        }
        compose.onNodeWithText("A clean workspace.").assertIsDisplayed()
        compose.onNodeWithTag("empty-workspace-create-file").performClick()
        compose.runOnIdle{assertEquals(1,creates);assertEquals("",bulk)}
    }
}
