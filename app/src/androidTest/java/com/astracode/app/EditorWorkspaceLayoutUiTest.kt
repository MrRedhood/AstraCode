package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import com.astracode.ui.screens.Destination
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EditorWorkspaceLayoutUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun realWideFramePersistsLayoutAndMovesExplorer(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="layout-test-fixture"
        EditorWorkspaceLayouts.save(context,workspace,EditorWorkspaceLayout())
        try{
            compose.setContent{
                AstraCodeTheme{
                    CompositionLocalProvider(LocalDensity provides Density(.4f,1f)){
                        EditorFrame("Main.kt","val x=1",0,false,"","",emptyList(),
                            openIssue={},go={},jump={},sourceTools={},comparisonWorkspace=workspace,
                            explorer={Box(Modifier.fillMaxSize().testTag("fixture-tree"))}){
                            Box(Modifier.fillMaxSize().testTag("fixture-editor"))
                        }
                    }
                }
            }
            compose.onNodeWithTag("editor-layout-button").performClick()
            compose.onNodeWithTag("layout-tree-right").performClick()
            compose.onNodeWithTag("layout-save").performClick()
            compose.runOnIdle{assertTrue(EditorWorkspaceLayouts.load(context,workspace).treeRight)}
            val tree=compose.onNodeWithTag("fixture-tree").fetchSemanticsNode().boundsInRoot
            val editor=compose.onNodeWithTag("fixture-editor").fetchSemanticsNode().boundsInRoot
            assertTrue(tree.left>=editor.right-2f)
        }finally{EditorWorkspaceLayouts.save(context,workspace,EditorWorkspaceLayout())}
    }

    @Test fun wideEditorUsesSingleRailWithActualExplorerStateAndIndependentRoutes(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="layout-single-rail-fixture"
        val opened=mutableListOf<Destination>()
        EditorWorkspaceLayouts.save(context,workspace,EditorWorkspaceLayout())
        try{
            compose.setContent{
                AstraCodeTheme{
                    CompositionLocalProvider(LocalDensity provides Density(.4f,1f)){
                        EditorFrame("Main.kt","val x=1",0,false,"","",emptyList(),
                            openIssue={},go={opened+=it},jump={},sourceTools={},comparisonWorkspace=workspace,
                            explorer={Box(Modifier.fillMaxSize().testTag("fixture-tree"))}){
                            Box(Modifier.fillMaxSize().testTag("fixture-editor"))
                        }
                    }
                }
            }
            val tree=compose.onNodeWithTag("workspace-rail-tree").assertIsDisplayed().assertIsSelected()
            val search=compose.onNodeWithTag("workspace-rail-search").assertIsDisplayed().assertIsNotSelected()
            val withTree=compose.onNodeWithTag("fixture-editor").getUnclippedBoundsInRoot()
            tree.performTouchInput{click(center)}
            tree.assertIsNotSelected()
            compose.onAllNodesWithTag("fixture-tree").assertCountEquals(0)
            val withoutTree=compose.onNodeWithTag("fixture-editor").getUnclippedBoundsInRoot()
            assertTrue(withoutTree.right-withoutTree.left>withTree.right-withTree.left)
            tree.performTouchInput{click(center)}
            tree.assertIsSelected()
            compose.onNodeWithTag("fixture-tree").assertIsDisplayed()
            compose.runOnIdle{
                assertTrue(opened.isEmpty())
                assertEquals(EditorWorkspaceLayout(),EditorWorkspaceLayouts.load(context,workspace))
            }
            val routes=listOf(Destination.SEARCH,Destination.GIT,Destination.BUILD,Destination.TERMINAL,
                Destination.CHAT,Destination.AGENTS,Destination.SKILLS,Destination.PREVIEW)
            for(route in routes){
                val tag="workspace-rail-"+route.name.lowercase()
                compose.onAllNodesWithTag(tag).assertCountEquals(1)
                val action=compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                // The widened fixture density is 0.4px/dp, so a 48dp
                // target occupies 19.2px rounded to at least 19px.
                val bounds=action.fetchSemanticsNode().boundsInRoot
                assertTrue("48dp rail target: "+route,bounds.bottom-bounds.top>=19f&&bounds.right-bounds.left>=19f)
                action.performTouchInput{click(center)}
            }
            compose.onAllNodesWithContentDescription("AI Chat").assertCountEquals(1)
            search.assertIsNotSelected()
            compose.onNodeWithTag("workspace-rail-settings").assertIsDisplayed().performTouchInput{click(center)}
            compose.runOnIdle{assertEquals(routes+Destination.SETTINGS,opened)}
        }finally{EditorWorkspaceLayouts.save(context,workspace,EditorWorkspaceLayout())}
    }
}
