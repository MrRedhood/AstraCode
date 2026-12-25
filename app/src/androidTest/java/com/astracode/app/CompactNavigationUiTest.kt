package com.astracode.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
}
