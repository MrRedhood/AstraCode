package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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

    @Test fun narrowLargeTextFolderAndBatchActionsKeepRealTouchTargetsAndLiveSelection(){
        var selected by mutableStateOf(false)
        var shortViewport by mutableStateOf(false)
        var currentListing by mutableStateOf(true)
        var expanded by mutableStateOf(setOf("src/deep"))
        var chosenPaths by mutableStateOf(emptySet<String>())
        val actualBulkActions=mutableListOf<Pair<String,Set<String>>>()
        var upRequests=0
        var minTouchPixels=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                        val realDensity=LocalDensity.current
                        SideEffect{minTouchPixels=with(realDensity){48.dp.roundToPx()}}
                        Box(Modifier.width(240.dp).then(
                            if(shortViewport)Modifier.height(430.dp)else Modifier.fillMaxHeight())){
                            FilesScreen(navigate={},rootName="Fixture",currentDirectory="src",storageLabel="Private",
                                items=listOf(row("current.txt"),AtelierFileItem("src/deep","deep","Folder",true,0,"fixture")),
                                expanded=expanded,setExpanded={expanded=it},revision="fixture" to 0,
                                loadBranch={emptyList()},selectedPaths=chosenPaths,
                                selectionMode=selected,savedWorkspaceCount=1,onAddWorkspace={},onManageWorkspaces={},
                                onNewFile={},onNewFolder={},onOpenStandaloneFile={},onManageSavedDocuments={},
                                onOpenSafetyTools={},onSelectionModeChanged={selected=it;if(!it)chosenPaths=emptySet()},
                                onToggleSelection={path,choose->chosenPaths=if(choose)chosenPaths+path else chosenPaths-path},
                                onBulkAction={actualBulkActions+=it to chosenPaths},
                                onOpenEntry={},onInspectEntry={},onLongPressEntry={},onGoUp={upRequests++},
                                listingStatus=ExplorerDirectoryStatus.READY,listingStillCurrent={currentListing})
                        }
                    }
                }
            }
        }
        fun reachable(cardTag:String,button:SemanticsNodeInteraction){
            // A short viewport can scroll the control rail while leaving a
            // real, independently scrollable file list. Bring the whole
            // actual action into view before measuring its hit target.
            val prior=button.fetchSemanticsNode().boundsInRoot
            if(prior.width<minTouchPixels||prior.height<minTouchPixels)button.performScrollTo()
            val card=compose.onNodeWithTag(cardTag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val bounds=button.assertIsDisplayed().assertIsEnabled().assertHasClickAction().fetchSemanticsNode().boundsInRoot
            assertTrue("Real 48dp accessible target: expected ${minTouchPixels}px, got $bounds",
                minTouchPixels>0&&bounds.width>=minTouchPixels&&bounds.height>=minTouchPixels)
            assertTrue("Action remains inside its card: $bounds / $card",
                bounds.left>=card.left&&bounds.right<=card.right&&bounds.top>=card.top&&bounds.bottom<=card.bottom)
        }
        val folderCard="workspace-folder-controls"
        val collapse=compose.onNodeWithContentDescription("Collapse all folders")
        val filter=compose.onNodeWithContentDescription("Filter this folder")
        val sort=compose.onNodeWithContentDescription("Sort files")
        val up=compose.onNodeWithTag("workspace-go-up")
        val select=compose.onNodeWithTag("workspace-toggle-selection")
        for(button in listOf(collapse,filter,sort,up,select))reachable(folderCard,button)
        reachable(folderCard,collapse)
        collapse.performTouchInput{click(center)}
        compose.runOnIdle{assertTrue(expanded.isEmpty())}
        reachable(folderCard,filter)
        filter.performTouchInput{click(center)}
        compose.onNodeWithTag("folder-filter").performScrollTo().assertIsDisplayed()
        val closeFilter=compose.onNodeWithContentDescription("Close filter")
        reachable(folderCard,closeFilter)
        closeFilter.performTouchInput{click(center)}
        compose.onNodeWithTag("folder-filter").assertDoesNotExist()
        reachable(folderCard,sort)
        sort.performTouchInput{click(center)}
        compose.onNodeWithText("Name").assertIsDisplayed().performClick()
        reachable(folderCard,up)
        up.performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(1,upRequests)}
        reachable(folderCard,select)
        select.performTouchInput{click(center)}
        compose.runOnIdle{assertTrue(selected);assertTrue(chosenPaths.isEmpty());shortViewport=true}
        val fileList=compose.onNodeWithTag("workspace-file-list").assertIsDisplayed()
        assertTrue("Even a short viewport preserves a real file-selection pane",
            fileList.fetchSemanticsNode().boundsInRoot.height>=minTouchPixels)
        fileList.performScrollToNode(hasTestTag("entry-current.txt"))
        // Choose a real row before dispatching any batch action.
        compose.onNodeWithTag("workspace-select-current.txt").assertIsDisplayed().performTouchInput{click(center)}
        val source=setOf("src/current.txt")
        compose.runOnIdle{assertEquals(source,chosenPaths)}
        compose.onNodeWithTag("workspace-selection-count").performScrollTo().assertIsDisplayed().assertTextEquals("1 selected")
        val actions=listOf("zip","copy","move","delete")
        for(action in actions){
            val button=compose.onNodeWithTag("workspace-bulk-"+action)
            reachable("workspace-bulk-actions",button)
            button.performTouchInput{click(center)}
        }
        val expected=actions.map{it to source}
        compose.runOnIdle{assertEquals(expected,actualBulkActions);currentListing=false}
        // A stale displayed selection still cannot dispatch destructive work.
        compose.onNodeWithTag("workspace-bulk-delete").performScrollTo().performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(expected,actualBulkActions)}
        reachable(folderCard,select)
        select.performTouchInput{click(center)}
        compose.runOnIdle{assertFalse(selected);assertTrue(chosenPaths.isEmpty())}
        compose.onNodeWithTag("workspace-bulk-actions").assertDoesNotExist()
    }
}
