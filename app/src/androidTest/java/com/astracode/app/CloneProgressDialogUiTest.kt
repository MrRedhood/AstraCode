package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.connectors.ProjectClonePhase
import com.astracode.connectors.ProjectCloneProgress
import com.astracode.ui.theme.AstraCodeTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CloneProgressDialogUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun actualProgressDialogShowsRecentCountsAndSafeSingleCancel() {
        val control=CloneRunControl()
        val count=AtomicInteger()
        control.report(ProjectCloneProgress(ProjectClonePhase.FETCHING,3,10))
        compose.setContent { AstraCodeTheme { CloneProgressDialog(control){count.incrementAndGet()} } }
        compose.onNodeWithTag("clone-phase").assertTextContains("Fetching Git objects",substring=true).assertIsDisplayed()
        compose.onNodeWithTag("clone-count").assertTextContains("3 / 10 reported items",substring=true).assertIsDisplayed()
        control.report(ProjectCloneProgress(ProjectClonePhase.FETCHING,4,null))
        compose.waitUntil(5_000){compose.onAllNodesWithTag("clone-count").fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithTag("clone-cancel").assertIsEnabled().performClick()
        compose.waitUntil(5_000){
            runCatching{compose.onNodeWithTag("clone-phase").assertTextContains("Stopping clone",substring=true)}.isSuccess
        }
        compose.onNodeWithTag("clone-cancel").assertIsNotEnabled()
        assertEquals(1,count.get())
        assertTrue(control.isCancelled())
        assertFalse(control.requestCancel())
    }
}
