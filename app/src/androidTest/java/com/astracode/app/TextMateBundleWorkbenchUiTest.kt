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

class TextMateBundleWorkbenchUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun codeIntelligenceInstallsAnEmbeddedGrammarBundle(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"textmate-bundle").toFile()
        val prior=LocalTextMateGrammars.current()
        try{
            LocalTextMateGrammars.reset(context)
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("syntax-bundle-fixture",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Offline grammar must not invoke model/tools")},{},shelf=run.shelf)
                run.latest={access}
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                    Workbench(run,rememberCoroutineScope(),access){}
                }}}
                compose.onNodeWithTag("workbench-open-intelligence").performScrollTo().performClick()
                compose.onNodeWithText("TextMate grammar import (offline)").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Example embedded grammar bundle").performScrollTo().performClick()
                compose.onNodeWithText("Validate and install local grammar").performScrollTo().performClick()
                compose.waitUntil(timeoutMillis=15000){
                    LocalTextMateGrammars.match("preview.atpl")?.scope=="text.astra-template" &&
                        compose.onAllNodesWithText("Installed grammar set. Reopen any existing editor to refresh colors.").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Installed grammar set. Reopen any existing editor to refresh colors.").performScrollTo().assertIsDisplayed()
                compose.runOnIdle{
                    assertEquals(2,LocalTextMateGrammars.current().size)
                    assertNull(LocalTextMateGrammars.match("preview.astra-expression"))
                    val spans=findSyntaxHighlightSpans("<code>print</code>","preview.atpl")
                    assertTrue(spans.any{it.start==6&&it.end==11&&it.style.color==SyntaxPalette.Keyword})
                }
            }
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
            root.deleteRecursively()
        }
    }
}
