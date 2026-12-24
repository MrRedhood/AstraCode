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
    @Test fun selectedGrammarDocumentUsesExactOfflineAuthorityAndBoundedRead(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val network=com.astracode.connectors.AstraOfflineNetwork
        val previous=network.enabled
        val local=android.net.Uri.parse("content://com.android.externalstorage.documents/document/grammar.json")
        val unknown=android.net.Uri.parse("content://example.remote.grammar/document/grammar.json")
        val grammar="""{"scopeName":"source.fixture","fileTypes":["fixture"],"patterns":[{"match":"x","name":"keyword.control"}]}"""
        val prior=LocalTextMateGrammars.current()
        try{
            network.setOffline(context,true)
            kotlinx.coroutines.runBlocking{
                var called=false
                val failure=runCatching{readPickedTextMateGrammar(unknown){called=true;grammar.byteInputStream()}}.exceptionOrNull()
                assertTrue(failure is com.astracode.connectors.AstraOfflineException)
                assertFalse(called)
                assertEquals(grammar,readPickedTextMateGrammar(local){called=true;grammar.byteInputStream()})
                assertTrue(called)
                assertTrue(runCatching{
                    readPickedTextMateGrammar(local){ByteArray(LocalTextMateGrammars.BUNDLE_LIMIT+1).inputStream()}
                }.isFailure)
                assertTrue(runCatching{readPickedTextMateGrammar(local){byteArrayOf(0xff.toByte()).inputStream()}}.isFailure)
            }
            network.setOffline(context,false)
            val before=network.activeExternalCount
            kotlinx.coroutines.runBlocking{
                assertEquals(grammar,readPickedTextMateGrammar(unknown){
                    assertEquals(before+1,network.activeExternalCount)
                    grammar.byteInputStream() // local fixture, no cloud document contact
                })
                assertEquals(before,network.activeExternalCount)
                assertTrue(runCatching{readPickedTextMateGrammar(unknown){error("fixture read failed")}}.isFailure)
                assertEquals(before,network.activeExternalCount)
            }
            assertEquals(prior,LocalTextMateGrammars.current()) // read alone must never install
        }finally{network.setOffline(context,previous)}
    }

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
