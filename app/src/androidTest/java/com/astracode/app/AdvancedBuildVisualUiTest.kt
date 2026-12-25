package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class AdvancedBuildVisualUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun statusShowsOnlyActualReceiptAndCounts() {
        var running by mutableStateOf(true)
        var complete by mutableStateOf(false)
        var artifacts by mutableIntStateOf(0)
        compose.setContent { AstraCodeTheme{VisualBuildReceipt(running,complete,artifacts,0,false)} }
        compose.onNodeWithTag("build-visual-summary").assertIsDisplayed()
        compose.onNodeWithText("Executing").assertExists()
        compose.onNodeWithText("Build exited successfully").assertDoesNotExist()
        compose.runOnIdle{running=false;complete=true;artifacts=1}
        compose.onNodeWithText("Build exited successfully").assertExists()
        compose.onNodeWithText("Valid archives").assertExists()
        compose.runOnIdle{running=true;complete=false;artifacts=0}
        compose.onNodeWithText("Executing").assertExists()
    }

    @Test fun liveBuildReceiptShowsStopThenFreezesActualElapsedAndSourceProof(){
        var receipt by mutableStateOf(ManualBuildDisplay.begin(1000))
        var unsaved by mutableStateOf(false)
        compose.setContent{
            AstraCodeTheme{
                VisualBuildReceipt(receipt.stage.active,receipt.stage==ManualBuildStage.SUCCEEDED,0,0,true,receipt,unsaved)
            }
        }
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Preparing build")
        compose.runOnIdle{receipt=receipt.started()}
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Executing")
        compose.runOnIdle{receipt=receipt.stopping()}
        compose.onNodeWithTag("manual-build-stage").assertTextContains("Stop requested",substring=true)
        compose.onNodeWithText("Build exited successfully").assertDoesNotExist()
        compose.runOnIdle{receipt=receipt.started().inspecting().finalizing()}
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Saving build receipt")
        compose.runOnIdle{receipt=receipt.finish(ManualBuildStage.CANCELLED,62000,null,null,null)}
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Build cancelled")
        compose.onNodeWithTag("manual-build-elapsed").assertTextEquals("Elapsed 01:01")
        compose.onNodeWithTag("manual-build-source-receipt").assertDoesNotExist()
        compose.runOnIdle{
            receipt=ManualBuildDisplay.begin(1000).started().inspecting().finalizing()
                .finish(ManualBuildStage.SUCCEEDED,3000,0,"old","new")
            unsaved=true
        }
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Build exited successfully")
        compose.onNodeWithTag("manual-build-source-receipt").assertTextContains("changed during the run",substring=true)
        compose.onNodeWithText("Unsaved editor changes are not included in this recorded build.").assertExists()
        compose.onNodeWithTag("manual-build-elapsed").assertTextEquals("Elapsed 00:02")
        compose.runOnIdle{receipt=ManualBuildDisplay(ManualBuildStage.BLOCKED,recovery=ManualBuildRecovery.TOOLCHAINS)}
        compose.onNodeWithTag("manual-build-stage").assertTextEquals("Blocked before launch")
        compose.onNodeWithTag("manual-build-elapsed").assertDoesNotExist()
    }

}
