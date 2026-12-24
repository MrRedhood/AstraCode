package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

class OfflineIntelligenceWorkbenchUiTest {
    @get:Rule val compose=createComposeRule()
    private fun completedTask(run:DevelopmentRun,title:String){
        assertNull("Previous task still owns the development service before $title",DevelopmentService.stopRun)
        val before=run.status
        compose.onNodeWithText(title,substring=false).performScrollTo().assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        try{
            compose.waitUntil(timeoutMillis=20_000){!run.active&&run.status!=before}
        }catch(error:ComposeTimeoutException){
            throw AssertionError("$title did not settle: status=${run.status}, active=${run.active}, serviceOwner=${DevelopmentService.stopRun!=null}, pendingReview=${run.gate.pending!=null}",error)
        }
        assertEquals("Completed · $title",run.status)
        assertNull("Development service ownership did not clear after $title",DevelopmentService.stopRun)
    }
    @Test fun actualPrivateProjectWorkbenchScansAndPreviewsWithoutWriting() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"offline-intelligence").toFile()
        val show=mutableStateOf(true)
        val source="package demo\n\nfun f() {\n    val amount = 2 + 3\n    println(amount)\n}"
        try {
            FileManagementSystem(root.toPath()).use{storage->
                Files.write(root.toPath().resolve("Main.kt"),source.toByteArray())
                val id=UUID.randomUUID().toString()
                val prefs=context.getSharedPreferences("offline-intelligence-fixture",Context.MODE_PRIVATE)
                // This test covers local read-only analysis and previews, not permission denial.
                ChatPermissions(AccessLevel.CUSTOM,setOf(Grant.READ)).save(prefs,id)
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected model/tool call")},{},shelf=run.shelf)
                run.latest={access}
                try{
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                    if(show.value)Workbench(run,rememberCoroutineScope(),access){}
                }}}
                compose.onNodeWithTag("workbench-open-intelligence").performScrollTo().performClick()
                compose.onNodeWithText("Offline syntax tree and local intelligence").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("local-ast-path").performScrollTo().performTextReplacement("Main.kt")
                completedTask(run,"Analyze selected source")
                compose.onNodeWithText("AST snapshot: Main.kt. Reanalyze after edits.").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Offline project regex replacement").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("local-regex-expression").performScrollTo().performTextReplacement("amount")
                compose.onNodeWithTag("local-regex-replacement").performScrollTo().performTextReplacement("total")
                completedTask(run,"Preview regex replacement")
                compose.runOnIdle{
                    val edit=run.preview.single()
                    assertEquals("Main.kt",edit.path);assertEquals(source,edit.before)
                    assertEquals(source.replace("amount","total"),edit.after)
                    assertEquals(source,storage.readText("Main.kt").text)
                }
                }finally{
                    compose.runOnIdle{if(run.active)run.detach();show.value=false}
                    compose.waitForIdle()
                    compose.onNodeWithText("Offline syntax tree and local intelligence").assertDoesNotExist()
                    if(run.active)compose.waitUntil(timeoutMillis=5_000){!run.active&&DevelopmentService.stopRun==null}
                }
            }
        }finally{root.deleteRecursively()}
    }
}
