package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AstraExperienceSettingsUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun searchNavigatesActualSettingsCategoryAndPortableOptionsKeepPrivacy(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("experience-search-fixture",Context.MODE_PRIVATE)
        val appearance=context.getSharedPreferences("experience-appearance-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().commit();appearance.edit().clear().commit()
        val workspace=AstraWorkspaceSettings(prefs,"fixture")
        workspace.save(workspace.options.copy(shareArchitectureMemory=true))
        val designs=AstraDesignStore(prefs,"fixture")
        val prior=AstraExperienceStore.read(context)
        val previousBackup=AstraExperienceStore.prefs(context).getString("previous-portable",null)
        try{
            compose.setContent{
                AstraCodeTheme{
                    CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                        StudioSettings("Fixture",{},false,{},ChatRoute.read(prefs),"Fixture",{}, {}, {}, {},
                            workspaceSettings=workspace,openDesigner={},designStore=designs,initialCategory="Experience")
                    }
                }
            }
            compose.onNodeWithTag("settings-section-9").assertIsDisplayed()
            compose.onNodeWithTag("settings-category-9").assertIsSelected().assertIsDisplayed()
            compose.onNodeWithTag("experience-settings-search").performTextInput("terminal scrollback")
            compose.onNodeWithText("Terminal scrollback · Workspace controls").performClick()
            compose.waitUntil(10000){compose.onAllNodesWithText("Scrollback for new sessions").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("settings-section-8").assertIsDisplayed()
            val workspaceChip=compose.onNodeWithTag("settings-category-8").assertIsSelected().assertIsDisplayed()
            val bounds=workspaceChip.getUnclippedBoundsInRoot()
            assertTrue("Category remains an accessible touch target",bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=48.dp)

            // Move the actual vertical list, without selecting a category chip.
            // The highlight and horizontal rail must follow the displayed page.
            compose.onNodeWithTag("settings-content-list").performScrollToIndex(0)
            compose.onNodeWithTag("settings-section-0").assertIsDisplayed()
            compose.onNodeWithTag("settings-category-0").assertIsSelected().assertIsDisplayed()
            compose.onAllNodes(hasTestTag("settings-category-8") and isSelected()).assertCountEquals(0)
            compose.runOnIdle{
                val portable=captureAstraPortableExperience(context,appearance,workspace,designs)
                val imported=portable.copy(workspace=portable.workspace.copy(terminalFont=20),
                    designs=portable.designs.map{if(it.screen==DesignScreen.Editor)it.copy(zoom=110) else it})
                applyAstraPortableExperience(AstraPortableExperience.decode(imported.encode()),context,appearance,workspace,designs)
                assertEquals(20,workspace.options.terminalFont)
                assertTrue("Receiving workspace's privacy remains local",workspace.options.shareArchitectureMemory)
                assertEquals(110,designs[DesignScreen.Editor].zoom)
                assertNotNull(AstraExperienceStore.prefs(context).getString("previous-portable",null))
            }
        }finally{
            AstraExperienceStore.save(context,prior)
            AstraExperienceStore.prefs(context).edit().putString("previous-portable",previousBackup).apply()
        }
    }
    @Test fun savedProfileAndActualMaterialThemeUpdate(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val previous=AstraExperienceStore.read(context)
        var color:Color?=null
        var motion=true
        try{
            AstraExperienceStore.save(context,AstraExperiencePrefs())
            compose.setContent{
                AstraCodeTheme{
                    val actual=MaterialTheme.colorScheme.primary
                    val allowed=LocalAstraMotionAllowed.current
                    SideEffect{color=actual;motion=allowed}
                    Column(Modifier.verticalScroll(rememberScrollState())){AstraExperienceSettingsPanel(null,null)}
                }
            }
            compose.onNodeWithText("Battery saving").performScrollTo().performClick()
            compose.runOnIdle{
                assertEquals(ExperienceProfile.BATTERY,AstraExperienceStore.read(context).profile)
                assertFalse(motion)
                AstraExperienceStore.save(context,AstraExperienceStore.read(context).copy(customColors=true,accent="#A0EED2"))
            }
            compose.waitUntil(7000){color==Color(0xFFA0EED2)}
        }finally{AstraExperienceStore.save(context,previous)}
    }
}
