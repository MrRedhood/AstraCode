package com.astracode.app

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import java.nio.file.Files
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun activeStudioControlsStayAboveScrolledOutputAndOfferOnlySupportedStop(){
        var active by mutableStateOf(true)
        var stopping by mutableStateOf(false)
        var profile by mutableStateOf<PhoneBuild?>(PhoneBuild.DEBUG)
        var externalStarted by mutableStateOf<Long?>(null)
        var stops=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,1.5f)){
                AstraCodeTheme{
                    CompositionLocalProvider(LocalAstraMotionAllowed provides false) {
                        Column(Modifier.width(260.dp).height(400.dp)){
                            if(active)StudioActiveTaskControls(
                                if(externalStarted==null)"Running debug APK" else "Installing Python",
                                profile,stopping,externalStarted,onStop={stops++;stopping=true})
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){
                                repeat(40){Text("Task output line "+it)}
                                Text("Latest output",Modifier.testTag("studio-test-log-end"))
                            }
                        }
                    }
                }
            }
        }
        val stop=compose.onNodeWithTag("studio-stop-task")
        stop.assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("studio-test-log-end").performScrollTo().assertIsDisplayed()
        stop.assertIsDisplayed()
        val bounds=stop.getUnclippedBoundsInRoot()
        assertTrue("Stop remains a full-width touch target",bounds.right-bounds.left>=240.dp&&bounds.bottom-bounds.top>=48.dp)
        stop.performClick()
        stop.assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Stop requested · waiting for cleanup…").assertIsDisplayed()
        compose.onNodeWithTag("studio-work-activity-motion").assertDoesNotExist()
        compose.runOnIdle{assertEquals(1,stops);active=false}
        stop.assertDoesNotExist()
        compose.onNodeWithTag("studio-work-activity").assertDoesNotExist()
        compose.runOnIdle{
            profile=null
            stopping=false
            externalStarted=SystemClock.elapsedRealtime()-61_000
            active=true
        }
        compose.onNodeWithText("Installing Python").assertIsDisplayed()
        compose.onNodeWithTag("studio-external-elapsed").assertIsDisplayed().assertTextContains("Elapsed ",substring=true)
        compose.onNodeWithText("External service",substring=true).assertIsDisplayed()
        stop.assertDoesNotExist()
        compose.runOnIdle{active=false;assertEquals(1,stops)}
        compose.onNodeWithTag("studio-external-elapsed").assertDoesNotExist()
    }

    @Test fun primaryBuildActionsKeepLocalAndReviewedExternalRoutesDistinct(){
        var companion by mutableStateOf(false)
        var local=""
        var reviewed:PhoneBuild?=null
        compose.setContent{
            AstraCodeTheme{
                Column(Modifier.verticalScroll(rememberScrollState())){
                    StudioPrimaryBuildActions(companion,false,{local=it},{reviewed=it})
                }
            }
        }
        compose.onNodeWithText("Debug APK").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(":app:assembleDebug",local);assertEquals(null,reviewed)}
        compose.onNodeWithText("Release APK").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(":app:assembleRelease",local);companion=true}
        compose.onNodeWithText(PhoneBuild.DEBUG.label).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(PhoneBuild.DEBUG,reviewed);assertEquals(":app:assembleRelease",local)}
    }

    @Test fun actualPersistentTerminalReportsOpenShellInsteadOfRunningCommand(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"studio-shell-state").toFile()
        val terminal=EmbeddedTerminal(context,root)
        try{
            compose.setContent{
                AstraCodeTheme{
                    TerminalPane(terminal,root.absolutePath,Modifier.fillMaxSize())
                }
            }
            compose.onNodeWithTag("terminal-shell-state").assertTextEquals("Not started")
            compose.onNodeWithTag("start-pty").assertIsDisplayed().performClick()
            compose.waitUntil(15_000){
                runCatching{
                    compose.onNodeWithTag("terminal-shell-state").assertTextEquals("Shell open")
                    true
                }.getOrDefault(false)
            }
            compose.onNodeWithTag("embedded-terminal").assertIsDisplayed()
            compose.onNodeWithText("Running",substring=false).assertDoesNotExist()
            compose.onNodeWithText("End session").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("terminal-shell-state").assertTextEquals("Not started")
            compose.onNodeWithTag("embedded-terminal").assertDoesNotExist()
        }finally{
            compose.runOnIdle{terminal.closeWorkspace()}
            root.deleteRecursively()
        }
    }

    @Test fun externalPackageRowsDistinguishUnknownAndObservedStatusAndRequireReview(){
        val group=PhoneRuntime.packages.single{it.label=="C / C++"}
        var observed by mutableStateOf<Set<String>?>(null)
        var reviewing by mutableStateOf<PackageGroup?>(null)
        var confirmed:PackageGroup?=null
        var calls=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,1.5f)){
                AstraCodeTheme{
                    Column(Modifier.width(260.dp).verticalScroll(rememberScrollState())){
                        ExternalToolPackageRow(group,observed){reviewing=group}
                    }
                    reviewing?.let{selected->
                        ExternalPackageReviewDialog(selected,observed,{calls++;confirmed=selected;reviewing=null},{reviewing=null})
                    }
                }
            }
        }
        val row=compose.onNodeWithTag("external-package-row-"+group.label).assertIsDisplayed()
        val status=compose.onNodeWithTag("external-package-status-"+group.label,useUnmergedTree=true)
        val bounds=row.getUnclippedBoundsInRoot()
        assertTrue("One full package card is the accessible review action",
            bounds.right-bounds.left>=240.dp&&bounds.bottom-bounds.top>=72.dp)
        status.assertTextEquals("Not checked")
        row.performClick()
        compose.onNodeWithText("Install C / C++?").assertIsDisplayed()
        compose.onNodeWithText("pkg install -y "+group.packages).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(group.check).performScrollTo().assertIsDisplayed()
        compose.runOnIdle{assertEquals(0,calls)}
        compose.onNodeWithTag("external-package-dismiss").assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(0,calls);observed=setOf("clang")}
        status.assertTextEquals("1 / 4 installed at last check")
        compose.runOnIdle{observed=group.packages.split(' ').toSet()}
        status.assertTextEquals("Installed at last check")
        compose.onNodeWithText("Review install / update",useUnmergedTree=true).assertIsDisplayed()
        row.performClick()
        compose.onNodeWithText("Review C / C++ install / update?").assertIsDisplayed()
        compose.onNodeWithText("not a forced reinstall",substring=true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle{assertEquals(0,calls)}
        compose.onNodeWithTag("external-package-confirm").assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(1,calls);assertEquals(group,confirmed);observed=null}
        status.assertTextEquals("Not checked")
    }

}
