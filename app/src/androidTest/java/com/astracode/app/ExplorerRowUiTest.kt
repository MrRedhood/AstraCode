package com.astracode.app

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.astracode.ui.models.AtelierFileItem
import com.astracode.ui.screens.AtelierFileRow
import com.astracode.ui.screens.Branch
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ExplorerRowUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun deepNarrowRowAtLargeTextKeepsNameAndIndependentActions(){
        val path="a/b/c/d/e/f/source"
        val item=AtelierFileItem(path,"source","Folder",true,0,"fixture")
        var open by mutableStateOf(false)
        var selecting by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var toggles=0
        var entered=""
        var inspected=""
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    BoxWithConstraints(Modifier.width(240.dp)){
                        AtelierFileRow(item,Branch(item,6,open),availableWidth=maxWidth,
                            tree=!selecting,enter={entered=path},selected=selected,
                            selectionMode=selecting,onClick={open=!open;toggles++},
                            onToggleSelection={selected=it},onInspect={inspected=path},
                            onLongPress={},revealed=true,favorite=true,
                            gitBadge=ExplorerGitBadge(setOf(ExplorerGitMark.WORKING),descendants=7))
                    }
                }
            }
        }
        val row=compose.onNodeWithTag("entry-source").assertIsDisplayed()
        assertEquals("Collapsed · Revealed path",row.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        val name=compose.onNodeWithTag("entry-name-"+path,useUnmergedTree=true).assertIsDisplayed().assertTextEquals("source")
        val nameBounds=name.getUnclippedBoundsInRoot()
        assertTrue("Deep file tree leaves a readable filename column",nameBounds.right-nameBounds.left>=100.dp)
        val layout=mutableListOf<TextLayoutResult>()
        name.performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(layout)}
        assertFalse("Short folder name should not be clipped at large font size",layout.single().hasVisualOverflow)
        compose.onNodeWithTag("explorer-favorite-"+path,useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithTag("explorer-git-badge-"+path,useUnmergedTree=true).assertIsDisplayed()
        val enter=compose.onNodeWithTag("workspace-enter-"+path).assertIsDisplayed()
        val inspect=compose.onNodeWithTag("workspace-inspect-"+path).assertIsDisplayed()
        for(action in listOf(enter,inspect)){
            val bounds=action.getUnclippedBoundsInRoot()
            assertTrue(bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
            assertTrue("Action is on its own line below the name",bounds.top>=nameBounds.bottom)
        }
        compose.onNodeWithContentDescription("Enter source").assertIsDisplayed()
        compose.onNodeWithContentDescription("Inspect source").assertIsDisplayed()
        enter.performClick()
        inspect.performClick()
        compose.runOnIdle{assertEquals(path,entered);assertEquals(path,inspected);assertEquals(0,toggles)}
        row.performClick()
        assertEquals("Expanded · Revealed path",row.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.runOnIdle{assertEquals(1,toggles);selecting=true}
        compose.onNodeWithTag("entry-source",useUnmergedTree=true).assertIsNotSelected()
        compose.onNodeWithTag("workspace-select-source").performClick()
        compose.onNodeWithTag("entry-source",useUnmergedTree=true).assertIsSelected()
        compose.onNodeWithTag("workspace-enter-"+path).assertDoesNotExist()
    }
}
