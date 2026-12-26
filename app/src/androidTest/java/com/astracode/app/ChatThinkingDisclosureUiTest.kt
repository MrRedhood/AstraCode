package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ChatThinkingDisclosureUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun providerPublicReasoningExpandsDuringOneLiveReplyAndReopensFromSavedHistory(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="public-reasoning-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val store=AiConversationStore(context)
        val calls=AtomicInteger(0)
        val finish=CountDownLatch(1)
        var mounted by mutableStateOf(true)
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet()
                onEvent(AiStreamEvent.PublicReasoning("Checked a layout",PublicReasoningSource.ProviderSummary,false))
                check(finish.await(25,TimeUnit.SECONDS))
                onEvent(AiStreamEvent.PublicReasoning("Checked a layout and spacing.",PublicReasoningSource.ProviderSummary,true))
                onEvent(AiStreamEvent.TextDelta("Final independent answer."))
                return "Final independent answer."
            }
        }
        fun toggle(){
            val item=compose.onNodeWithTag("chat-thinking-expand")
            if(!runCatching{item.assertIsDisplayed()}.isSuccess)item.performScrollTo()
            item.assertIsDisplayed().performClick()
        }
        try{
            compose.setContent{AstraCodeTheme{if(mounted)AiChatScreen(workspace,initialPrompt="Explain the layout",
                assistant=WorkspaceAiAssistant(context),preferences=prefs,conversationStore=store,replySource=transport)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-thinking-expand").fetchSemanticsNodes().isNotEmpty()}
            compose.onAllNodesWithTag("assistant-reply-card").assertCountEquals(1)
            compose.onNodeWithTag("chat-thinking-part-0").assertDoesNotExist()
            toggle()
            compose.onNodeWithText("Checked a layout").assertExists()
            compose.onNodeWithText("Provider summary").assertExists()
            compose.onNodeWithText("Final independent answer.").assertDoesNotExist()
            toggle()
            compose.onNodeWithTag("chat-thinking-part-0").assertDoesNotExist()
            finish.countDown()
            compose.waitUntil(10_000){store.listThreads(workspace).firstOrNull()?.let{store.loadMessages(it.id).size==2}==true}
            val thread=store.listThreads(workspace).single()
            val rows=store.loadMessages(thread.id)
            assertEquals("Final independent answer.",rows.last().content)
            val reasoning=rows.last().activity.filter(::isPublicReasoningReceipt)
            assertEquals(listOf("Checked a layout and spacing."),reasoning.map{it.detail})
            assertFalse(store.buildHistoryContext(thread.id).contains("Checked a layout"))
            compose.waitUntil(10_000){
                compose.onAllNodesWithText("Final independent answer.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithTag("assistant-reply-card").assertCountEquals(1)
            assertEquals(1,calls.get())

            // Reopen the real encrypted local conversation, not a copied UI fixture.
            compose.runOnIdle{mounted=false}
            compose.waitForIdle()
            compose.runOnIdle{mounted=true}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-thinking-expand").fetchSemanticsNodes().isNotEmpty()}
            compose.onAllNodesWithTag("assistant-reply-card").assertCountEquals(1)
            if(compose.onAllNodesWithTag("chat-thinking-part-0").fetchSemanticsNodes().isEmpty())toggle()
            compose.onNodeWithText("Checked a layout and spacing.").assertExists()
            compose.onNodeWithText("Final independent answer.").assertExists()
            assertEquals(1,calls.get())
        }finally{
            finish.countDown()
            val quiet=runCatching{
                compose.waitUntil(15_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{mounted=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){
                store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()
            }
        }
    }

    @Test fun optionalThinkingShowsOnlyPublicExplanationAndSendsOneRequest(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="public-approach-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        prefs.edit().putString("chat_route","openai").putString("model_openai","gpt-4.1").commit()
        val store=AiConversationStore(context)
        val calls=AtomicInteger(0)
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet()
                check(!literalOnly&&prompt.contains("ASTRA_APPROACH"))
                val result="Final concise answer.\n"+"""ASTRA_APPROACH {"summary":"Verified the assumptions."}"""
                onEvent(AiStreamEvent.TextDelta(result))
                return result
            }
        }
        var mounted by mutableStateOf(true)
        try{
            compose.setContent {
                val physical=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(physical*.8f,1f)){
                    AstraCodeTheme{Box(Modifier.width(390.dp).fillMaxHeight()){
                        if(mounted)AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),preferences=prefs,
                            conversationStore=store,replySource=transport)
                    }}
                }
            }
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("chat-composer-thinking").assertIsEnabled().assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-composer-thinking").performSemanticsAction(SemanticsActions.OnClick)
            compose.onNodeWithTag("chat-composer-thinking").assertIsOn()
            compose.onNodeWithTag("ai-chat-composer").performTextReplacement("Explain the layout")
            compose.onNodeWithContentDescription("Send message").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(10_000){
                compose.onAllNodesWithTag("chat-thinking-expand").fetchSemanticsNodes().isNotEmpty()
            }
            val thread=store.listThreads(workspace).single()
            val messages=store.loadMessages(thread.id)
            assertEquals(2,messages.size)
            assertEquals("Final concise answer.",messages.last().content)
            val reasoning=messages.last().activity.single(::isPublicReasoningReceipt)
            assertEquals("Model explanation",reasoning.operationLabel)
            assertEquals("Verified the assumptions.",reasoning.detail)
            assertFalse(store.buildHistoryContext(thread.id).contains("Verified the assumptions."))
            compose.onNodeWithTag("chat-thinking-expand").performScrollTo().performClick()
            compose.onNodeWithText("Verified the assumptions.").assertExists()
            compose.onAllNodesWithTag("assistant-reply-card").assertCountEquals(1)
            assertEquals(1,calls.get())
        }finally{
            // Never close an active store or delete a live thread when a
            // failing assertion leaves the fake provider operation in flight.
            val quiet=runCatching {
                compose.waitUntil(15_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{mounted=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){
                store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()
            }
        }
    }

    @Test fun appNotesAreNotMisrepresentedAsModelThinking(){
        compose.setContent{AstraCodeTheme{
            ChatThinkingDisclosure(listOf(MessageActivity(ActivityKind.SUMMARY,"Unsafe files withheld locally.")))
        }}
        compose.onNodeWithTag("chat-thinking-disclosure").assertDoesNotExist()
    }
}
