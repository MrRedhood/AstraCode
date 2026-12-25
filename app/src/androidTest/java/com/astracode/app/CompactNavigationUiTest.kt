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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.ui.components.AstraCodeBottomNav
import com.astracode.ui.components.Screen
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CompactNavigationUiTest {
    @get:Rule val compose=createComposeRule()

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
}
