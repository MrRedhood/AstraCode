package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class TerminalRunConfigUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun focusedRunLibraryReviewsExecutesAndPersistsAnActualLocalSequence(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"terminal-run-ui").toFile()
        val terminal=EmbeddedTerminal(context,root)
        val store=TerminalRunStore(context,root)
        val config=TerminalRunConfig(newTerminalRunId(),"Actual Android run",false,listOf(
            TerminalRunStep("Literal","printf",listOf("%s","hello; touch injected"),"",30),
            TerminalRunStep("Done","true",emptyList(),"",30)))
        val begins=AtomicInteger(0);val finishes=AtomicInteger(0)
        try{
            store.upsert(config,null)
            val visible=mutableStateOf(true)
            compose.setContent{
                AstraCodeTheme {
                    if(visible.value)TerminalProDialog(terminal,{visible.value=false},taskGate=TerminalProjectTaskGate(
                        tryBegin={begins.incrementAndGet();true},finish={finishes.incrementAndGet()}))
                }
            }
            try{
                compose.onNodeWithTag("terminal-pro-tab-runs").performScrollTo().performClick()
                val review="terminal-run-review-"+config.id
                compose.waitUntil(25_000){runCatching{compose.onNodeWithTag(review).assertIsEnabled()}.isSuccess}
                // The visible full-width button exposes the same real action to touch and accessibility.
                // Invoke its semantic click to avoid API26 nested scrolling touch-injection races.
                compose.onNodeWithTag(review).performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                // Reviewing or merely opening the workstation must not execute anything.
                compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("terminal-run-confirm").assertIsEnabled()}.isSuccess}
                assertEquals(0,begins.get())
                compose.onNodeWithTag("terminal-run-review-card").assertExists()
                assertTrue(compose.onAllNodesWithText(terminalRunCommand(config.steps.first())).fetchSemanticsNodes().isNotEmpty())
                compose.onNodeWithTag("terminal-run-confirm").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(25_000){finishes.get()==1}
                val receipt=TerminalRunStore(context,root).receipts().single()
                assertEquals(TerminalRunPhase.SUCCEEDED,receipt.phase)
                assertEquals(listOf(0,0),receipt.steps.map{it.exit})
                assertEquals(1,begins.get())
                assertFalse(File(root,"injected").exists())
                compose.waitUntil(10_000){
                    compose.onAllNodesWithText("All reviewed steps completed with exit 0.").fetchSemanticsNodes().isNotEmpty()
                }
            }finally{compose.runOnIdle{visible.value=false};compose.waitForIdle()}
        }finally{
            runCatching{store.clearHistory();store.remove(config)}
            terminal.closeWorkspace();root.deleteRecursively()
        }
    }
    @Test fun activeRunPreventsAnotherStoreFromChangingOrClearingReceiptRetention(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"terminal-run-retention").toFile()
        val terminal=EmbeddedTerminal(context,root)
        val config=TerminalRunConfig(newTerminalRunId(),"Retention fixture",false,listOf(
            TerminalRunStep("Observed","printf",listOf("%s","ok"),"",30)))
        val store=TerminalRunStore(context,root)
        val other=TerminalRunStore(context,root)
        var checked=false
        try{
            store.upsert(config,null)
            store.setHistoryEnabled(true)
            val runtime=TermuxShell.get(context)
            val engine=TerminalTaskRunner(root,{terminalToolAvailable(runtime,it)}){step,command,cwd,line->
                terminal.projectCommandRunner().execute(command,cwd,timeoutMillis=step.timeoutSeconds*1000L,onOutputLine=line)
            }
            val result=engine.run(config,record={receipt->
                store.record(receipt)
                if(receipt.phase==TerminalRunPhase.RUNNING){
                    val disable=runCatching{other.setHistoryEnabled(false)}
                    val clear=runCatching{other.clearHistory()}
                    assertTrue(disable.isFailure);assertTrue(clear.isFailure)
                    assertTrue(other.historyEnabled())
                    checked=true
                }
            })
            assertTrue(checked)
            assertEquals(TerminalRunPhase.SUCCEEDED,result.receipt.phase)
            assertEquals(TerminalRunPhase.SUCCEEDED,other.receipts().single().phase)
            other.setHistoryEnabled(false)
            assertFalse(other.historyEnabled())
            other.clearHistory()
            assertTrue(store.receipts().isEmpty())
        }finally{
            runCatching{store.clearHistory();store.remove(config)}
            terminal.closeWorkspace();root.deleteRecursively()
        }
    }
    @Test fun reviewedTraceAcquiresGateOnlyAtExecutionAndRefreshesAfterActualExit(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"terminal-trace-ui").toFile()
        val terminal=EmbeddedTerminal(context,root)
        File(root,"fixture.sh").writeText("printf 'observed' > trace-marker.txt\n")
        val begins=AtomicInteger(0);val finishes=AtomicInteger(0);val sawOutput=AtomicInteger(0)
        val visible=mutableStateOf(true)
        try{
            compose.setContent{
                AstraCodeTheme{
                    if(visible.value)TerminalProDialog(terminal,{visible.value=false},taskGate=TerminalProjectTaskGate(
                        tryBegin={begins.incrementAndGet();true},finish={
                            if(File(root,"trace-marker.txt").takeIf{it.isFile}?.readText()=="observed")sawOutput.incrementAndGet()
                            finishes.incrementAndGet()
                        }))
                }
            }
            try{
                compose.onNodeWithTag("terminal-pro-tab-debugger").performScrollTo().performClick()
                compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("terminal-pro-script-path").assertIsEnabled()}.isSuccess}
                compose.onNodeWithTag("terminal-pro-script-path").performScrollTo().performTextInput("fixture.sh")
                compose.onNodeWithTag("terminal-pro-script-review").performScrollTo().performClick()
                compose.waitUntil(20_000){runCatching{compose.onNodeWithTag("terminal-pro-script-trace").assertIsEnabled()}.isSuccess}
                assertEquals(0,begins.get());assertFalse(File(root,"trace-marker.txt").exists())
                compose.onNodeWithTag("terminal-pro-script-trace").performScrollTo().performClick()
                compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("terminal-pro-script-confirm").assertIsEnabled()}.isSuccess}
                assertEquals(0,begins.get());assertFalse(File(root,"trace-marker.txt").exists())
                compose.onNodeWithTag("terminal-pro-script-confirm").performScrollTo().performClick()
                compose.waitUntil(30_000){finishes.get()==1}
                assertEquals(1,begins.get());assertEquals(1,sawOutput.get())
                assertEquals("observed",File(root,"trace-marker.txt").readText())
            }finally{compose.runOnIdle{visible.value=false};compose.waitForIdle()}
        }finally{terminal.closeWorkspace();root.deleteRecursively()}
    }

    @Test fun compactRealShellToolbarKeepsActionsReachableAndValidatesRenameInDialog(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"compact-pty-toolbar").toFile()
        val primary=EmbeddedTerminal(context,root)
        val workspace=primary.workspaceSessions
        val records=ProjectRecords(context,java.util.UUID.randomUUID().toString())
        val visible=mutableStateOf(true)
        try{
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,1.5f)){
                    AstraCodeTheme{
                        Box(Modifier.width(270.dp).height(360.dp)){
                            if(visible.value)TerminalMultiplexerPane(primary,root.absolutePath,records=records)
                        }
                    }
                }
            }
            fun control(tag:String):SemanticsNodeInteraction{
                val node=compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
                val bounds=node.getUnclippedBoundsInRoot()
                assertTrue(tag+" touch target remains visible and at least 48dp",
                    bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
                return node
            }
            fun choose(id:Int){
                control("pty-session-picker").performClick()
                compose.onNodeWithTag("pty-session-"+id).performScrollTo().assertIsDisplayed().performClick()
            }
            fun actions(){control("pty-shell-actions").performClick()}
            control("terminal-pro-open")
            control("pty-new-session").performClick()
            val second=compose.runOnIdle{
                assertEquals(2,workspace.sessions.size)
                workspace.active
            }
            assertTrue(second!=1)
            choose(1)
            compose.runOnIdle{assertEquals(1,workspace.active)}
            // Destructive close remains unavailable on the primary shell.
            actions()
            compose.onNodeWithTag("pty-shell-close").assertDoesNotExist()
            compose.onNodeWithTag("pty-capture-open").assertExists()
            compose.onNodeWithText("Closing the workspace ends all sessions",substring=true).assertExists()
            compose.onNodeWithTag("pty-shell-split-"+second).performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle{assertEquals(second,workspace.secondary)}
            actions()
            compose.onNodeWithTag("pty-shell-single").performScrollTo().assertIsDisplayed().performClick()
            compose.runOnIdle{assertNull(workspace.secondary)}
            choose(second)
            actions()
            compose.onNodeWithTag("pty-shell-rename").performScrollTo().assertIsDisplayed().performClick()
            val name=compose.onNodeWithTag("pty-shell-name")
            name.assertIsDisplayed().performTextReplacement("Shell 1")
            compose.onNodeWithTag("pty-shell-name-save").assertIsDisplayed().performClick()
            compose.onNodeWithTag("pty-shell-name-error").assertIsDisplayed().assertTextContains("Choose a unique short name")
            compose.runOnIdle{assertEquals("Shell "+second,workspace.sessions.single{it.id==second}.label)}
            name.performTextReplacement("Tests")
            compose.onNodeWithTag("pty-shell-name-error").assertDoesNotExist()
            compose.onNodeWithTag("pty-shell-name-save").assertIsDisplayed().performClick()
            control("pty-session-picker").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Active shell: Tests"))
            actions()
            compose.onNodeWithTag("pty-shell-close").performScrollTo().assertIsDisplayed().performClick()
            // A real running shell requires its original explicit confirmation;
            // if the device could not initialize it, removing the empty item is safe.
            if(compose.onAllNodesWithText("End active named shell?").fetchSemanticsNodes().isNotEmpty()){
                compose.onNodeWithText("End shell").assertIsDisplayed().performClick()
            }
            compose.runOnIdle{
                assertEquals(listOf(1),workspace.sessions.map{it.id})
                assertEquals(1,workspace.active)
            }
        }finally{
            compose.runOnIdle{visible.value=false;primary.closeWorkspace()}
            compose.waitForIdle()
            root.deleteRecursively()
        }
    }

}
