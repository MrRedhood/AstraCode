package com.astracode.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.ui.components.AstraCodeBottomNav
import com.astracode.app.ui.drawer.AstraEditorDrawer
import com.astracode.app.ui.drawer.DrawerUiState
import com.astracode.ui.components.Screen
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CompactNavigationUiTest {
    // CI disables Android window animation; explicitly control Compose's
    // duration scale so the geometry test measures actual in-app motion.
    @get:Rule val compose=createComposeRule(effectContext=object:MotionDurationScale{
        override val scaleFactor:Float get()=1f
    })

    @Test fun largeTextOnNarrowPhoneKeepsLabelsAndTouchTargets(){
        val opened=mutableListOf<Destination>()
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    Box(Modifier.width(288.dp)){
                        AstraCodeBottomNav(Screen.Editor,{opened+=it},Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val tabs=listOf("editor" to "Home","chat" to "Chat","terminal" to "Terminal",
            "files" to "Files","build" to "Build")
        for((tag,label) in tabs){
            val tab=compose.onNodeWithTag("bottom-nav-"+tag).assertIsDisplayed()
            val bounds=tab.getUnclippedBoundsInRoot()
            assertTrue("$tag must remain at least 48dp wide",bounds.right-bounds.left>=48.dp)
            assertTrue("$tag must remain at least 48dp tall",bounds.bottom-bounds.top>=48.dp)
            val result=mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label,useUnmergedTree=true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult){get->
                    assertTrue(get(result))
                }
            assertEquals("One actual label layout for $label",1,result.size)
            assertFalse("$label must not clip horizontally or vertically",result.single().hasVisualOverflow)
        }
        compose.onNodeWithTag("bottom-nav-terminal").performClick()
        compose.runOnIdle{assertEquals(listOf(Destination.TERMINAL),opened)}
    }

    @Test fun menuKeepsPreferencesVisibleWhileEveryRouteRemainsReachableAtLargeText(){
        val opened=mutableListOf<Destination>()
        var managed=0
        var commands=0
        var closed=0
        var shown by mutableStateOf(true)
        var targetPixels=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    val actualDensity=LocalDensity.current
                    SideEffect{targetPixels=with(actualDensity){48.dp.roundToPx()}}
                    if(shown)MainMenu("Local profile","A long project workspace title",Screen.Files,{opened+=it},
                        manage={managed++},tools={commands++},close={closed++;shown=false})
                }
            }
        }
        val menu=compose.onNodeWithTag("menu-panel").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(targetPixels>0)
        val settings=compose.onNodeWithTag("menu-Settings").assertIsDisplayed().assertHasClickAction()
        val help=compose.onNodeWithTag("menu-Help & Docs").assertIsDisplayed().assertHasClickAction()
        val settingsBounds=settings.fetchSemanticsNode().boundsInRoot
        val helpBounds=help.fetchSemanticsNode().boundsInRoot
        assertTrue(settingsBounds.bottom<=helpBounds.top)
        for(bounds in listOf(settingsBounds,helpBounds)){
            assertTrue("48dp footer target: expected ${targetPixels}px, got ${bounds.width} x ${bounds.height}",
                bounds.width>=targetPixels&&bounds.height>=targetPixels)
            assertTrue(bounds.left>=menu.left&&bounds.right<=menu.right)
        }
        val destinations=listOf(
            "Home" to Destination.HOME,
            "Chat" to Destination.CHAT,
            "Browser" to Destination.BROWSER,
            "Files" to Destination.PROJECTS,
            "Build & Run" to Destination.BUILD,
            "Terminal" to Destination.TERMINAL,
            "Source control" to Destination.GIT
        )
        for((title,route) in destinations){
            val item=compose.onNodeWithTag("menu-"+title).performScrollTo().assertIsDisplayed().assertHasClickAction()
            val bounds=item.fetchSemanticsNode().boundsInRoot
            assertTrue("48dp menu action: $title, expected ${targetPixels}px, got ${bounds.width} x ${bounds.height}",
                bounds.width>=targetPixels&&bounds.height>=targetPixels)
            assertTrue("Menu label stays within its panel: "+title,bounds.left>=menu.left&&bounds.right<=menu.right)
            if(route==Destination.PROJECTS)item.assertIsSelected() else item.assertIsNotSelected()
            item.performTouchInput{click(center)}
        }
        compose.onNodeWithTag("menu-Workspaces").performScrollTo().assertIsDisplayed().performTouchInput{click(center)}
        compose.onNodeWithTag("menu-developer-tools").performScrollTo().assertIsDisplayed().performTouchInput{click(center)}
        // Scrolling to the deepest project commands does not hide the
        // common preferences or move the footer touch targets.
        settings.assertIsDisplayed()
        help.assertIsDisplayed()
        assertEquals(settingsBounds,settings.fetchSemanticsNode().boundsInRoot)
        assertEquals(helpBounds,help.fetchSemanticsNode().boundsInRoot)
        settings.performTouchInput{click(center)}
        help.performTouchInput{click(center)}
        compose.runOnIdle{
            assertEquals(destinations.map{it.second}+listOf(Destination.SETTINGS,Destination.GUIDE),opened)
            assertEquals(1,managed)
            assertEquals(1,commands)
        }
        compose.onNodeWithTag("menu-scrim").assertIsDisplayed().performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(1,closed);shown=true}
        compose.onNodeWithTag("menu-close").assertIsDisplayed().performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(2,closed);shown=true}
        compose.onNodeWithTag("menu-close").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000){compose.onAllNodesWithTag("editor-hamburger-drawer").fetchSemanticsNodes().isEmpty()}
        compose.runOnIdle{assertEquals(3,closed)}
    }

    @Test fun bothHamburgerDrawersSlideLeftAndDispatchCloseOnlyAfterExit(){
        var shown by mutableStateOf(true)
        var editorDrawer by mutableStateOf(false)
        var closed=0
        compose.mainClock.autoAdvance=false
        try{
            compose.setContent {
                AstraCodeTheme{
                    CompositionLocalProvider(LocalAstraMotionAllowed provides true){
                        if(shown){
                            val close={closed++;shown=false}
                            if(editorDrawer)AstraEditorDrawer(DrawerUiState.Empty,{},close)
                            else MainMenu("Local profile","Fixture",Screen.Files,{}, {}, {},close)
                        }
                    }
                }
            }
            fun verifyPanel(panelTag:String,closeTag:String,scrimTag:String,expectedClosed:Int){
                // Check actual translated panel bounds, not a fake progress tag.
                compose.mainClock.advanceTimeBy(96)
                val panel=compose.onNodeWithTag(panelTag)
                val entry=panel.getUnclippedBoundsInRoot()
                assertTrue("Opening panel must extend left of the viewport: $entry",entry.left<0.dp&&entry.right>0.dp)
                compose.mainClock.advanceTimeBy(320)
                val open=panel.assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("Fully open is flush with the physical left edge: $open",kotlin.math.abs(open.left.value)<1f)
                assertTrue("Panel must not change width during motion",kotlin.math.abs((open.right-open.left).value-(entry.right-entry.left).value)<1f)
                val close=if(closeTag.isEmpty())compose.onNodeWithContentDescription("Close drawer")
                    else compose.onNodeWithTag(closeTag)
                close.assertIsDisplayed().performTouchInput{click(center)}
                compose.mainClock.advanceTimeBy(80)
                val leaving=panel.getUnclippedBoundsInRoot()
                assertTrue("Closing travels back toward left at unchanged width: $leaving",leaving.left<open.left&&leaving.right>0.dp)
                compose.runOnIdle{assertEquals(expectedClosed-1,closed)}
                compose.onNodeWithTag(scrimTag).assertIsNotEnabled()
                // A real second Back during the exit must not call close again.
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                compose.mainClock.advanceTimeBy(320)
                compose.onNodeWithTag("editor-hamburger-drawer").assertDoesNotExist()
                compose.runOnIdle{assertEquals(expectedClosed,closed)}
            }
            verifyPanel("menu-panel","menu-close","menu-scrim",1)
            compose.runOnIdle{editorDrawer=true;shown=true}
            verifyPanel("editor-drawer-panel","","editor-drawer-outside-dismiss",2)
        }finally{compose.mainClock.autoAdvance=true}
    }

    @Test fun reducedMotionDrawerStartsAtLeftAndClosesWithoutSlideDelay(){
        var shown by mutableStateOf(true)
        var closed=0
        compose.mainClock.autoAdvance=false
        try{
            compose.setContent{AstraCodeTheme{
                CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                    if(shown)MainMenu("Local","Fixture",Screen.Editor,{}, {}, {},{closed++;shown=false})
                }
            }}
            compose.mainClock.advanceTimeBy(32)
            val open=compose.onNodeWithTag("menu-panel").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(kotlin.math.abs(open.left.value)<1f)
            compose.onNodeWithTag("menu-close").assertIsDisplayed().performTouchInput{click(center)}
            // Much shorter than the normal 180ms animation.
            compose.mainClock.advanceTimeBy(64)
            compose.onNodeWithTag("editor-hamburger-drawer").assertDoesNotExist()
            compose.runOnIdle{assertEquals(1,closed)}
        }finally{compose.mainClock.autoAdvance=true}
    }

    @Test fun historyControlsKeepBothActionsReachableOnNarrowLargeText(){
        var action:Boolean?=null
        var undo by mutableStateOf(true)
        var redo by mutableStateOf(false)
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    Box(Modifier.width(240.dp)){
                        EditorHistoryControls(undo,redo,true,{action=it;undo=it;redo=!it},manageTabs={})
                    }
                }
            }
        }
        val row=compose.onNodeWithTag("editor-history-row").assertIsDisplayed().getUnclippedBoundsInRoot()
        val u=compose.onNodeWithTag("editor-undo").assertIsDisplayed().assertIsEnabled()
        val r=compose.onNodeWithTag("editor-redo").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("editor-manage-tabs").assertIsDisplayed()
        for(button in listOf(u,r)){
            val bounds=button.getUnclippedBoundsInRoot()
            assertTrue(bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
            assertTrue(bounds.left>=row.left&&bounds.right<=row.right)
        }
        u.performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(false,action)}
        u.assertIsNotEnabled();r.assertIsEnabled().performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(true,action)}
    }
}
