package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import com.astracode.ui.theme.Palette
import com.astracode.ui.theme.WorkspaceAppearance
import com.astracode.app.ui.drawer.AppearanceSettings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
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
            val selector=compose.onNodeWithTag("settings-category-selector").assertTextContains("Experience").assertIsDisplayed()
            selector.performTouchInput{click(center)}
            compose.onNodeWithTag("settings-category-9").assertIsSelected().assertIsDisplayed()
            compose.onNodeWithTag("settings-category-close").performTouchInput{click(center)}
            compose.onNodeWithTag("experience-settings-search").performTextInput("terminal scrollback")
            compose.onNodeWithText("Terminal scrollback · Workspace controls").performClick()
            compose.waitUntil(10000){compose.onAllNodesWithText("Scrollback for new sessions").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("settings-section-8").assertIsDisplayed()
            selector.assertTextContains("Workspace controls").assertIsDisplayed()
            val bounds=selector.getUnclippedBoundsInRoot()
            assertTrue("Category remains an accessible touch target",bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=48.dp)

            // Move the actual vertical list without selecting a category.
            // The stationary selector and chooser must follow the displayed page.
            compose.onNodeWithTag("settings-content-list").performScrollToIndex(0)
            compose.onNodeWithTag("settings-section-0").assertIsDisplayed()
            selector.assertTextContains("General").assertIsDisplayed().performTouchInput{click(center)}
            compose.onNodeWithTag("settings-category-0").assertIsSelected().assertIsDisplayed()
            val choices=compose.onNodeWithTag("settings-category-list")
            choices.performScrollToIndex(8)
            compose.onNodeWithTag("settings-category-8").assertIsNotSelected().assertIsDisplayed()
            choices.performScrollToIndex(9)
            compose.onNodeWithTag("settings-category-9").assertIsNotSelected().assertIsDisplayed().performTouchInput{click(center)}
            compose.onNodeWithTag("settings-section-9").assertIsDisplayed()
            selector.assertTextContains("Experience").assertIsDisplayed()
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
    @Test fun categoryChooserUsesOneReachableSelectorAndVerticalTargetsAtLargeText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("experience-category-large-fixture",Context.MODE_PRIVATE)
        val workspace=AstraWorkspaceSettings(prefs,"fixture")
        try{
            compose.setContent{
                AstraCodeTheme{
                    val density=LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density,2f),LocalAstraMotionAllowed provides false){
                        StudioSettings("Fixture",{},false,{},ChatRoute.read(prefs),"Fixture",{}, {}, {}, {},
                            workspaceSettings=workspace,initialCategory="General")
                    }
                }
            }
            val selector=compose.onNodeWithTag("settings-category-selector").assertTextContains("General").assertIsDisplayed()
            selector.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Button)).assert(hasClickAction())
            val b=selector.getUnclippedBoundsInRoot()
            assertTrue(b.bottom-b.top>=48.dp&&b.right-b.left>=160.dp)
            compose.onAllNodesWithTag("settings-category-rail").assertCountEquals(0)
            selector.performTouchInput{click(center)}
            val list=compose.onNodeWithTag("settings-category-list").assertIsDisplayed()
            val pane=list.getUnclippedBoundsInRoot()
            for(index in 0..9){
                list.performScrollToIndex(index)
                val choice=compose.onNodeWithTag("settings-category-"+index).assertIsDisplayed().assert(hasClickAction())
                val bounds=choice.getUnclippedBoundsInRoot()
                assertTrue("Large text category remains a full-size target: "+index,
                    bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=160.dp)
                assertTrue("Category row does not overflow the native list",bounds.left>=pane.left&&bounds.right<=pane.right)
                choice.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.RadioButton))
                if(index==0)choice.assertIsSelected() else choice.assertIsNotSelected()
            }
            compose.onNodeWithTag("settings-category-9").performTouchInput{click(center)}
            compose.onNodeWithTag("settings-section-9").assertIsDisplayed()
            selector.assertTextContains("Experience").assertIsDisplayed()
            selector.performTouchInput{click(center)}
            compose.onNodeWithTag("settings-category-9").assertIsSelected().assertIsDisplayed()
            compose.onNodeWithTag("settings-category-close").assertIsDisplayed().performTouchInput{click(center)}
            selector.assertTextContains("Experience").assertIsDisplayed()
            compose.onAllNodesWithTag("settings-category-list").assertCountEquals(0)
        }finally{prefs.edit().clear().commit()}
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
    @Test fun labeledExperienceSwitchRowsExposeOneActionAndPersistFromLabelTap(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val previous=AstraExperienceStore.read(context)
        try{
            AstraExperienceStore.save(context,AstraExperiencePrefs())
            compose.setContent{
                AstraCodeTheme{
                    Column(Modifier.verticalScroll(rememberScrollState())){AstraExperienceSettingsPanel(null,null)}
                }
            }
            val focus=compose.onNodeWithText("Distraction-free focus").performScrollTo()
            focus.assert(hasClickAction()).assertIsOff()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Switch))
            val bounds=focus.getUnclippedBoundsInRoot()
            assertTrue("Label shares the accessible full-row switch target",bounds.bottom-bounds.top>=48.dp)
            focus.performTouchInput{click(centerLeft + androidx.compose.ui.geometry.Offset(12f,0f))}
            focus.assertIsOn()
            compose.runOnIdle{assertTrue(AstraExperienceStore.read(context).focus)}
            val haptics=compose.onNodeWithText("Reach control haptics").performScrollTo()
            haptics.assert(hasClickAction()).assertIsOff().performClick().assertIsOn()
            compose.runOnIdle{
                val stored=AstraExperienceStore.read(context)
                assertTrue(stored.focus)
                assertTrue(stored.touchHaptic)
            }
            val pointer=compose.onNodeWithText("Mouse and stylus minimap preview").performScrollTo()
            pointer.assert(hasClickAction()).assertIsOn().performClick().assertIsOff()
            val preview=compose.onNodeWithText("Preview studio").performScrollTo()
            preview.assert(hasClickAction()).assertIsOn().performClick().assertIsOff()
            compose.runOnIdle{
                val stored=AstraExperienceStore.read(context)
                assertTrue(stored.focus)
                assertTrue(stored.touchHaptic)
                assertFalse(stored.nativePointer)
                assertTrue(ExperienceModule.PREVIEW in stored.disabled)
            }
        }finally{AstraExperienceStore.save(context,previous)}
    }
    @Test fun experienceChoicesStayReachableAndSelectedOnNarrowLargeText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val previous=AstraExperienceStore.read(context)
        val prefs=context.getSharedPreferences("experience-narrow-fixture",Context.MODE_PRIVATE)
        val workspace=AstraWorkspaceSettings(prefs,"fixture")
        val designs=AstraDesignStore(prefs,"fixture")
        try{
            AstraExperienceStore.save(context,AstraExperiencePrefs())
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                    AstraCodeTheme{
                        Box(Modifier.width(240.dp).testTag("experience-narrow-fixture")){
                            Column(Modifier.verticalScroll(rememberScrollState())){AstraExperienceSettingsPanel(workspace,designs)}
                        }
                    }
                }
            }
            val coding=compose.onNodeWithTag("experience-profile-CODING").performScrollTo().assertIsDisplayed().assertIsSelected()
            val battery=compose.onNodeWithTag("experience-profile-BATTERY").performScrollTo().assertIsDisplayed().assertIsNotSelected()
            battery.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.RadioButton)).assert(hasClickAction())
            val bounds=battery.getUnclippedBoundsInRoot()
            val viewport=compose.onNodeWithTag("experience-narrow-fixture").getUnclippedBoundsInRoot()
            assertTrue("Profile uses the entire narrow row",bounds.right-bounds.left>=200.dp)
            assertTrue("Profile remains a large target",bounds.bottom-bounds.top>=48.dp)
            assertTrue("Profile does not extend outside the settings pane",bounds.left>=viewport.left&&bounds.right<=viewport.right)
            battery.performTouchInput{click(centerLeft+androidx.compose.ui.geometry.Offset(16f,0f))}
            battery.assertIsSelected()
            coding.assertIsNotSelected()
            compose.runOnIdle{assertEquals(ExperienceProfile.BATTERY,AstraExperienceStore.read(context).profile)}

            // Every choice can be reached by vertical scrolling alone. Long
            // labels wrap into another row instead of disappearing into a
            // horizontal strip. Tap the actual end choices and verify storage.
            val groups=listOf(
                Triple("experience-motion-",ExperienceMotion.entries.map{it.name},ExperienceMotion.NONE.name),
                Triple("experience-reach-",ExperienceReach.entries.map{it.name},ExperienceReach.RIGHT.name),
                Triple("experience-font-",ExperienceFont.entries.map{it.name},ExperienceFont.MONOSPACE.name),
                Triple("experience-shape-",ExperienceShape.entries.map{it.name},ExperienceShape.ROUND.name),
                Triple("experience-nav-icon-",ExperienceNavigationIcons.entries.map{it.name},ExperienceNavigationIcons.FILLED.name)
            )
            for((prefix,values,last) in groups){
                for(value in values){
                    val option=compose.onNodeWithTag(prefix+value).performScrollTo().assertIsDisplayed()
                    val b=option.getUnclippedBoundsInRoot()
                    assertTrue("Choice is a 48dp target: "+prefix+value,b.bottom-b.top>=48.dp&&b.right-b.left>=48.dp)
                    assertTrue("Choice stays within the settings pane: "+prefix+value,b.left>=viewport.left&&b.right<=viewport.right)
                }
                val option=compose.onNodeWithTag(prefix+last).performScrollTo().assertIsDisplayed().assertIsNotSelected()
                option.performTouchInput{click(center)}
                option.assertIsSelected()
            }
            for(label in listOf("Export experience settings","Import experience settings")){
                val action=compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().assert(hasClickAction())
                val b=action.getUnclippedBoundsInRoot()
                assertTrue("Portable action is full-width and reachable",b.bottom-b.top>=48.dp&&b.right-b.left>=200.dp)
                assertTrue(b.left>=viewport.left&&b.right<=viewport.right)
            }
            compose.runOnIdle{
                val saved=AstraExperienceStore.read(context)
                assertEquals(ExperienceMotion.NONE,saved.motion)
                assertEquals(ExperienceReach.RIGHT,saved.reach)
                assertEquals(ExperienceFont.MONOSPACE,saved.font)
                assertEquals(ExperienceShape.ROUND,saved.shape)
                assertEquals(ExperienceNavigationIcons.FILLED,saved.navigationIcons)
                assertFalse(saved.focus)
                assertFalse(saved.customColors)
                assertTrue(saved.disabled.isEmpty())
            }
        }finally{
            AstraExperienceStore.save(context,previous)
            prefs.edit().clear().commit()
        }
    }
    @Test fun premiumPaletteCardsKeepSelectionAndDurableIdsOnNarrowLargeText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("astracode_editor_preferences",Context.MODE_PRIVATE)
        val previous=WorkspaceAppearance.read(prefs)
        try{
            previous.copy(palette=Palette.HARBOR).write(prefs)
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                    AstraCodeTheme{
                        Box(Modifier.width(240.dp)){
                            Column(Modifier.verticalScroll(rememberScrollState())){AppearanceSettings()}
                        }
                    }
                }
            }
            val sapphire=compose.onNodeWithTag("appearance-palette-HARBOR").performScrollTo().assertIsDisplayed().assertIsSelected()
            sapphire.assertTextContains(Palette.HARBOR.label)
            val bounds=sapphire.getUnclippedBoundsInRoot()
            assertTrue("Theme cards offer full-width, reachable targets",bounds.right-bounds.left>=160.dp&&bounds.bottom-bounds.top>=48.dp)
            compose.onNodeWithTag("appearance-palette-PLUM").performScrollTo().assertIsDisplayed().assertIsNotSelected().performClick()
            compose.onNodeWithTag("appearance-palette-PLUM").assertIsSelected()
            compose.runOnIdle{
                assertEquals(Palette.PLUM,WorkspaceAppearance.read(prefs).palette)
                assertEquals("PLUM",prefs.getString("palette",null))
            }
            sapphire.performScrollTo().performClick().assertIsSelected()
            compose.runOnIdle{
                assertEquals("HARBOR",prefs.getString("palette",null))
                assertEquals(previous.fontSize,WorkspaceAppearance.read(prefs).fontSize)
                assertEquals(previous.wrap,WorkspaceAppearance.read(prefs).wrap)
            }
        }finally{previous.write(prefs)}
    }

}
