package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class TaskContextEfficiencyUiTest{
    @get:Rule val compose=createComposeRule()
    private data class Captured(val history:String,val prompt:String,val literal:Boolean)
    private val visible=mutableStateOf(true)
    private var mounted=false

    private fun mountChat(workspace:String,assistant:WorkspaceAiAssistant,store:AiConversationStore,prefs:SharedPreferences,
                          source:ChatReplySource,access:ChatAccess){
        mounted=true
        // A retained assistant is the production lifetime. Creating an SDK/
        // credential instance inside recomposition cancels the previous one.
        compose.setContent{AstraCodeTheme{if(visible.value){
            AiChatScreen(workspace,assistant=assistant,conversationStore=store,preferences=prefs,replySource=source,access=access)
        }}}
    }

    private fun awaitComposer(){
        compose.waitUntil(10_000){
            runCatching{
                compose.onNodeWithTag("ai-chat-composer").assertIsDisplayed().assertIsEnabled()
                compose.onNodeWithContentDescription("Send message").assertIsDisplayed()
            }.isSuccess
        }
    }

    private fun sendDraft(text:String){
        awaitComposer()
        compose.onNodeWithTag("ai-chat-composer").assertIsDisplayed().assertIsEnabled().performTextInput(text)
        compose.onNodeWithTag("ai-chat-composer").assertTextContains(text)
        compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun closeModelSelector(){
        compose.onNodeWithContentDescription("Close model selector").assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000){compose.onAllNodesWithContentDescription("Close model selector").fetchSemanticsNodes().isEmpty()}
        awaitComposer()
    }

    private fun disposeChat(){
        if(!mounted)return
        try{
            if(compose.onAllNodesWithContentDescription("Close model selector").fetchSemanticsNodes().isNotEmpty())
                closeModelSelector()
            // A failed assertion may interrupt a request. Use the real Stop
            // action first rather than ripping a live scope out of composition.
            if(compose.onAllNodesWithContentDescription("Stop response").fetchSemanticsNodes().isNotEmpty()){
                compose.onNodeWithContentDescription("Stop response").assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(5_000){compose.onAllNodesWithContentDescription("Stop response").fetchSemanticsNodes().isEmpty()}
            }
        }finally{
            compose.runOnIdle{visible.value=false}
            compose.waitForIdle()
            compose.onNodeWithTag("ai-chat-composer").assertDoesNotExist()
            mounted=false
        }
    }
    @Test fun realChatLiteralThenToolContinuationKeepsOnlyAuthorizedContextAndSharedRules(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="task-context-"+java.util.UUID.randomUUID()
        val other="task-context-foreign-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val current=store.createThread(workspace,"Invoice project")
        val foreign=store.createThread(other,"Foreign project")
        val ruleMemory=ProjectAiRuleMemory(context,workspace)
        val unrelatedRule=ProjectAiRuleMemory(context,other)
        val mandatory="MANDATORY INVOICE RULE: Preserve adapter boundaries"
        ruleMemory.save(ProjectAiRules(coding=mandatory,testing="Keep existing regression tests.",share=true))
        unrelatedRule.save(ProjectAiRules(coding="Foreign private rule must not be included",share=true))
        store.appendMessage(current.id,AiConversationRole.USER,"We are maintaining the invoice project.")
        store.appendMessage(foreign.id,AiConversationRole.USER,"Foreign conversation private marker")
        prefs.edit().putString("active_ai_thread_"+workspace,current.id).putString("chat_route","openai").putString("model_openai","fixture-model")
            .putStringSet("chat-tools-"+workspace,setOf(ChatTool.READ.name,ChatTool.RECALL.name)).commit()
        ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
        val captured=CopyOnWriteArrayList<Captured>()
        val normalCalls=AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,media:List<ChatMedia>,
                cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                captured+=Captured(history,prompt,literalOnly)
                val reply=if(literalOnly)"Hi fixture." else if(normalCalls.incrementAndGet()==1)
                    """ASTRA_TOOL {"name":"READ","input":"Invoice.kt"}""" else "Reviewed invoice source."
                onEvent(AiStreamEvent.TextDelta(reply));return reply
            }
        }
        val assistant=WorkspaceAiAssistant(context)
        try{
            mountChat(workspace,assistant,store,prefs,source,
                ChatAccess("Invoice.kt","project",{call->require(call.tool==ChatTool.READ); "class InvoiceService"},{}))
            compose.waitUntil(10000){compose.onAllNodesWithText("We are maintaining the invoice project.").fetchSemanticsNodes().isNotEmpty()}
            sendDraft("Hi")
            compose.waitUntil(15000){store.loadMessages(current.id).any{it.content=="Hi fixture."}}
            awaitComposer()
            assertEquals(Captured("","Hi",true),captured.single())
            val task="Review invoice source without altering anything"
            sendDraft(task)
            compose.waitUntil(15000){store.loadMessages(current.id).any{it.content=="Reviewed invoice source."}}
            awaitComposer()
            assertEquals(3,captured.size)
            captured.drop(1).forEach{
                assertFalse(it.literal)
                assertTrue(it.history.contains(mandatory))
                assertTrue(it.prompt.contains(task))
                assertFalse(it.history.contains("Foreign private rule"))
                assertFalse(it.history.contains("Foreign conversation"))
            }
            assertTrue(captured.last().prompt.contains("class InvoiceService"))
        }finally{
            disposeChat()
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.listThreads(other).forEach{store.deleteThread(it.id)}
            ruleMemory.save(ProjectAiRules());unrelatedRule.save(ProjectAiRules())
            store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun realChatPagesPreviousSourceWithoutReReadingIt(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="task-result-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Exact previous result")
        store.appendMessage(thread.id,AiConversationRole.USER,"Existing exact-result conversation")
        val mandatory="Preserve the existing public interface."
        val rules=ProjectAiRuleMemory(context,workspace)
        rules.save(ProjectAiRules(coding=mandatory,share=true))
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id)
            .putString("chat_route","openai").putString("model_openai","fixture-model")
            .putStringSet("chat-tools-"+workspace,setOf(ChatTool.READ.name,ChatTool.RECALL.name)).commit()
        ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
        val captured=CopyOnWriteArrayList<Captured>()
        val reads=AtomicInteger()
        val marker="private exact saved result excerpt"
        val raw="class FileSource\n"+"ordinary line\n".repeat(450)+marker+"\n"+"another line\n".repeat(1500)
        val offset=raw.indexOf(marker)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,media:List<ChatMedia>,
                cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                captured+=Captured(history,prompt,literalOnly)
                val reply=when(captured.size){
                    1->"""ASTRA_TOOL {"name":"READ","input":"Fixture.kt"}"""
                    2->"""ASTRA_TOOL {"name":"RECALL","input":"#step1@$offset"}"""
                    else->"Reviewed retained source."
                }
                onEvent(AiStreamEvent.TextDelta(reply));return reply
            }
        }
        val assistant=WorkspaceAiAssistant(context)
        try{
            mountChat(workspace,assistant,store,prefs,source,
                ChatAccess("Fixture.kt","project",{call->require(call.tool==ChatTool.READ);reads.incrementAndGet();raw},{}))
            compose.waitUntil(10000){compose.onAllNodesWithText("Existing exact-result conversation").fetchSemanticsNodes().isNotEmpty()}
            val task="Review the existing source without changing it"
            sendDraft(task)
            compose.waitUntil(15000){store.loadMessages(thread.id).any{it.content=="Reviewed retained source."}}
            awaitComposer()
            assertEquals(1,reads.get());assertEquals(3,captured.size)
            assertFalse(captured[1].prompt.contains(marker))
            assertTrue(captured[1].prompt.contains("#step1@0"))
            assertTrue(captured[2].prompt.contains(marker))
            assertTrue(captured[2].prompt.contains("bytes [$offset,"))
            assertTrue(captured[2].history.contains(mandatory))
            assertTrue(captured[2].prompt.contains(task))
            assertFalse(store.loadMessages(thread.id).any{it.content.contains(marker)})
        }finally{
            disposeChat()
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            rules.save(ProjectAiRules());store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun changedCustomEndpointBlocksBeforeProviderOrHistoryAndPreservesDraft()=assertCustomEndpointBlocked(true)
    @Test fun oldUnreviewedCustomEndpointIsBlockedBeforeProviderOrHistory()=assertCustomEndpointBlocked(false)
    @Test fun approvedCustomRouteWithMissingCredentialBindingIsBlockedBeforeHistory()=assertCustomEndpointBlocked(false,credentialOnly=true)
    private fun assertCustomEndpointBlocked(changeReviewed:Boolean,credentialOnly:Boolean=false){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="stale-endpoint-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Reviewed original destination")
        store.appendMessage(thread.id,AiConversationRole.USER,"Private existing chat marker")
        val provider=AiProvider.OPENAI_COMPATIBLE
        val base=if(credentialOnly)"https://ctx-"+java.util.UUID.randomUUID().toString().take(10)+".example.com/v1" else "https://api.example.com/v1"
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id)
            .putString("base_url_"+provider.id,base).commit()
        if(changeReviewed||credentialOnly){
            ChatRoute(provider,"fixture-model").withReviewedEndpoint(prefs).persist(prefs,thread.id)
            if(changeReviewed)prefs.edit().putString("base_url_"+provider.id,"https://new.example.com/v1").commit()
        }else{
            prefs.edit().putString("chat_route",provider.id).putString("model_"+provider.id,"fixture-model")
                .putString("chat_route_"+thread.id,provider.id).putString("chat_model_"+thread.id,"fixture-model").commit()
        }
        val providerTouches=AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider):Boolean{providerTouches.incrementAndGet();return true}
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,media:List<ChatMedia>,
                cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                providerTouches.incrementAndGet();error("Stale endpoint must not receive a request")
            }
        }
        val assistant=WorkspaceAiAssistant(context)
        try{
            val restored=ChatRoute.read(prefs,thread.id)
            assertEquals(!credentialOnly,chatRouteEndpointReviewRequired(prefs,thread.id,restored))
            if(credentialOnly)assertFalse(assistant.hasApiKeyForEndpoint(provider,base))
            mountChat(workspace,assistant,store,prefs,source,ChatAccess(null,"project",{error("No tool authorized")},{}))
            compose.waitUntil(10000){compose.onAllNodesWithText("Private existing chat marker").fetchSemanticsNodes().isNotEmpty()}
            val task="Private draft not yet approved for changed provider"
            sendDraft(task)
            compose.waitUntil(10000){compose.onAllNodesWithContentDescription("Close model selector").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(0,providerTouches.get())
            assertEquals(1,store.loadMessages(thread.id).size)
            assertEquals("Private existing chat marker",store.loadMessages(thread.id).single().content)
            closeModelSelector()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains(task)
            assertNull(store.loadMessages(thread.id).firstOrNull{it.content==task})
        }finally{
            disposeChat()
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun savedCredentialAsModelBlocksBeforeAnyChatProviderOrMessageMetadata(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="credential-model-fixture-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Existing conversation")
        store.appendMessage(thread.id,AiConversationRole.USER,"Existing message marker")
        val assistant=WorkspaceAiAssistant(context)
        val key="arbitrary-fixture-model-key-"+"Z".repeat(24)
        val providerTouches=AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider):Boolean{providerTouches.incrementAndGet();return true}
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,media:List<ChatMedia>,
                cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                providerTouches.incrementAndGet();error("Credential-like model must never dispatch")
            }
        }
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.saveApiKey(AiProvider.OPENAI,key)
            // Simulate an earlier invalid saved route, not a newly approved model selection.
            prefs.edit().putString("active_ai_thread_"+workspace,thread.id).putString("chat_route","openai")
                .putString("model_openai",key).putString("chat_route_"+thread.id,"openai").putString("chat_model_"+thread.id,key).commit()
            mountChat(workspace,assistant,store,prefs,source,ChatAccess(null,"project",{error("No tool authorized")},{}))
            compose.waitUntil(10000){compose.onAllNodesWithText("Existing message marker").fetchSemanticsNodes().isNotEmpty()}
            val draft="Fixture message not sent"
            sendDraft(draft)
            compose.waitUntil(10000){compose.onAllNodesWithContentDescription("Close model selector").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(0,providerTouches.get())
            assertEquals(1,store.loadMessages(thread.id).size)
            assertEquals("Existing message marker",store.loadMessages(thread.id).single().content)
            assertFalse(store.loadMessages(thread.id).any{it.modelId==key})
            compose.onAllNodesWithText(key,substring=true).assertCountEquals(0)
            closeModelSelector()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains(draft)
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            disposeChat()
            assistant.removeApiKey(AiProvider.OPENAI);AstraOfflineNetwork.setOffline(context,false)
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.close();prefs.edit().clear().commit()
        }
    }
}
