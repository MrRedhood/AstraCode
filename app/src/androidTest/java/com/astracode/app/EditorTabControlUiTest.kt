package com.astracode.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EditorTabControlUiTest{
    @get:Rule val compose=createComposeRule()

    @Test fun narrowLargeTextDirtyTabKeepsBoundedLabelAndAccessibleClose(){
        val path="src/VeryLongWorkspaceSourceFilenameWithManyCharacters.kt"
        val label="Feature group · "+path.substringAfterLast('/')
        val suffix=path.replace("/","__")
        var active by mutableStateOf(false)
        var selections=0
        var closeRequests=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    Box(Modifier.width(240.dp)){
                        EditorTabControl(path,label,active,dirty=true,
                            onSelect={active=true;selections++},
                            onClose={closeRequests++})
                    }
                }
            }
        }
        val tab=compose.onNodeWithTag("editor-tab-"+suffix).assertIsDisplayed().assertIsNotSelected()
        tab.assertTextContains(label)
        assertEquals("Unsaved changes",tab.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        val bounds=tab.getUnclippedBoundsInRoot()
        assertTrue("Long label is bounded on a narrow phone",bounds.right-bounds.left<=181.dp)
        assertTrue(bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
        val close=compose.onNodeWithTag("editor-tab-close-"+suffix).assertIsDisplayed()
        compose.onNodeWithContentDescription("Close "+path).assertIsDisplayed()
        val closeBounds=close.getUnclippedBoundsInRoot()
        assertTrue(closeBounds.right-closeBounds.left>=48.dp&&closeBounds.bottom-closeBounds.top>=48.dp)
        tab.performClick().assertIsSelected()
        close.performClick()
        // The visual control delegates the close request to the editor. It does
        // not silently remove a dirty tab or mutate the editor's buffer itself.
        tab.assertIsDisplayed().assertIsSelected()
        assertEquals("Unsaved changes",tab.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.runOnIdle{assertEquals(1,selections);assertEquals(1,closeRequests)}
    }
}
