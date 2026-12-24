package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AstraTouchUiTest{
    @get:Rule val compose=createComposeRule()

    @Test fun persistedReachControlsAlignAndRouteWithoutReplacingNormalNavigation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val previous=AstraExperienceStore.read(context)
        val editor=mutableStateOf(true);val modal=mutableStateOf(false);val canSave=mutableStateOf(false)
        val actions=mutableListOf<String>()
        try{
            AstraExperienceStore.save(context,previous.copy(reach=ExperienceReach.LEFT,touchHaptic=false))
            compose.setContent{
                AstraCodeTheme{
                    Box(Modifier.fillMaxWidth()){
                        AstraTouchBottomBar(rememberAstraExperience(),modal.value,editor.value,!editor.value,canSave.value,
                            {actions+="menu"},{actions+="tree"},{actions+="search"},{actions+="save"},{actions+="home"}){
                            Text("Normal nav",Modifier.testTag("normal-nav"))
                        }
                    }
                }
            }
            val left=compose.onNodeWithTag("astra-reach-menu").fetchSemanticsNode().boundsInRoot.left
            compose.onNodeWithTag("astra-reach-save").assertIsNotEnabled()
            compose.onNodeWithTag("normal-nav").assertDoesNotExist()
            compose.onNodeWithTag("astra-reach-tree").performClick()
            compose.runOnIdle{
                assertEquals(listOf("tree"),actions)
                canSave.value=true
                AstraExperienceStore.save(context,AstraExperienceStore.read(context).copy(reach=ExperienceReach.RIGHT))
            }
            compose.waitUntil(5000){compose.onNodeWithTag("astra-reach-menu").fetchSemanticsNode().boundsInRoot.left>left+1f}
            compose.onNodeWithTag("astra-reach-save").performClick()
            compose.runOnIdle{assertEquals(listOf("tree","save"),actions);editor.value=false}
            compose.onNodeWithTag("normal-nav").assertExists()
            compose.onNodeWithTag("astra-reach-home").performClick()
            compose.runOnIdle{assertEquals(listOf("tree","save","home"),actions);modal.value=true}
            compose.onNodeWithTag("astra-touch-reach-row").assertDoesNotExist()
            compose.onNodeWithTag("normal-nav").assertExists()
            compose.runOnIdle{
                modal.value=false
                AstraExperienceStore.save(context,AstraExperienceStore.read(context).copy(reach=ExperienceReach.OFF))
            }
            compose.onNodeWithTag("astra-touch-reach-row").assertDoesNotExist()
        }finally{AstraExperienceStore.save(context,previous)}
    }
}
