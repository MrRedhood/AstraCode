package com.astracode.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class TerminalTaskDiscoveryUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun discoveryAndImportNeverLaunchAProjectScript(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"discover-task-ui").toFile()
        val terminal=EmbeddedTerminal(context,root)
        val store=TerminalRunStore(context,root)
        val manifest=File(root,"package.json")
        manifest.writeText("""{"scripts":{"verify":"touch marker"}}""")
        val begins=AtomicInteger(0)
        val visible=mutableStateOf(true)
        try{
            compose.setContent{
                AstraCodeTheme{
                    if(visible.value)TerminalProDialog(terminal,{visible.value=false},taskGate=TerminalProjectTaskGate(
                        tryBegin={begins.incrementAndGet();true},finish={}))
                }
            }
            try{
                compose.onNodeWithTag("terminal-pro-tab-runs").performScrollTo().performClick()
                compose.waitUntil(15_000){compose.onAllNodesWithText("Discover tasks").fetchSemanticsNodes().isNotEmpty()}
                compose.onAllNodesWithText("Discover tasks")[0].performScrollTo().performClick()
                compose.onNodeWithTag("terminal-discover-scan").performScrollTo().performClick()
                compose.waitUntil(15_000){compose.onAllNodesWithText("npm verify").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("terminal-discover-review-0").performScrollTo().performClick()
                assertEquals(0,begins.get());assertFalse(File(root,"marker").exists())
                compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("terminal-discover-import").assertIsEnabled()}.isSuccess}
                compose.onNodeWithTag("terminal-discover-import").performScrollTo().performClick()
                compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("terminal-run-save").assertIsEnabled()}.isSuccess}
                compose.onNodeWithTag("terminal-run-save").performScrollTo().performClick()
                compose.waitUntil(15_000){store.configs().size==1}
                val config=store.configs().single()
                assertEquals("package.json",config.origin?.path)
                assertEquals(listOf("--offline","run","verify"),config.steps.single().arguments)
                assertEquals(0,begins.get());assertFalse(File(root,"marker").exists())
                manifest.writeText("""{"scripts":{"verify":"touch changed"}}""")
                assertTrue(runCatching{verifyTerminalTaskOrigin(config,root)}.isFailure)
            }finally{compose.runOnIdle{visible.value=false};compose.waitForIdle()}
        }finally{
            runCatching{store.configs().forEach(store::remove);store.clearHistory()}
            terminal.closeWorkspace();root.deleteRecursively()
        }
    }
}
