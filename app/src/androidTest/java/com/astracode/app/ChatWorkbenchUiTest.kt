package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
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
            val contextButton=compose.onNodeWithTag("chat-draft-scope").assertIsDisplayed().assertHasClickAction()
            val contextBounds=contextButton.getUnclippedBoundsInRoot()
            val actionsBounds=compose.onNodeWithTag("chat-composer-actions-scroll").getUnclippedBoundsInRoot()
            val overflow=compose.onNodeWithTag("chat-composer-menu").assertIsDisplayed().assertHasClickAction()
            val overflowBounds=overflow.getUnclippedBoundsInRoot()
            assertTrue("Context and Actions are full independent targets outside primary controls",
                contextBounds.right-contextBounds.left>=48.dp && contextBounds.bottom-contextBounds.top>=48.dp &&
                    overflowBounds.right-overflowBounds.left>=48.dp && overflowBounds.bottom-overflowBounds.top>=48.dp &&
                    contextBounds.right<=actionsBounds.left+1.dp && actionsBounds.right<=overflowBounds.left+1.dp)
            contextButton.performClick()
            compose.onNodeWithTag("chat-draft-scope-details").assertIsDisplayed()
                .assertTextContains("Prompt only",substring=true)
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
        val startText=java.util.concurrent.CountDownLatch(1)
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
                    onEvent(AiStreamEvent.Status("Connecting to fixture"))
                    check(startText.await(25,java.util.concurrent.TimeUnit.SECONDS))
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
            compose.setContent{AstraCodeTheme{
                CompositionLocalProvider(LocalAstraMotionAllowed provides true){
                    if(shown)AiChatScreen(workspace,initialPrompt="Show a code example",
                        assistant=assistant,preferences=prefs,conversationStore=store,replySource=transport)
                }
            }}
            compose.onNodeWithContentDescription("Send message").performClick()
            val inline=hasTestTag("streaming-status") and hasAnyAncestor(hasTestTag("assistant-reply-card")) and
                hasAnyAncestor(hasTestTag("chat-message-list"))
            val animation=hasTestTag("chat-inline-activity-animation") and hasAnyAncestor(inline)
            compose.waitUntil(10_000){entered.count==0L&&runCatching{
                compose.onNode(animation,useUnmergedTree=true).assertIsDisplayed()
            }.isSuccess}
            compose.onAllNodesWithTag("streaming-status",useUnmergedTree=true).assertCountEquals(1)
            compose.onNode(animation,useUnmergedTree=true).assert(hasContentDescription("Preparing response"))
            val activeCardId=compose.onNodeWithTag("assistant-reply-card",useUnmergedTree=true).fetchSemanticsNode().id
            assertTrue(store.listThreads(workspace).all{thread->
                store.loadMessages(thread.id).none{it.role==AiConversationRole.ASSISTANT}
            })
            startText.countDown()
            val enclosedText=hasText("Genuine streamed text.") and hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){compose.onAllNodes(enclosedText,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNode(enclosedText,useUnmergedTree=true).assertIsDisplayed()
            compose.onNodeWithText("**Genuine streamed text.**").assertDoesNotExist()
            compose.onNode(inline,useUnmergedTree=true).assertExists()
            compose.onAllNodesWithTag("streaming-status",useUnmergedTree=true).assertCountEquals(1)
            assertEquals(activeCardId,compose.onNodeWithTag("assistant-reply-card",useUnmergedTree=true).fetchSemanticsNode().id)
            compose.onNode(animation,useUnmergedTree=true).assert(hasContentDescription("Replying…"))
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
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            compose.onAllNodes(enclosedText,useUnmergedTree=true).assertCountEquals(1)
            assertEquals(listOf(full),store.listThreads(workspace).flatMap{thread->
                store.loadMessages(thread.id).filter{it.role==AiConversationRole.ASSISTANT}.map{it.content}
            })
        }finally{
            startText.countDown();showCode.countDown();moreCode.countDown();finish.countDown()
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

    @Test fun cancellingInlineActivityKeepsOnlyObservedToolResults(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-inline-stop-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val finishTool=java.util.concurrent.CountDownLatch(1)
        val unblock=java.util.concurrent.CountDownLatch(1)
        val entered=java.util.concurrent.CountDownLatch(1)
        val exited=java.util.concurrent.CountDownLatch(1)
        val lateCallbackCancelled=java.util.concurrent.atomic.AtomicBoolean()
        val originalDraft="  Read Main.kt  "
        val drafts=ChatDrafts(initial=originalDraft)
        var shown by mutableStateOf(true)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                entered.countDown()
                try{
                    onEvent(AiStreamEvent.ToolStarted("read_workspace_file"))
                    check(finishTool.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    onEvent(AiStreamEvent.ToolFinished("read_workspace_file",false,"Main.kt",17))
                    onEvent(AiStreamEvent.Usage(AiTokenUsage(inputTokens=19,outputTokens=3)))
                    check(unblock.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    // A callback after Stop must observe cancellation and cannot persist
                    // a completed reply even if the underlying transport was still blocked.
                    try{
                        onEvent(AiStreamEvent.TextDelta("Not a verified answer."))
                    }catch(cancelled:kotlinx.coroutines.CancellationException){
                        lateCallbackCancelled.set(true)
                        throw cancelled
                    }
                    return "Not a verified answer."
                }finally{exited.countDown()}
            }
        }
        try{
            compose.setContent{AstraCodeTheme{
                CompositionLocalProvider(LocalAstraMotionAllowed provides true){
                    if(shown)AiChatScreen(workspace,assistant=assistant,
                        preferences=prefs,conversationStore=store,replySource=source,draftStore=drafts)
                }
            }}
            compose.onNodeWithContentDescription("Send message").performClick()
            val inline=hasTestTag("streaming-status") and hasAnyAncestor(hasTestTag("assistant-reply-card")) and
                hasAnyAncestor(hasTestTag("chat-message-list"))
            val using=hasText("Using read_workspace_file") and hasAnyAncestor(inline)
            compose.waitUntil(10_000){compose.onAllNodes(using,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("live-work-timeline").assertDoesNotExist()
            finishTool.countDown()
            val timeline=hasTestTag("live-work-timeline") and hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){compose.onAllNodes(timeline,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNode(timeline,useUnmergedTree=true).performClick()
            compose.onNodeWithTag("chat-tool-action-0").performClick()
            compose.onNodeWithText("read_workspace_file · Failed").assertExists()
            compose.onNodeWithText("Duration · 17 ms",substring=true).assertExists()
            compose.waitForIdle()
            // Invoke the actual enabled, visible button action and verify Stop reached the
            // request before releasing the blocked transport. A touch injection alone can
            // return while the scrolling timeline is still relaying its last layout update.
            compose.onNodeWithContentDescription("Stop response").assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.runOnIdle{assertTrue("Stop must cancel the assistant transport",assistant.isCancellationRequested())}
            val deadline=android.os.SystemClock.elapsedRealtime()+15_000L
            unblock.countDown()
            assertTrue("Cancelled transport must exit",exited.await(
                (deadline-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1L),java.util.concurrent.TimeUnit.MILLISECONDS))
            assertTrue("The late callback must observe actual coroutine cancellation",lateCallbackCancelled.get())
            try{
                compose.waitUntil((deadline-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1L)){
                    compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                        compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()
                }
            }catch(failure:Throwable){
                // Keep the same deadline, but distinguish a durable-receipt failure
                // from stale activity/composer semantics if an emulator recurs.
                val rows=runCatching{store.listThreads(workspace).flatMap{store.loadMessages(it.id)}}.getOrDefault(emptyList())
                val receipt=rows.singleOrNull{it.role==AiConversationRole.ASSISTANT&&it.content==INTERRUPTED_USAGE_NOTICE}
                val statusNodes=runCatching{compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().size}.getOrDefault(-1)
                val sendNodes=runCatching{compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().size}.getOrDefault(-1)
                val view=runCatching{AiSecretRedactor.redact(compose.onRoot().printToString()).content.take(5000)}
                    .getOrDefault("Chat semantics unavailable")
                throw AssertionError("Stop acknowledged and cancelled transport exited; storedRows=${rows.size}, "+
                    "interrupted=${receipt!=null}, input=${receipt?.inputTokens}, output=${receipt?.outputTokens}, "+
                    "statusNodes=$statusNodes, sendNodes=$sendNodes\n$view",failure)
            }
            compose.onNodeWithTag("chat-inline-activity-animation").assertDoesNotExist()
            compose.onNodeWithContentDescription("Response received").assertDoesNotExist()
            val interrupted=store.listThreads(workspace).flatMap{store.loadMessages(it.id)}.filter{
                it.role==AiConversationRole.ASSISTANT&&it.content==INTERRUPTED_USAGE_NOTICE
            }
            assertEquals(1,interrupted.size)
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            val receipt=interrupted.single()
            assertEquals(1,receipt.activity.count{it.detail=="Main.kt"&&!it.succeeded})
            assertEquals(19L,receipt.inputTokens)
            assertEquals(3L,receipt.outputTokens)
            compose.onNodeWithTag("ai-chat-composer").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText,AnnotatedString(originalDraft)))
            compose.runOnIdle{assertEquals("Stop restores exact editable text",originalDraft,drafts.text.value)}
            assertTrue(store.listThreads(workspace).all{thread->store.loadMessages(thread.id).none{
                it.content=="Not a verified answer."
            }})
        }finally{
            finishTool.countDown();unblock.countDown()
            val quiet=runCatching{
                compose.waitUntil(15_000){(entered.count!=0L||exited.count==0L)&&
                    compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                    compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()}
                compose.waitForIdle()
            }.isSuccess
            // Never explicitly dispose the active chat or close its SQLite store
            // while an operation is still publishing its interrupted receipt.
            if(quiet){
                val disposed=runCatching{
                    compose.runOnIdle{shown=false}
                    compose.waitForIdle()
                    compose.onNodeWithTag("chat-message-list").assertDoesNotExist()
                }.isSuccess
                if(disposed){store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                    store.close();prefs.edit().clear().commit()}
            }
        }
    }

    @Test fun failedResponseClearsInlineAnimationAndKeepsTheDraft(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-inline-fail-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val fail=java.util.concurrent.CountDownLatch(1)
        val entered=java.util.concurrent.CountDownLatch(1)
        val exited=java.util.concurrent.CountDownLatch(1)
        var shown by mutableStateOf(true)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                entered.countDown()
                try{
                    onEvent(AiStreamEvent.Status("Connecting to fixture"))
                    check(fail.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    throw java.io.IOException("Fixture connection failed")
                }finally{exited.countDown()}
            }
        }
        try{
            compose.setContent{AstraCodeTheme{
                // Exercise reduced-motion behavior at the same transcript position.
                CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                    if(shown)AiChatScreen(workspace,initialPrompt="Please explain this",assistant=assistant,
                        preferences=prefs,conversationStore=store,replySource=source)
                }
            }}
            compose.onNodeWithContentDescription("Send message").performClick()
            val inline=hasTestTag("streaming-status") and hasAnyAncestor(hasTestTag("assistant-reply-card"))
            compose.waitUntil(10_000){entered.count==0L&&
                compose.onAllNodes(inline,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNode(hasText("Preparing response") and hasAnyAncestor(inline),useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("chat-inline-activity-animation").assertDoesNotExist()
            fail.countDown()
            compose.waitUntil(15_000){exited.count==0L&&
                compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                compose.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Please explain this")
            compose.onNodeWithText("Fixture connection failed").assertExists()
            compose.onNodeWithTag("chat-inline-activity-animation").assertDoesNotExist()
            compose.onNodeWithContentDescription("Response received").assertDoesNotExist()
        }finally{
            fail.countDown()
            val quiet=runCatching{
                compose.waitUntil(15_000){(entered.count!=0L||exited.count==0L)&&
                    compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()}
        }
    }

    @Test fun localReplyCommitCannotBeStoppedOrRestoreAnAlreadyAnsweredDraft(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-commit-stop-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val returnReply=java.util.concurrent.CountDownLatch(1)
        val entered=java.util.concurrent.CountDownLatch(1)
        val exited=java.util.concurrent.CountDownLatch(1)
        val lockHeld=java.util.concurrent.CountDownLatch(1)
        val releaseDatabase=java.util.concurrent.CountDownLatch(1)
        val lockError=java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val prompt="Explain the local example"
        val answer="Returned answer, saved once."
        var shown by mutableStateOf(true)
        val source=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                entered.countDown()
                try{
                    onEvent(AiStreamEvent.TextDelta(answer))
                    check(returnReply.await(25,java.util.concurrent.TimeUnit.SECONDS))
                    return answer
                }finally{exited.countDown()}
            }
        }
        // Hold a real SQLite writer transaction only after the user message has been
        // saved. The returned assistant reply must wait for the local write lock.
        val writer=Thread {
            try{
                val db=store.writableDatabase
                db.beginTransactionNonExclusive()
                try{
                    lockHeld.countDown()
                    check(releaseDatabase.await(25,java.util.concurrent.TimeUnit.SECONDS))
                }finally{db.endTransaction()}
            }catch(error:Throwable){lockError.set(error)}
            finally{lockHeld.countDown()}
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,initialPrompt=prompt,
                assistant=assistant,preferences=prefs,conversationStore=store,replySource=source)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(10_000){entered.count==0L&&
                compose.onAllNodesWithText(answer).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("Stop response").assertIsEnabled()
            writer.start()
            assertTrue(lockHeld.await(5,java.util.concurrent.TimeUnit.SECONDS))
            assertNull(lockError.get())
            returnReply.countDown()
            compose.waitUntil(10_000){exited.count==0L&&
                compose.onAllNodesWithText("Saving response…").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("Stop response").assertDoesNotExist()
            compose.onNodeWithContentDescription("Send message").assertIsNotEnabled()
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            compose.onAllNodesWithText(answer).assertCountEquals(1)
            releaseDatabase.countDown()
            writer.join(5_000)
            assertFalse(writer.isAlive)
            assertNull(lockError.get())
            compose.waitUntil(15_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                compose.onAllNodesWithContentDescription("Response received").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai-chat-composer").assert(!hasText(prompt,substring=true))
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            compose.onAllNodesWithText(answer).assertCountEquals(1)
            assertEquals(listOf(prompt,answer),store.listThreads(workspace).single().let{thread->
                store.loadMessages(thread.id).map{it.content}
            })
            compose.onNodeWithText(INTERRUPTED_USAGE_NOTICE).assertDoesNotExist()
        }finally{
            returnReply.countDown();releaseDatabase.countDown()
            if(writer.isAlive)writer.join(5_000)
            val quiet=runCatching{
                compose.waitUntil(15_000){(entered.count!=0L||exited.count==0L)&&
                    compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed&&!writer.isAlive){store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()}
        }
    }
    @Test fun toolContinuationPublishesOneReplyAndReopensWithoutDuplicatingIt(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-one-reply-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture")
            .putStringSet("chat-tools-"+workspace,setOf(ChatTool.READ.name)).commit()
        ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val reads=java.util.concurrent.atomic.AtomicInteger()
        val finalStarted=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val finalExited=java.util.concurrent.CountDownLatch(1)
        val prompt="Inspect Main.kt and report the contents."
        val phrase="Read complete."
        val answer="$phrase $phrase" // Real repetition must not be discarded.
        val access=ChatAccess("Main.kt","project",{call->
            check(call.tool==ChatTool.READ&&call.input=="Main.kt")
            reads.incrementAndGet();"class Main"
        },{})
        var shown by mutableStateOf(true)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String =
                when(calls.incrementAndGet()){
                    1->"""ASTRA_TOOL {"name":"READ","input":"Main.kt"}""".also{
                        check(!literalOnly);onEvent(AiStreamEvent.TextDelta(it))
                    }
                    2->try{
                        check(reads.get()==1)
                        onEvent(AiStreamEvent.TextDelta(phrase))
                        finalStarted.countDown()
                        check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS))
                        onEvent(AiStreamEvent.TextDelta(" "+phrase))
                        answer
                    }finally{finalExited.countDown()}
                    else->error("Unexpected additional model request")
                }
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,initialPrompt=prompt,assistant=assistant,
                access=access,preferences=prefs,conversationStore=store,replySource=source)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(15_000){finalStarted.count==0L&&
                compose.onAllNodesWithText(phrase).fetchSemanticsNodes().size==1}
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            assertEquals(2,calls.get());assertEquals(1,reads.get())
            val thread=store.listThreads(workspace).single()
            assertEquals(listOf(prompt),store.loadMessages(thread.id).map{it.content})
            finish.countDown()
            compose.waitUntil(15_000){finalExited.count==0L&&
                compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()&&
                compose.onAllNodesWithText(answer).fetchSemanticsNodes().size==1}
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            compose.onAllNodesWithText(answer).assertCountEquals(1)
            assertEquals(listOf(prompt,answer),store.loadMessages(thread.id).map{it.content})
            // The actual re-created Chat screen must restore just the one database
            // message without issuing a new provider request or replaying tool rounds.
            compose.runOnIdle{shown=false};compose.waitForIdle()
            compose.runOnIdle{shown=true}
            compose.waitUntil(15_000){compose.onAllNodesWithText(answer).fetchSemanticsNodes().size==1}
            compose.onAllNodesWithTag("assistant-reply-card",useUnmergedTree=true).assertCountEquals(1)
            assertEquals(listOf(prompt,answer),store.loadMessages(thread.id).map{it.content})
            assertEquals(2,calls.get());assertEquals(1,reads.get())
        }finally{
            finish.countDown()
            val quiet=runCatching{
                compose.waitUntil(15_000){(calls.get()<2||finalExited.count==0L)&&
                    compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()}
        }
    }

}
