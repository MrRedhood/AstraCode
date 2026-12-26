package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ChatThinkingUiTest {
    @get:Rule val compose=createComposeRule()

    private data class Wire(val model:String,val history:String,val prompt:String,val literal:Boolean)

    private fun visible(node:SemanticsNodeInteraction):SemanticsNodeInteraction{
        if(!runCatching{node.assertIsDisplayed()}.isSuccess)node.performScrollTo()
        return node.assertIsDisplayed()
    }

    private fun selectModel(model:String){
        // Wait for the actual tile to become visible after submission dismisses
        // the IME, not only for its semantics to be enabled.
        compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("chat-active-model")
            .assertIsDisplayed().assertIsEnabled()}.isSuccess}
        compose.onNodeWithTag("chat-active-model").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        visible(compose.onNodeWithTag("ai-manual-model-toggle")).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        visible(compose.onNodeWithTag("ai-manual-model-input")).performTextReplacement(model)
        visible(compose.onNodeWithText("Use")).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(15_000){
            compose.onAllNodesWithTag("model-picker-models-screen").fetchSemanticsNodes().isEmpty()&&
                runCatching{compose.onNodeWithTag("chat-active-model").assertTextContains(model,substring=true)}.isSuccess
        }
    }

    @Test fun thinkingToggleIsExplicitRouteScopedAndAddsGuidanceOnlyOnce(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-thinking-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        val ordinary=ChatRoute(AiProvider.OPENAI,"gpt-4.1")
        val native=ChatRoute(AiProvider.OPENAI,"o3")
        val ordinaryKey=chatThinkingPreferenceKey(ordinary,"")
        prefs.edit().putString("chat_route","openai").putString("model_openai",ordinary.model)
            .putStringSet("chat-tools-"+workspace,setOf(ChatTool.READ.name)).commit()
        ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
        val captured=CopyOnWriteArrayList<Wire>()
        val reads=AtomicInteger()
        val access=ChatAccess("Main.kt","project",{call->
            check(call.tool==ChatTool.READ&&call.input=="Main.kt")
            reads.incrementAndGet();"class Main"
        },{})
        var shown by mutableStateOf(true)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                captured+=Wire(model,history,prompt,literalOnly)
                val reply=when(captured.size){
                    1->"First reply."
                    2->"Guided reply."
                    3->"Native reply."
                    4->"""ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""
                    5->"Read verified."
                    6->"Last reply."
                    else->error("Unexpected extra provider request")
                }
                onEvent(AiStreamEvent.TextDelta(reply));return reply
            }
        }

        fun thinkingReady(){
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("chat-composer-thinking")
                .assertIsDisplayed().assertIsEnabled()}.isSuccess}
        }
        fun send(text:String,reply:String){
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertIsEnabled()}.isSuccess}
            // Explicitly focus the real input before sending, including on
            // phones where text entry opens/pans for the software keyboard.
            compose.onNodeWithTag("ai-chat-composer").performClick().performTextReplacement(text)
            compose.onNodeWithContentDescription("Send message").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(15_000){
                store.listThreads(workspace).any{thread->store.loadMessages(thread.id).any{it.content==reply}}&&
                    runCatching{compose.onNodeWithTag("ai-chat-composer").assertIsEnabled()}.isSuccess
            }
        }
        try{
            compose.setContent{
                val physical=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(physical*.8f,1f)){
                    AstraCodeTheme{
                        // Regular phone-sized viewport with an actual visible
                        // Thinking control, independent of emulator density.
                        Box(Modifier.width(390.dp).fillMaxHeight()){
                            if(shown)AiChatScreen(workspace,assistant=assistant,access=access,
                                preferences=prefs,conversationStore=store,replySource=source)
                        }
                    }
                }
            }
            thinkingReady()
            assertFalse(prefs.getBoolean(ordinaryKey,false))
            compose.onNodeWithTag("chat-composer-thinking").assertIsOff()
            send("Hi","First reply.")
            assertEquals(Wire(ordinary.model,"","Hi",true),captured.single())

            compose.onNodeWithTag("chat-composer-thinking").assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle{assertTrue(prefs.getBoolean(ordinaryKey,false))}
            compose.onNodeWithTag("chat-composer-thinking").assertIsOn()
            send("Hello","Guided reply.")
            assertEquals(Wire(ordinary.model,"",withChatThinkingGuidance("Hello",true),false),captured[1])

            selectModel(native.model)
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithTag("chat-composer-thinking").assertIsNotEnabled()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,ChatThinkingAvailability.NATIVE.explanation))
                    .assertIsOff()
            }.isSuccess}
            assertFalse(prefs.getBoolean(chatThinkingPreferenceKey(native,""),false))
            send("Hey","Native reply.")
            assertEquals(Wire(native.model,"","Hey",true),captured[2])

            selectModel(ordinary.model)
            thinkingReady()
            compose.onNodeWithTag("chat-composer-thinking").assertIsOn()
            send("Inspect Main.kt and report the contents.","Read verified.")
            assertEquals(5,captured.size)
            assertEquals(1,reads.get())
            assertTrue(captured[3].prompt.contains(CHAT_THINKING_GUIDANCE))
            assertEquals(1,captured[3].prompt.split(CHAT_THINKING_GUIDANCE).size-1)
            assertFalse(captured[4].prompt.contains(CHAT_THINKING_GUIDANCE))
            assertTrue(captured[4].prompt.contains("class Main"))

            compose.onNodeWithTag("chat-composer-thinking").assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle{assertFalse(prefs.getBoolean(ordinaryKey,false))}
            compose.onNodeWithTag("chat-composer-thinking").assertIsOff()
            send("Good morning","Last reply.")
            assertEquals(Wire(ordinary.model,"","Good morning",true),captured[5])
            assertEquals(6,captured.size)
            val rows=store.listThreads(workspace).single().let{store.loadMessages(it.id)}
            assertEquals(5,rows.count{it.role==AiConversationRole.ASSISTANT})
            assertTrue(rows.none{it.content.contains(CHAT_THINKING_GUIDANCE)})
        }finally{
            val quiet=runCatching{
                if(compose.onAllNodesWithContentDescription("Stop response").fetchSemanticsNodes().isNotEmpty())
                    compose.onNodeWithContentDescription("Stop response").performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(15_000){compose.onAllNodesWithTag("streaming-status").fetchSemanticsNodes().isEmpty()}
                compose.waitForIdle()
            }.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){store.listThreads(workspace).forEach{store.deleteThread(it.id)}
                store.close();prefs.edit().clear().commit()}
        }
    }
    @Test fun narrowLargeTextComposerKeepsThinkingReachableAndNativeChoiceDisabled(){
        var selected by mutableStateOf(false)
        var availability by mutableStateOf(ChatThinkingAvailability.UNKNOWN)
        compose.setContent{
            val physical=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(physical,2f)){
                AstraCodeTheme{
                    Box(Modifier.width(240.dp)){
                        ChatComposer(onMission=null,planning=false,togglePlan={},value="Draft",enabled=true,
                            onValueChange={},onAttach={},hasFiles=false,onActions={},permissionLabel="Full Access",
                            onPermissions={},scopeLabel="Prompt only",onContextScope={},onFindMessages={},
                            onPromptRecipes={},toolsEnabled=false,onVoice={},onTerminal=null,onAgents={},
                            onSend={},onStop={},sending=false,thinkingAvailability=availability,
                            thinkingSelected=selected,toggleThinking={selected=!selected})
                    }
                }
            }
        }
        compose.onNodeWithTag("chat-composer-thinking").assertDoesNotExist()
        compose.onNodeWithTag("chat-composer-menu").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("chat-composer-thinking").assertIsDisplayed().assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,ChatThinkingAvailability.UNKNOWN.explanation))
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle{assertTrue(selected);availability=ChatThinkingAvailability.NATIVE}
        compose.onNodeWithTag("chat-composer-menu").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("chat-composer-thinking").assertIsDisplayed().assertIsNotEnabled()
            .assertTextContains("Thinking").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,ChatThinkingAvailability.NATIVE.explanation))
        compose.onNodeWithText("Thinking ✓").assertDoesNotExist()
    }

}
