package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class ReferenceReviewUiTest{
    @get:Rule val compose=createComposeRule()
    private val context get()=ApplicationProvider.getApplicationContext<Context>()
    private val source="package demo\nfun work() {\n    val amount = 2 + 3\n    // amount remains in comment\n    println(amount)\n}\n"
    private val renamed=source.replace("val amount","val total").replace("println(amount)","println(total)")
    private val path="Main.kt"
    private val panelVisible=mutableStateOf(true)
    private fun fixture(storage:FileManagementSystem,workspace:String,root:String,write:Boolean=true):DevelopmentRun{
        val prefs=context.getSharedPreferences("checked-local-reference-test",Context.MODE_PRIVATE)
        val grants=if(write)setOf(Grant.READ,Grant.WRITE) else setOf(Grant.READ)
        ChatPermissions(AccessLevel.CUSTOM,grants).save(prefs,workspace)
        return DevelopmentRun(context,workspace,storage,prefs,ExtensionShelf(context,workspace),Mutex()).apply{
            loaded=true
            latest={ChatAccess(null,root,{error("No command or model needed")},{},shelf=shelf)}
        }
    }
    private fun mountRename(run:DevelopmentRun){
        compose.setContent{
            AstraCodeTheme{if(panelVisible.value){
                val scope=rememberCoroutineScope();val bench=remember(run){Bench(run,scope)}
                Column(Modifier.verticalScroll(rememberScrollState())){
                    bench.localStructurePanel{_,_->}
                    Text(bench.report)
                }
                run.gate.pending?.let{ReviewTool(it)}
            }}
        }
    }
    private fun action(label:String){
        compose.onNodeWithText(label,substring=false).performScrollTo().assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun startTask(run:DevelopmentRun,node:SemanticsNodeInteraction){
        assertFalse("Previous local task has not settled",run.active)
        assertNull("Previous task still owns the development service",DevelopmentService.stopRun)
        node.performScrollTo().assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun task(run:DevelopmentRun,label:String)=startTask(run,compose.onNodeWithText(label,substring=false))
    private fun statusDiagnostic(run:DevelopmentRun):String=
        "status=${run.status}, active=${run.active}, serviceOwner=${DevelopmentService.stopRun!=null}, pendingReview=${run.gate.pending!=null}"
    private fun completed(run:DevelopmentRun,label:String){
        try{
            compose.waitUntil(20000){!run.active&&(run.status=="Completed · "+label||run.status.startsWith("Stopped")||run.status.startsWith("Finish the running")||run.status.startsWith("Optional "))}
        }catch(error:ComposeTimeoutException){
            throw AssertionError("$label did not settle: "+statusDiagnostic(run),error)
        }
        assertEquals("Completed · "+label,run.status)
        assertNull("Development service ownership did not clear",DevelopmentService.stopRun)
    }
    private fun stopped(run:DevelopmentRun){
        try{compose.waitUntil(20000){!run.active&&run.status.startsWith("Stopped ·")}}
        catch(error:ComposeTimeoutException){throw AssertionError("Reviewed refusal did not settle: "+statusDiagnostic(run),error)}
        assertNull("Development service ownership did not clear after refusal",DevelopmentService.stopRun)
    }
    private fun <T> settledFixture(run:DevelopmentRun,cleanup:()->Unit={},block:()->T):T{
        var primary:Throwable?=null
        try{return block()}
        catch(error:Throwable){primary=error;throw error}
        finally{
            try{
                compose.runOnIdle{
                    if(run.active)run.detach()
                    panelVisible.value=false
                }
                compose.waitForIdle()
                try{compose.waitUntil(5_000){!run.active&&DevelopmentService.stopRun==null}}
                catch(error:ComposeTimeoutException){throw AssertionError("Local fixture cleanup did not settle: "+statusDiagnostic(run),error)}
                compose.onNodeWithTag("local-ast-path").assertDoesNotExist()
                compose.onNodeWithTag("scoped-symbol-query").assertDoesNotExist()
                cleanup()
            }catch(error:Throwable){
                primary?.addSuppressed(error) ?: throw error
            }
        }
    }
    private fun dialog(title:String){
        compose.waitUntil(10000){compose.onAllNodesWithText(title,substring=false).fetchSemanticsNodes().isNotEmpty()}
    }
    private fun previewRename(run:DevelopmentRun){
        compose.onNodeWithTag("local-ast-path").performScrollTo().performTextReplacement(path)
        task(run,"Analyze selected source")
        completed(run,"Analyze selected source")
        compose.onNodeWithTag("checked-rename-expand").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("checked-rename-target-0").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("checked-rename-new-name").performScrollTo().performTextReplacement("total")
        task(run,"Preview checked local rename")
        completed(run,"Preview checked local rename")
        compose.onNodeWithTag("checked-rename-occurrence-0").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("checked-rename-occurrence-1").assertExists()
        compose.onNodeWithTag("checked-rename-diff").performScrollTo().assertExists()
    }

    @Test fun actualReviewedRenameAndUndoUseSingleFileCheckpointAndJournal(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"checked-local-rename").toFile()
        val id=UUID.randomUUID().toString()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText(path,source);storage.writeText("Unrelated.kt","fun untouched() = 1\n")
                val run=fixture(storage,id,root.path)
                settledFixture(run,cleanup={run.records.save("checkpoint",emptyMap())}){
                    mountRename(run)
                    previewRename(run)
                    assertEquals(source,storage.readTextFresh(path).text)
                    assertTrue(run.records.read("checkpoint").isEmpty())
                    task(run,"Review and apply local rename")
                    dialog("Apply checked local rename?")
                    assertEquals(source,storage.readTextFresh(path).text)
                    compose.onNodeWithText("Apply rename",substring=false).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                    completed(run,"Review and apply local rename")
                    assertEquals(renamed,storage.readTextFresh(path).text)
                    assertEquals("fun untouched() = 1\n",storage.readTextFresh("Unrelated.kt").text)
                    val checkpoint=run.records.read("checkpoint")
                    assertEquals(source,checkpoint[path]);assertEquals(path,checkpoint["@paths"])
                    assertNotNull(checkpoint["@turn"]);assertTrue(run.records.read("pending").isEmpty())
                    task(run,"Review undo local rename")
                    dialog("Undo checked local rename?")
                    assertEquals(renamed,storage.readTextFresh(path).text)
                    compose.onNodeWithText("Undo rename",substring=false).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                    completed(run,"Review undo local rename")
                    assertEquals(source,storage.readTextFresh(path).text)
                    assertEquals(checkpoint,run.records.read("checkpoint"))
                    assertTrue(run.records.read("pending").isEmpty())
                    assertEquals("fun untouched() = 1\n",storage.readTextFresh("Unrelated.kt").text)
                }
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun staleSourceAfterAffirmativeReviewIsRefusedWithoutOverwritingCheckpoint(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"checked-rename-stale").toFile()
        val id=UUID.randomUUID().toString()
        val later=source.replace("2 + 3","4 + 5")
        val earlierCheckpoint=mapOf("Other.kt" to "old snapshot","@paths" to "Other.kt","@time" to "1","@turn" to "prior")
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText(path,source)
                val run=fixture(storage,id,root.path)
                settledFixture(run,cleanup={run.records.save("checkpoint",emptyMap())}){
                    run.records.save("checkpoint",earlierCheckpoint)
                    mountRename(run);previewRename(run)
                    task(run,"Review and apply local rename");dialog("Apply checked local rename?")
                    storage.writeText(path,later)
                    compose.onNodeWithText("Apply rename",substring=false).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                    stopped(run)
                    assertEquals(later,storage.readTextFresh(path).text)
                    assertEquals(earlierCheckpoint,run.records.read("checkpoint"))
                    assertTrue(run.records.read("pending").isEmpty())
                }
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun protectedSourceRefusesApprovedRenameAndKeepsCheckpoint(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"checked-rename-protected").toFile()
        val id=UUID.randomUUID().toString()
        val rule=ProjectAiRuleMemory(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText(path,source);rule.save(ProjectAiRules(protectedPaths=listOf(path)))
                val run=fixture(storage,id,root.path)
                settledFixture(run){
                    mountRename(run);previewRename(run)
                    task(run,"Review and apply local rename");dialog("Apply checked local rename?")
                    compose.onNodeWithText("Apply rename",substring=false).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                    stopped(run)
                    assertEquals(source,storage.readTextFresh(path).text)
                    assertTrue(run.status.contains("protected",true))
                    assertTrue(run.records.read("checkpoint").isEmpty());assertTrue(run.records.read("pending").isEmpty())
                }
            }
        }finally{rule.save(ProjectAiRules());root.deleteRecursively()}
    }

    @Test fun realProjectReferencesPeekAndExactNavigationRefuseChangedSource(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"scoped-reference-preview").toFile()
        val id=UUID.randomUUID().toString()
        val sourceUse="package demo\nfun use(target: Target) = target\n"
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Target.kt","package demo\nclass Target\n")
                storage.writeText("Use.kt",sourceUse)
                storage.writeText("Other.java","package demo;\nclass Other { Target field; }\n")
                val run=fixture(storage,id,root.path,write=false)
                val jump=AtomicReference<Pair<String,Int>?>()
                settledFixture(run){
                    compose.setContent{
                        AstraCodeTheme{if(panelVisible.value){
                            val scope=rememberCoroutineScope();val bench=remember(run){Bench(run,scope)}
                            Column(Modifier.verticalScroll(rememberScrollState())){
                                bench.scopedSymbolPanel{p,l->jump.set(p to l)}
                                Text(bench.report)
                            }
                            run.gate.pending?.let{ReviewTool(it)}
                        }}
                    }
                    action("Project-wide scoped symbols")
                    task(run,"Refresh project symbol index");completed(run,"Refresh project symbol index")
                    compose.onNodeWithTag("scoped-symbol-query").performScrollTo().performTextReplacement("demo.Target")
                    task(run,"Search scoped declarations");completed(run,"Search scoped declarations")
                    compose.onNodeWithTag("indexed-symbol-0").performScrollTo().assertIsDisplayed()
                    task(run,"References");completed(run,"Find scoped reference candidates")
                    compose.onNodeWithText("Kotlin only",substring=true).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("Other.java",substring=true).assertDoesNotExist()
                    startTask(run,compose.onNodeWithTag("scoped-reference-row-1"))
                    completed(run,"Inspect indexed source token")
                    compose.onNodeWithTag("scoped-reference-excerpt").performScrollTo().assertTextContains("▶ 2:",substring=true)
                    compose.onNodeWithTag("scoped-reference-open").performScrollTo().assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(8000){jump.get()==("Use.kt" to 2)}
                    jump.set(null)
                    storage.writeText("Use.kt",sourceUse.replace("Target","Others"))
                    compose.onNodeWithTag("scoped-reference-open").performScrollTo().assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(10000){compose.onAllNodesWithText("Indexed source changed",substring=true).fetchSemanticsNodes().isNotEmpty()}
                    assertNull(jump.get())
                }
            }
        }finally{root.deleteRecursively()}
    }
}
