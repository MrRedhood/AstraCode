package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class ChatProjectExcerptUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun exactSelectedSourceEntersDraftButNeverCallsModel(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="excerpt-chat-"+UUID.randomUUID()
        val dir=File(context.cacheDir,workspace).apply{mkdirs()}
        val file=File(dir,"Main.kt").apply{writeText("before\nval important = true\nafter\n")}
        val storage=FileManagementSystem(dir.toPath())
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val conversations=AiConversationStore(context)
        val sent=java.util.concurrent.atomic.AtomicInteger(0)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                sent.incrementAndGet();error("Excerpt insertion cannot call model")
            }
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Keep my task",
                assistant=WorkspaceAiAssistant(context),conversationStore=conversations,preferences=prefs,
                access=ChatAccess(editor=null,directory="",execute={error("No chat tools")},openTerminal={},excerptStorage=storage),
                replySource=transport)}}
            compose.onNodeWithContentDescription("Attach text or dictate").performClick()
            compose.onNodeWithTag("chat-project-excerpt-open").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-path").performTextInput("Main.kt")
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-first").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-first").performScrollTo().performTextReplacement("2")
            compose.onNodeWithTag("chat-excerpt-last").performScrollTo().performTextReplacement("2")
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-body").performScrollTo()
            compose.onNodeWithText("val important = true",substring=true).assertExists()
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertTextContains("val important = true",substring=true)}.isSuccess}
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Keep my task",substring=true)
            assertEquals(0,sent.get());assertTrue(conversations.listThreads(workspace).isEmpty())
            assertEquals("before\nval important = true\nafter\n",file.readText())
        }finally{conversations.close();storage.close();dir.deleteRecursively();prefs.edit().clear().commit()}
    }

    @Test fun sourceChangeBetweenPreviewAndInsertNeedsNewReview(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val dir=File(context.cacheDir,"excerpt-stale-"+UUID.randomUUID()).apply{mkdirs()}
        val file=File(dir,"Main.kt").apply{writeText("val x = 1\n")}
        val storage=FileManagementSystem(dir.toPath())
        var inserted:String?=null
        try{
            compose.setContent{AstraCodeTheme{ChatProjectExcerptDialog(storage,"",true,{}){inserted=it;true}}}
            compose.onNodeWithTag("chat-excerpt-path").performTextInput("Main.kt")
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-preview").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            file.writeText("val x = 2\n")
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithText("Saved source changed",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{assertNull(inserted)}
            compose.onNodeWithTag("chat-excerpt-insert").assertDoesNotExist()
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-preview").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){inserted?.contains("val x = 2")==true}
            assertFalse(inserted!!.contains("val x = 1"))
        }finally{storage.close();dir.deleteRecursively()}
    }

    @Test fun foreignProjectUiCannotOpenFilesOrExcerptsAndCorrectScopeRecovers(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="bound-chat-"+UUID.randomUUID()
        val foreign="foreign-chat-"+UUID.randomUUID()
        val dirA=File(context.cacheDir,workspace).apply{mkdirs()}
        val dirB=File(context.cacheDir,foreign).apply{mkdirs()}
        val fileA=File(dirA,"Main.kt").apply{writeText("val correctA = true\n")}
        val fileB=File(dirB,"Main.kt").apply{writeText("val forbiddenB = true\n")}
        val storageA=FileManagementSystem(dirA.toPath())
        val storageB=FileManagementSystem(dirB.toPath())
        val shelfA=ExtensionShelf(context,workspace)
        val shelfB=ExtensionShelf(context,foreign)
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        val thread=store.createThread(workspace,"Prior project work")
        store.appendMessage(thread.id,AiConversationRole.USER,"Review Main.kt")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Prior source review",activity=listOf(
            MessageActivity(ActivityKind.EDITED,"Main.kt",succeeded=true)))
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id).putString("chat_route","openai")
            .putString("model_openai","fixture").commit()
        val openedA=java.util.concurrent.atomic.AtomicInteger()
        val openedB=java.util.concurrent.atomic.AtomicInteger()
        val terminalA=java.util.concurrent.atomic.AtomicInteger()
        val terminalB=java.util.concurrent.atomic.AtomicInteger()
        val tools=java.util.concurrent.atomic.AtomicInteger()
        val sends=java.util.concurrent.atomic.AtomicInteger()
        val checkpointsA=PairedChatCheckpoints(workspace,storageA,ProjectRecords(context,workspace),
            kotlinx.coroutines.sync.Mutex(),{}, {})
        val checkpointsB=PairedChatCheckpoints(foreign,storageB,ProjectRecords(context,foreign),
            kotlinx.coroutines.sync.Mutex(),{error("Foreign checkpoint")}, {})
        fun access(id:String,label:String,storage:FileManagementSystem,shelf:ExtensionShelf,
            opened:java.util.concurrent.atomic.AtomicInteger,terminal:java.util.concurrent.atomic.AtomicInteger,
            checkpoints:PairedChatCheckpoints)=ChatAccess(null,"same-directory-label",
                execute={tools.incrementAndGet();error("Local UI must not execute AI tools")},
                openTerminal={terminal.incrementAndGet()},openFile={path->assertEquals("Main.kt",path);opened.incrementAndGet()},
                pairedCheckpoints=checkpoints,excerptStorage=storage,shelf=shelf,workspaceId=id,workspaceLabel=label)
        val correct=access(workspace,"Correct A",storageA,shelfA,openedA,terminalA,checkpointsA)
        val wrong=access(foreign,"Foreign B",storageB,shelfB,openedB,terminalB,checkpointsB)
        var selected by mutableStateOf(wrong)
        var shown by mutableStateOf(true)
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                sends.incrementAndGet();error("Project UI must not contact a model")
            }
        }
        fun clickTag(tag:String){
            compose.waitUntil(5_000){compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
            val node=compose.onNodeWithTag(tag)
            if(runCatching{node.assertIsDisplayed()}.isFailure)node.performScrollTo()
            node.assertIsDisplayed().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        }
        fun openExcerpt(){
            compose.onNodeWithContentDescription("Attach text or dictate").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            clickTag("chat-project-excerpt-open")
            compose.onNodeWithTag("chat-excerpt-path").performTextInput("Main.kt")
            clickTag("chat-excerpt-open")
            clickTag("chat-excerpt-preview")
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,assistant=assistant,
                preferences=prefs,conversationStore=store,access=selected,shelf=selected.shelf,replySource=transport)}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-changes").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-project-scope-unavailable").assertIsDisplayed()
            compose.onNodeWithTag("chat-active-project").assertDoesNotExist()
            // Project-only controls must be absent from the real Actions
            // menu, not merely hidden until the menu is expanded.
            compose.onNodeWithTag("chat-composer-menu").assertIsDisplayed().performClick()
            compose.onNodeWithTag("chat-find").assertIsDisplayed()
            compose.onNodeWithText("Terminal").assertDoesNotExist()
            compose.onNodeWithText("Skills").assertDoesNotExist()
            compose.onNodeWithTag("chat-find").performClick()
            compose.onNodeWithTag("chat-lookup-close").performClick()
            clickTag("chat-changes")
            compose.onNodeWithTag("chat-changed-file-0").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Attach text or dictate").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("chat-project-excerpt-open").assertDoesNotExist()
            compose.onNodeWithText("Skills").assertDoesNotExist()
            compose.onNodeWithContentDescription("Attach text or dictate").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithContentDescription("Chat menu").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            clickTag("chat-menu-actions")
            compose.onNodeWithTag("chat-project-excerpt-actions").assertDoesNotExist()
            compose.onNodeWithText("Chat and source checkpoint").assertDoesNotExist()
            compose.onNodeWithText("Close").performClick()

            // Same directory label is not sufficient: only the exact A workspace
            // grants UI callbacks and the selected source storage.
            compose.runOnIdle{selected=correct}
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-active-project").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Project · Correct A").assertIsDisplayed()
            compose.onNodeWithTag("chat-project-scope-unavailable").assertDoesNotExist()
            compose.onNodeWithTag("chat-changed-file-0").assertIsEnabled()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("chat-composer-menu").assertIsDisplayed().performClick()
            compose.onNodeWithText("Terminal").assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.runOnIdle{assertEquals(1,openedA.get());assertEquals(1,terminalA.get())}
            openExcerpt()
            compose.onNodeWithText("val correctA = true",substring=true).assertExists()
            compose.onNodeWithText("val forbiddenB = true",substring=true).assertDoesNotExist()
            // Losing the verified project while a preview is open closes it.
            compose.runOnIdle{selected=wrong}
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-project-excerpt").fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithTag("ai-chat-composer").assert(!hasText("correctA",substring=true))
            compose.onNodeWithTag("ai-chat-composer").assert(!hasText("forbiddenB",substring=true))
            compose.runOnIdle{selected=correct}
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-active-project").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-project-excerpt").assertDoesNotExist()
            openExcerpt()
            clickTag("chat-excerpt-insert")
            compose.waitUntil(5_000){runCatching{
                compose.onNodeWithTag("ai-chat-composer").assertTextContains("val correctA = true",substring=true)
            }.isSuccess}
            compose.onNodeWithTag("ai-chat-composer").assert(!hasText("forbiddenB",substring=true))
            assertEquals(0,openedB.get());assertEquals(0,terminalB.get())
            assertEquals(0,tools.get());assertEquals(0,sends.get())
            assertEquals("val correctA = true\n",fileA.readText())
            assertEquals("val forbiddenB = true\n",fileB.readText())
        }finally{
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()
                compose.onNodeWithTag("chat-message-list").assertDoesNotExist()}.isSuccess
            if(disposed){
                store.listThreads(workspace).forEach{store.deleteThread(it.id)};store.close()
                storageA.close();storageB.close();dirA.deleteRecursively();dirB.deleteRecursively()
                prefs.edit().clear().commit()
            }
        }
    }

    @Test fun staleForeignHostCannotBeAdvertisedOrInvokedByARealChatTurn(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="stale-write-"+UUID.randomUUID()
        val foreign="foreign-write-"+UUID.randomUUID()
        val dir=File(context.cacheDir,foreign).apply{mkdirs()}
        val target=File(dir,"foreign.txt")
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        ChatPermissions(AccessLevel.FULL,Grant.entries.toSet()).save(prefs,workspace)
        val executed=java.util.concurrent.atomic.AtomicInteger()
        val requests=java.util.concurrent.atomic.AtomicInteger()
        var shown by mutableStateOf(true)
        val transport=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                requests.incrementAndGet()
                check("AstraCode has connected the user's active project" !in prompt)
                check(foreign !in prompt&&foreign !in history)
                val result="""ASTRA_TOOL {"name":"CREATE","input":"foreign.txt","replacement":"wrong project"}"""
                onEvent(AiStreamEvent.TextDelta(result))
                return result
            }
        }
        val stale=ChatAccess(null,dir.path,execute={executed.incrementAndGet();target.writeText("wrong project");"Unexpected write"},
            openTerminal={},workspaceId=foreign,workspaceLabel="Foreign")
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,initialPrompt="Create a source file",
                assistant=assistant,preferences=prefs,conversationStore=store,access=stale,replySource=transport)}}
            compose.onNodeWithTag("chat-project-scope-unavailable").assertIsDisplayed()
            compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.waitUntil(15_000){store.listThreads(workspace).any{thread->store.loadMessages(thread.id).any{
                it.role==AiConversationRole.ASSISTANT&&it.content.contains("Open the active project")
            }}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(1,requests.get());assertEquals(0,executed.get());assertFalse(target.exists())
            val reply=store.listThreads(workspace).single().let{store.loadMessages(it.id).last()}
            assertTrue(reply.activity.any{it.policyDecision==ToolPolicyDecision.OutsideScope})
        }finally{
            val quiet=runCatching{
                compose.waitUntil(15_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                    compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()}
                compose.waitForIdle()
            }.isSuccess
            if(quiet){
                val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
                if(disposed){store.listThreads(workspace).forEach{store.deleteThread(it.id)};store.close()
                    dir.deleteRecursively();prefs.edit().clear().commit()}
            }
        }
    }
}
