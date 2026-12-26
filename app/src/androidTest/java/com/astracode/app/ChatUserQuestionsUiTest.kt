package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ChatUserQuestionsUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun actualProjectActionsAndQuestionChoicesRemainOneReplyAndExplicitDraft(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="question-actions-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val root=Files.createTempDirectory("question-ui")
        val storage=FileManagementSystem(root)
        val calls=AtomicInteger(0)
        val answeredWire=AtomicReference("")
        val answerLiteral=AtomicReference<Boolean>()
        val question="""ASTRA_QUESTION {"question":"Which target should I use?","options":["Android","Web"]}"""
        val script=listOf(
            """ASTRA_TOOL {"name":"LIST","input":"."}""",
            """ASTRA_TOOL {"name":"CREATE","input":"src/New.kt","replacement":"val x=1"}""",
            """ASTRA_TOOL {"name":"WRITE","input":"src/New.kt","replacement":"val x=2"}""",
            """ASTRA_TOOL {"name":"CREATE","input":"src/Old.kt","replacement":"val y=3"}""",
            """ASTRA_TOOL {"name":"DELETE","input":"src/Old.kt"}""",
            question,"Using Android.")
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture")
            .putBoolean("chat-tools-$workspace-v2",true)
            .putStringSet("chat-tools-$workspace",setOf("LIST","CREATE","WRITE","DELETE","RECALL")).commit()
        ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                val index=calls.getAndIncrement()
                if(index==6){answeredWire.set(history+"\n"+prompt);answerLiteral.set(literalOnly)}
                val result=script[index]
                if(index==5){onEvent(AiStreamEvent.TextDelta("ASTRA_QUEST"));onEvent(AiStreamEvent.TextDelta(result.drop(11)))}
                else onEvent(AiStreamEvent.TextDelta(result))
                return result
            }
        }
        val access=ChatAccess(null,root.toString(),{call->
            if(call.tool==ChatTool.LIST)listChatProjectFiles(storage,call.input)else changeChatFile(storage,call)
        },{},workspaceId=workspace)
        fun click(tag:String){
            val item=compose.onNodeWithTag(tag)
            if(!runCatching{item.assertIsDisplayed()}.isSuccess)item.performScrollTo()
            item.assertIsDisplayed().assertIsEnabled().performClick()
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Edit this project and ask about the target",
                assistant=WorkspaceAiAssistant(context),preferences=prefs,conversationStore=store,access=access,replySource=source)}}
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("chat-question-option-0").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("chat-user-question-text").assertTextEquals("Which target should I use?")
            compose.onNodeWithTag("chat-question-option-0").assertTextContains("Android")
            compose.onNodeWithTag("chat-question-option-1").assertTextContains("Web")
            compose.onNodeWithTag("chat-question-answer").assertDoesNotExist()
            val thread=store.listThreads(workspace).single()
            val before=store.loadMessages(thread.id)
            assertEquals(listOf(AiConversationRole.USER,AiConversationRole.ASSISTANT),before.map{it.role})
            assertEquals(question,before.last().content)
            assertTrue(before.last().activity.any{it.kind==ActivityKind.LIST&&it.succeeded})
            assertTrue(before.last().activity.any{it.kind==ActivityKind.CREATED&&it.detail=="src/New.kt"&&it.succeeded})
            assertTrue(before.last().activity.any{it.kind==ActivityKind.EDITED&&it.detail=="src/New.kt"&&it.succeeded})
            assertTrue(before.last().activity.any{it.kind==ActivityKind.REMOVED&&it.detail=="src/Old.kt"&&it.succeeded})
            assertEquals("val x=2",storage.readTextFresh("src/New.kt").text)
            assertFalse(storage.exists("src/Old.kt"))
            compose.onNodeWithTag("work-timeline-summary").assertTextContains("Created 2",substring=true)
                .assertTextContains("Modified 1",substring=true).assertTextContains("Deleted to Trash 1",substring=true)
            click("chat-question-option-0")
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertTextContains("Android")}.isSuccess}
            assertEquals(6,calls.get())
            assertEquals(2,store.loadMessages(thread.id).size)
            compose.onNodeWithContentDescription("Send message").performClick()
            compose.waitUntil(10_000){store.loadMessages(thread.id).size==4}
            val after=store.loadMessages(thread.id)
            assertEquals("Android",after[2].content)
            assertEquals("Using Android.",after[3].content)
            assertEquals(7,calls.get())
            assertEquals(false,answerLiteral.get())
            assertTrue(answeredWire.get().contains("Which target should I use?"))
            // An answered historical question is not an active set of choices.
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-question-option-0").fetchSemanticsNodes().isEmpty()}
        }finally{
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.close();prefs.edit().clear().commit();storage.close();root.toFile().deleteRecursively()
        }
    }

    @Test fun openQuestionAnswerLaterResumeAndUseAnswerWithoutProviderOrDraftLoss(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="question-free-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Title question")
        store.appendMessage(thread.id,AiConversationRole.USER,"Choose a title")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,
            """ASTRA_QUESTION {"question":"What title should I use?","options":[]}""",providerId="openai",modelId="fixture")
        prefs.edit().putString("active_ai_thread_$workspace",thread.id).putString("chat_route","openai")
            .putString("model_openai","fixture").commit()
        val calls=AtomicInteger(0)
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet();error("Draft-only question controls must never send")
            }
        }
        fun activate(tag:String){
            val node=compose.onNodeWithTag(tag)
            if(!runCatching{node.assertIsDisplayed()}.isSuccess)node.performScrollTo()
            node.assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                preferences=prefs,conversationStore=store,replySource=source)}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-question-answer").fetchSemanticsNodes().isNotEmpty()}
            compose.onAllNodesWithTag("chat-question-option-0").assertCountEquals(0)
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Keep this draft")
            val answer=compose.onNodeWithTag("chat-question-answer")
            answer.performScrollTo().performTextInput("Pocket Studio")
            activate("chat-question-later")
            compose.onNodeWithTag("chat-question-answer").assertDoesNotExist()
            assertEquals(0,calls.get())
            activate("chat-question-resume")
            compose.onNodeWithTag("chat-question-answer").assertTextContains("Pocket Studio")
            activate("chat-question-use-answer")
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Keep this draft\n\nPocket Studio")
            assertEquals(0,calls.get())
            assertEquals(2,store.loadMessages(thread.id).size)
        }finally{store.deleteThread(thread.id);store.close();prefs.edit().clear().commit()}
    }

    @Test fun accurateChoiceAndMutationLabelsFitNarrowLargeText(){
        val question=ChatUserQuestion("Which environment?",listOf("Android phone","Tablet"))
        val actions=listOf(MessageActivity(ActivityKind.LIST,"/"),
            MessageActivity(ActivityKind.CREATED,"src/A.kt"),MessageActivity(ActivityKind.EDITED,"src/A.kt"),
            MessageActivity(ActivityKind.REMOVED,"src/Old.kt"),MessageActivity(ActivityKind.DELETED,"src/Gone.kt"),
            MessageActivity(ActivityKind.CREATED,"src/Failed.kt",succeeded=false))
        var selected=""
        compose.setContent{
            val dpi=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(dpi,2f)){
                AstraCodeTheme{Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())){
                    ChatUserQuestionCard(question){selected=it;true}
                    ChatTrace(actions,live=true)
                }}
            }
        }
        val first=compose.onNodeWithTag("chat-question-option-0").performScrollTo().assertIsDisplayed()
        val second=compose.onNodeWithTag("chat-question-option-1").performScrollTo().assertIsDisplayed()
        val a=first.getUnclippedBoundsInRoot();val b=second.getUnclippedBoundsInRoot()
        assertTrue(a.bottom-a.top>=47.99.dp && b.bottom-b.top>=47.99.dp && a.bottom<=b.top+1.dp)
        second.performClick()
        compose.runOnIdle{assertEquals("Tablet",selected)}
        compose.onNodeWithTag("live-work-timeline-summary").performScrollTo().assertTextContains("Listed 1",substring=true)
            .assertTextContains("Created 1",substring=true).assertTextContains("Modified 1",substring=true)
            .assertTextContains("Deleted to Trash 1",substring=true).assertTextContains("Deleted 1",substring=true)
        compose.onNodeWithTag("live-work-timeline").performScrollTo().performClick()
        compose.onNodeWithTag("chat-tool-action-5").performScrollTo().assertTextContains("Failed · Created file",substring=true)
    }
}
