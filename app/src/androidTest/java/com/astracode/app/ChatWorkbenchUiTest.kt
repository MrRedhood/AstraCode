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
        val entered=java.util.concurrent.CountDownLatch(1)
        val secondDelivered=java.util.concurrent.CountDownLatch(1)
        val exited=java.util.concurrent.CountDownLatch(1)
        val firstChunk="First actual chunk."
        // Distinct paragraphs make the tail a genuinely later lazy-layout position,
        // without depending on one giant Text node's clipped semantics.
        val secondChunk="\n\n"+(1..18).joinToString("\n\n"){"Response paragraph $it: concrete output from the same wire request."}+
            "\n\nLatest actual marker."
        val full=firstChunk+secondChunk
        var shown by mutableStateOf(true)
        val transport=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                entered.countDown()
                try{
                    onEvent(AiStreamEvent.TextDelta(firstChunk))
                    check(more.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    onEvent(AiStreamEvent.TextDelta(secondChunk))
                    secondDelivered.countDown()
                    check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    return full
                }finally{exited.countDown()}
            }
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,initialPrompt="Review a project",assistant=WorkspaceAiAssistant(context),
                preferences=prefs,conversationStore=store,replySource=transport)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText(firstChunk,substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Pause follow").performClick()
            compose.onNodeWithText("Reading earlier messages").assertIsDisplayed()
            more.countDown()
            // The reader intentionally stopped following. The tail may be outside the
            // visible lazy viewport, so wait for the real delayed wire callback, not
            // off-screen semantics that can change with screen size/density.
            compose.waitUntil(10_000){secondDelivered.count==0L}
            compose.waitForIdle()
            compose.onNodeWithText("Reading earlier messages").assertIsDisplayed()
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Jump to latest").performClick()
            compose.waitUntil(10_000){runCatching{compose.onNodeWithText("Latest actual marker.",substring=true).assertIsDisplayed()}.isSuccess}
            compose.onNodeWithText("Latest actual marker.",substring=true).assertIsDisplayed()
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Pause follow")
            // This is genuinely live: the fake transport has not returned its final body.
            assertEquals(1L,exited.count)
            assertTrue(store.listThreads(workspace).all{thread->
                store.loadMessages(thread.id).none{it.role==AiConversationRole.ASSISTANT}
            })
            finish.countDown()
            compose.waitUntil(10_000){store.listThreads(workspace).any{thread->
                store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT&&it.content==full}
            }}
            compose.waitUntil(10_000){exited.count==0L&&compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithContentDescription("Send message").assertExists()
        }finally{
            more.countDown();finish.countDown()
            // An assertion can fail while the provider or non-cancellable commit is active.
            // Release it, wait for the streaming state to settle, then dispose the screen
            // before deleting/closing its shared SQLite store. On a timeout, leave the
            // uniquely named fixture alone rather than racing an unfinished coroutine.
            val quiet=runCatching{
                compose.waitUntil(15_000){
                    (entered.count!=0L||exited.count==0L)&&
                        compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){
                store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()
            }
        }
    }

    @Test fun actualWireChunksAppearInsideReplyAndCodeCardsBeforeCompletion(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-live-card-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val showCode=java.util.concurrent.CountDownLatch(1)
        val moreCode=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val entered=java.util.concurrent.CountDownLatch(1)
        val exited=java.util.concurrent.CountDownLatch(1)
        val first="**Genuine streamed text.**"
        val opening="\n\n```bash\necho first_live_line"
        val second="\necho second_live_line"
        val closing="\n```"
        val full=first+opening+second+closing
        var shown by mutableStateOf(true)
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                entered.countDown()
                try{
                    onEvent(AiStreamEvent.TextDelta(first))
                    check(showCode.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    onEvent(AiStreamEvent.TextDelta(opening))
                    check(moreCode.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    onEvent(AiStreamEvent.TextDelta(second))
                    check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    onEvent(AiStreamEvent.TextDelta(closing))
                    return full
                }finally{exited.countDown()}
            }
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,initialPrompt="Show a code example",
                assistant=assistant,preferences=prefs,conversationStore=store,replySource=transport)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            val enclosedText=hasText("Genuine streamed text.") and hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){compose.onAllNodes(enclosedText,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNode(enclosedText,useUnmergedTree=true).assertIsDisplayed()
            compose.onNodeWithText("**Genuine streamed text.**").assertDoesNotExist()
            showCode.countDown()
            val liveCode=hasTestTag("chat-live-code-page") and hasAnyAncestor(hasTestTag("chat-code-card")) and
                hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){runCatching{
                compose.onNode(liveCode,useUnmergedTree=true).assertTextContains("echo first_live_line",substring=true).assertIsDisplayed()
            }.isSuccess}
            compose.onNodeWithContentDescription("Copy code").assertDoesNotExist()
            compose.onNodeWithText("Review command").assertDoesNotExist()
            moreCode.countDown()
            compose.waitUntil(10_000){runCatching{
                compose.onNode(liveCode,useUnmergedTree=true).assertTextContains("echo second_live_line",substring=true)
            }.isSuccess}
            assertEquals(1L,exited.count)
            assertTrue(store.listThreads(workspace).all{thread->
                store.loadMessages(thread.id).none{it.role==AiConversationRole.ASSISTANT}
            })
            finish.countDown()
            val finalCode=hasTestTag("chat-code-page") and hasAnyAncestor(hasTestTag("chat-code-card")) and
                hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){runCatching{
                compose.onNode(finalCode,useUnmergedTree=true).assertTextContains("echo first_live_line",substring=true)
                    .assertTextContains("echo second_live_line",substring=true)
            }.isSuccess}
            compose.onNodeWithTag("chat-live-code-page").assertDoesNotExist()
            compose.onNodeWithContentDescription("Copy code").assertExists()
            assertTrue(store.listThreads(workspace).any{thread->
                store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT&&it.content==full}
            })
        }finally{
            showCode.countDown();moreCode.countDown();finish.countDown()
            val quiet=runCatching{
                compose.waitUntil(15_000){
                    (entered.count!=0L||exited.count==0L)&&
                        compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){
                store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()
            }
        }
    }
}
