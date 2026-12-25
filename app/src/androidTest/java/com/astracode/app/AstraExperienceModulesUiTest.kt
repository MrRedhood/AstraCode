package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.components.AstraCodeBottomNav
import com.astracode.ui.components.Screen
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AstraExperienceModulesUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualSettingsChangesBottomNavGlyphAndKeepsNavigationAction(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val previous=AstraExperienceStore.read(context)
        val actions=mutableListOf<Destination>()
        try{
            AstraExperienceStore.save(context,AstraExperiencePrefs())
            compose.setContent {
                AstraCodeTheme{
                    Column(Modifier.fillMaxWidth()){
                        AstraCodeBottomNav(Screen.Editor,{actions+=it},Modifier.fillMaxWidth())
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){
                            AstraExperienceSettingsPanel(null,null)
                        }
                    }
                }
            }
            compose.onNodeWithTag("bottom-nav-icon-OUTLINED-editor",useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("experience-nav-icon-FILLED").performScrollTo().assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(10000){AstraExperienceStore.read(context).navigationIcons==ExperienceNavigationIcons.FILLED}
            compose.onNodeWithTag("experience-nav-icon-FILLED").assertIsSelected()
            compose.onNodeWithTag("bottom-nav-icon-FILLED-editor",useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("bottom-nav-icon-OUTLINED-editor",useUnmergedTree=true).assertDoesNotExist()
            compose.onNodeWithTag("bottom-nav-agents").assertDoesNotExist()
            compose.onNodeWithTag("bottom-nav-terminal").performClick()
            compose.onNodeWithTag("bottom-nav-files").performClick()
            compose.runOnIdle{assertEquals(listOf(Destination.TERMINAL,Destination.PROJECTS),actions)}
        }finally{AstraExperienceStore.save(context,previous)}
    }
}
