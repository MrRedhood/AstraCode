package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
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
        val show=mutableStateOf(true)
        try{
            LocalTextMateGrammars.reset(context)
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("syntax-bundle-fixture",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Offline grammar must not invoke model/tools")},{},shelf=run.shelf)
                run.latest={access}
                try{
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                    if(show.value)Workbench(run,rememberCoroutineScope(),access){}
                }}}
                compose.onNodeWithTag("workbench-open-intelligence").performScrollTo().performClick()
                compose.onNodeWithText("TextMate grammar import (offline)").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Example embedded grammar bundle").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.onNodeWithText("Validate and install local grammar").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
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
                }finally{
                    compose.runOnIdle{show.value=false}
                    compose.waitForIdle()
                    compose.onNodeWithText("TextMate grammar import (offline)").assertDoesNotExist()
                }
            }
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
            root.deleteRecursively()
        }
    }

    private val selectedHost="""{"scopeName":"text.document-host","patterns":[{"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.document-expression"}]}]}"""
    private val selectedDependency="""{"scopeName":"source.document-expression","patterns":[{"name":"keyword.document","match":"let"}]}"""
    private val hostUri get()=android.net.Uri.parse("content://com.android.externalstorage.documents/document/host.json")
    private val depUri get()=android.net.Uri.parse("content://com.android.externalstorage.documents/document/dep.json")

    @Test fun multipleDocumentReadIsBoundedPermissionAwareAndNeverPartiallyInstalls(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val network=com.astracode.connectors.AstraOfflineNetwork
        val priorOffline=network.enabled
        val prior=LocalTextMateGrammars.current()
        val unknown=android.net.Uri.parse("content://example.remote.provider/document/grammar.json")
        try{
            network.setOffline(context,true)
            kotlinx.coroutines.runBlocking{
                val opened=mutableListOf<android.net.Uri>()
                val selected=readPickedTextMateDocuments(listOf(hostUri,depUri)){uri->
                    opened+=uri
                    (if(uri==hostUri)selectedHost else selectedDependency).byteInputStream()
                }
                assertEquals(listOf(hostUri,depUri),opened)
                assertEquals(listOf("text.document-host","source.document-expression"),selected.map{it.scope})
                assertEquals(prior,LocalTextMateGrammars.current())
                opened.clear()
                val denied=runCatching{readPickedTextMateDocuments(listOf(hostUri,unknown)){uri->
                    opened+=uri;selectedHost.byteInputStream()
                }}.exceptionOrNull()
                assertTrue(denied is com.astracode.connectors.AstraOfflineException)
                assertEquals(listOf(hostUri),opened)
                opened.clear()
                assertTrue(runCatching{readPickedTextMateDocuments(listOf(hostUri,hostUri)){uri->
                    opened+=uri;selectedHost.byteInputStream()
                }}.isFailure)
                assertTrue(runCatching{readPickedTextMateDocuments((1..7).map{
                    android.net.Uri.parse("content://com.android.externalstorage.documents/document/$it.json")
                }){uri->opened+=uri;selectedHost.byteInputStream()}}.isFailure)
                assertTrue(opened.isEmpty())
                for(bytes in listOf(ByteArray(LocalTextMateGrammars.GRAMMAR_LIMIT+1),byteArrayOf(0xff.toByte()),
                    "[$selectedHost]".toByteArray(),selectedHost.toByteArray())){
                    assertTrue(runCatching{readPickedTextMateDocuments(listOf(hostUri,depUri)){uri->
                        (if(uri==hostUri)selectedHost.toByteArray() else bytes).inputStream()
                    }}.isFailure)
                }
                assertEquals(prior,LocalTextMateGrammars.current())
            }
            network.setOffline(context,false)
            val baseline=network.activeExternalCount
            kotlinx.coroutines.runBlocking{
                val selected=readPickedTextMateDocuments(listOf(hostUri,unknown)){uri->
                    assertEquals(baseline+(if(uri==unknown)1 else 0),network.activeExternalCount)
                    (if(uri==hostUri)selectedHost else selectedDependency).byteInputStream()
                }
                assertEquals(2,selected.size)
                assertEquals(baseline,network.activeExternalCount)
                assertTrue(runCatching{readPickedTextMateDocuments(listOf(hostUri,unknown)){uri->
                    if(uri==unknown)error("fixture read failed")
                    selectedHost.byteInputStream()
                }}.isFailure)
                assertEquals(baseline,network.activeExternalCount)
            }
            assertEquals(prior,LocalTextMateGrammars.current())
        }finally{network.setOffline(context,priorOffline)}
    }

    @Test fun selectedDocumentsNeedExplicitAssociationsAssemblyAndSeparateInstallation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"textmate-selected-documents").toFile()
        val network=com.astracode.connectors.AstraOfflineNetwork
        val priorOffline=network.enabled
        val prior=LocalTextMateGrammars.current()
        val show=mutableStateOf(true)
        try{
            network.setOffline(context,true)
            LocalTextMateGrammars.reset(context)
            val selected=kotlinx.coroutines.runBlocking{readPickedTextMateDocuments(listOf(hostUri,depUri)){uri->
                (if(uri==hostUri)selectedHost else selectedDependency).byteInputStream()
            }}
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("syntax-selected-fixture",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Offline grammar must not invoke models or tools")},{},shelf=run.shelf)
                run.latest={access}
                try{
                    compose.setContent{AstraCodeTheme{if(show.value){
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.localTextMatePanel(selected)}
                    }}}
                    compose.onNodeWithText("Select multiple grammar files").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("Assemble selected grammar bundle").performScrollTo().assertIsNotEnabled()
                    compose.onNodeWithText("Validate and install local grammar").assertDoesNotExist()
                    compose.onNodeWithTag("textmate-document-extensions-0").performScrollTo().performTextReplacement(".document.tpl")
                    compose.onNodeWithTag("textmate-document-embedded-1").performScrollTo().assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.onNodeWithText("Assemble selected grammar bundle").performScrollTo().assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(15000){
                        compose.onAllNodesWithText("Assembled 2 grammar documents for review. Not installed.").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithText("text.document-host · document.tpl").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("source.document-expression · Embedded grammar only").performScrollTo().assertIsDisplayed()
                    assertTrue(LocalTextMateGrammars.current().isEmpty())
                    compose.onNodeWithText("Validate and install local grammar").performScrollTo().assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(15000){
                        LocalTextMateGrammars.match("demo.document.tpl")?.scope=="text.document-host"&&
                            compose.onAllNodesWithText("Installed grammar set. Reopen any existing editor to refresh colors.").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.runOnIdle{
                        assertNull(LocalTextMateGrammars.match("demo.document-expression"))
                        val spans=findSyntaxHighlightSpans("<code>let</code>","demo.document.tpl")
                        assertTrue(spans.any{it.start==6&&it.end==9&&it.style.color==SyntaxPalette.Keyword})
                    }
                }finally{
                    compose.runOnIdle{show.value=false}
                    compose.waitForIdle()
                    compose.onNodeWithText("TextMate grammar import (offline)").assertDoesNotExist()
                }
            }
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
            network.setOffline(context,priorOffline)
            root.deleteRecursively()
        }
    }
}
