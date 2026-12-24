package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
    @Test fun actualPrivateProjectWorkbenchScansAndPreviewsWithoutWriting() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"offline-intelligence").toFile()
        val source="package demo\n\nfun f() {\n    val amount = 2 + 3\n    println(amount)\n}"
        try {
            FileManagementSystem(root.toPath()).use{storage->
                Files.write(root.toPath().resolve("Main.kt"),source.toByteArray())
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("offline-intelligence-fixture",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected model/tool call")},{},shelf=run.shelf)
                run.latest={access}
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithTag("workbench-open-intelligence").performScrollTo().performClick()
                compose.onNodeWithText("Offline syntax tree and local intelligence").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("local-ast-path").performScrollTo().performTextReplacement("Main.kt")
                compose.onNodeWithText("Analyze selected source").performScrollTo().performClick()
                compose.waitUntil(timeoutMillis=20000){run.status.startsWith("Completed")&&!run.active}
                compose.onNodeWithText("AST snapshot: Main.kt. Reanalyze after edits.").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Offline project regex replacement").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("local-regex-expression").performScrollTo().performTextReplacement("amount")
                compose.onNodeWithTag("local-regex-replacement").performScrollTo().performTextReplacement("total")
                compose.onNodeWithText("Preview regex replacement").performScrollTo().performClick()
                compose.waitUntil(timeoutMillis=20000){run.preview.isNotEmpty()&&!run.active}
                compose.runOnIdle{
                    val edit=run.preview.single()
                    assertEquals("Main.kt",edit.path);assertEquals(source,edit.before)
                    assertEquals(source.replace("amount","total"),edit.after)
                    assertEquals(source,storage.readText("Main.kt").text)
                }
            }
        }finally{root.deleteRecursively()}
    }
}
