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
}
