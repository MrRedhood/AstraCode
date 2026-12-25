package com.astracode.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class ManagedToolTransferUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualTransferControlsFollowAcquisitionAndInstallPhases(){
        val spec=ToolTransferSpec.sdk(pocketSdkComponents.first())
        val phase=mutableStateOf(ToolTransferPhase.DOWNLOADING)
        val meter=mutableStateOf<ToolTransferProgress?>(ToolTransferProgress(35.5,355,1000))
        var paused=0
        var resumed=0
        var cancelled=0
        compose.setContent{
            AstraCodeTheme {
                ToolTransferCard(ToolTransferState(spec,phase.value,61000,resumeAllowed=phase.value==ToolTransferPhase.PAUSED),
                    meter.value,61000,
                    {paused++;phase.value=ToolTransferPhase.PAUSED},
                    {resumed++;phase.value=ToolTransferPhase.DOWNLOADING},
                    {cancelled++;phase.value=ToolTransferPhase.CANCELLED})
            }
        }
        compose.onNodeWithTag("tool-transfer-elapsed").assertTextEquals("Elapsed 01:01")
        compose.onNodeWithTag("tool-transfer-percentage").assertTextContains("35.5%",substring=true)
        compose.onNodeWithTag("pause-tool-transfer").performClick()
        compose.onNodeWithTag("resume-tool-transfer").assertExists()
        compose.onNodeWithTag("resume-tool-transfer").performClick()
        compose.runOnIdle{meter.value=null}
        compose.onNodeWithTag("tool-transfer-percentage").assertTextEquals("Percentage unavailable")
        compose.onNodeWithTag("cancel-tool-transfer").performClick()
        compose.onNodeWithTag("cancel-tool-transfer").assertDoesNotExist()
        compose.runOnIdle{phase.value=ToolTransferPhase.INSTALLING;meter.value=ToolTransferProgress(20.0)}
        compose.onNodeWithTag("pause-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("cancel-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("resume-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("tool-transfer-percentage").assertTextContains("20.0%",substring=true)
        compose.runOnIdle{assertEquals(1,paused);assertEquals(1,resumed);assertEquals(1,cancelled)}
    }

    @Test fun compactLargeTextTransferActionsRemainReachableAndTruthful(){
        val spec=ToolTransferSpec.sdk(pocketSdkComponents.first())
        val phase=mutableStateOf(ToolTransferPhase.DOWNLOADING)
        var actions=0
        compose.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme {
                    Box(Modifier.width(240.dp).verticalScroll(rememberScrollState())){
                        ToolTransferCard(ToolTransferState(spec,phase.value,61000,resumeAllowed=phase.value==ToolTransferPhase.PAUSED),
                            if(phase.value==ToolTransferPhase.DOWNLOADING)ToolTransferProgress(18.0,180,1000) else null,
                            61000,
                            {actions++;phase.value=ToolTransferPhase.PAUSED},
                            {actions++;phase.value=ToolTransferPhase.DOWNLOADING},
                            {actions++;phase.value=ToolTransferPhase.CANCELLED})
                    }
                }
            }
        }
        compose.onNodeWithTag("tool-transfer-elapsed").performScrollTo().assertTextEquals("Elapsed 01:01")
        compose.onNodeWithTag("tool-transfer-percentage").performScrollTo().assertTextContains("18.0%",substring=true)
        fun control(tag:String):SemanticsNodeInteraction {
            val node=compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertIsEnabled()
            val bounds=node.getUnclippedBoundsInRoot()
            assertTrue("Full-width large-font transfer control "+tag,
                bounds.right-bounds.left>=180.dp&&bounds.bottom-bounds.top>=48.dp)
            return node
        }
        control("pause-tool-transfer").performClick()
        compose.onNodeWithTag("tool-transfer-percentage").assertDoesNotExist()
        control("resume-tool-transfer").performClick()
        control("cancel-tool-transfer").performClick()
        compose.onNodeWithTag("resume-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("pause-tool-transfer").assertDoesNotExist()
        compose.runOnIdle { assertEquals(3,actions) }
    }

    @Test fun failedNativeInstallOffersLocalInspectionInsteadOfFakeResume(){
        val spec=ToolTransferSpec.apt(listOf("git"))
        val current=mutableStateOf(ToolTransferState(spec,ToolTransferPhase.FAILED,45000,
            message="Package state needs inspection.",recoveryRequired=true))
        var inspected=0
        compose.setContent{
            AstraCodeTheme{
                ToolTransferCard(current.value,null,45000,{},{},{},{
                    inspected++
                    current.value=current.value.copy(phase=ToolTransferPhase.INSPECTING)
                })
            }
        }
        compose.onNodeWithTag("resume-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("cancel-tool-transfer").assertDoesNotExist()
        compose.onNodeWithTag("inspect-tool-installation").assertIsDisplayed().performClick()
        compose.onNodeWithText("Inspecting package database").assertExists()
        compose.onNodeWithTag("tool-transfer-percentage").assertDoesNotExist()
        compose.onNodeWithTag("inspect-tool-installation").assertDoesNotExist()
        compose.runOnIdle{assertEquals(1,inspected)}
    }

}
