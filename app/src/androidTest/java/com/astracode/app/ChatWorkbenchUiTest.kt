package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ChatWorkbenchUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun actualChatScopeInspectorAndDraftOnlyFollowUpDoNotSendAnotherRequest() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-workbench-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Earlier work")
        val user=store.appendMessage(thread.id,AiConversationRole.USER,"Check this source locally.")
        val reply=store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"A prior source review.",providerId="openai",modelId="fixture")
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id).putString("chat_route","openai")
            .putString("model_openai","fixture").commit()
        val sent=java.util.concurrent.atomic.AtomicInteger(0)
        val transport=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                sent.incrementAndGet();error("Draft controls must not contact the provider")
            }
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                preferences=prefs,conversationStore=store,replySource=transport)}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-followup-"+reply.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Hello!")
            compose.onNodeWithTag("chat-scope-indicator").assertTextContains("Prompt only",substring=true)
            compose.onNodeWithTag("chat-draft-scope").performScrollTo().performClick()
            compose.onNodeWithTag("chat-draft-scope-details").assertTextContains("Prompt only",substring=true)
            compose.onNodeWithText("Close",ignoreCase=false).performClick()
            compose.onNodeWithTag("chat-followup-"+reply.id).performScrollTo().performClick()
            compose.onNodeWithTag("chat-followup-debug").performScrollTo().performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertTextContains("immediately previous assistant reply",substring=true)}.isSuccess}
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Hello!",substring=true)
                .assertTextContains("immediately previous assistant reply",substring=true)
            compose.runOnIdle{assertEquals(0,sent.get())}
            assertEquals(listOf(user.id,reply.id),store.loadMessages(thread.id).map{it.id})
        }finally{
            store.deleteThread(thread.id);store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun searchShowsTheLateMatchAndSelectsTheActualMessage() {
        fun message(id:Long,role:AiConversationRole,body:String)=
            AiConversationMessage(id,"thread",role,body,"openai","fixture",0,null,null)
        var selected=-1
        val messages=listOf(message(11,AiConversationRole.USER,"Needle user"),
            message(12,AiConversationRole.ASSISTANT,"long text ".repeat(500)+"needle from assistant"))
        compose.setContent{AstraCodeTheme{ChatLookup(messages,false,"",{},select={selected=it})}}
        compose.onNodeWithTag("chat-lookup-query").performTextInput("needle")
        compose.onNodeWithTag("chat-lookup-role-assistant").performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-lookup-hit-12").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("chat-lookup-hit-11").assertDoesNotExist()
        compose.onNodeWithTag("chat-lookup-hit-12").assertTextContains("needle from assistant",substring=true).performClick()
        compose.runOnIdle{assertEquals(1,selected)}
    }

    @Test fun pagedCodeViewerWrapsAndReviewsTheFullImmutableFence() {
        val code="echo local\n".repeat(1250)+"echo tail_marker"
        var reviewed:String?=null
        compose.setContent{AstraCodeTheme{Column(Modifier.fillMaxSize()){CodeMessageCard("bash",code){reviewed=it}}}}
        compose.onNodeWithTag("chat-code-wrap").performClick()
        compose.onNodeWithText("Wrapped lines").assertExists()
        compose.onNodeWithContentDescription("Expand code").performClick()
        compose.onNodeWithTag("chat-code-next").assertIsEnabled().performClick()
        compose.onNodeWithTag("chat-full-code-page").assertTextContains("tail_marker",substring=true)
        assertNull(reviewed)
        compose.onNodeWithTag("chat-full-code-review").performClick()
        compose.runOnIdle{assertEquals(code,reviewed)}
        compose.onNodeWithContentDescription("Close code").performClick()
    }

    @Test fun commandReceiptOffersExplicitLocalDraftAction() {
        var chosen=false
        var opened=""
        compose.setContent{AstraCodeTheme{ChatCommandResultDialog("Exit 3\nsrc/Main.kt:9:2 compiler rejected",true,{},openDiagnostic={path,line->opened="$path:$line"},draftInvestigation={chosen=true})}}
        compose.onNodeWithText("Exit code 3").assertIsDisplayed()
        compose.onNodeWithTag("chat-command-line-src/Main.kt:9").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("src/Main.kt:9",opened)}
        compose.onNodeWithTag("chat-command-investigate").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle{assertTrue(chosen)}
    }

    @Test fun realDelayedChunksDoNotUnpauseReadingAndCanReturnToLatest() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-follow-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val more=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val transport=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                onEvent(AiStreamEvent.TextDelta("First actual chunk."))
                check(more.await(25,java.util.concurrent.TimeUnit.SECONDS))
                onEvent(AiStreamEvent.TextDelta("\n\n"+"line ".repeat(600)+"Latest actual marker."))
                check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS))
                return "First actual chunk.\n\n"+"line ".repeat(600)+"Latest actual marker."
            }
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Review a project",assistant=WorkspaceAiAssistant(context),
                preferences=prefs,conversationStore=store,replySource=transport)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText("First actual chunk.",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Pause follow").performClick()
            more.countDown()
            compose.waitUntil(10_000){compose.onAllNodesWithText("Latest actual marker.",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Jump to latest").performClick()
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Pause follow")
            finish.countDown()
            compose.waitUntil(10_000){store.listThreads(workspace).any{thread->
                store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT&&it.content.endsWith("Latest actual marker.")}
            }}
        }finally{
            more.countDown();finish.countDown()
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.close();prefs.edit().clear().commit()
        }
    }
}
