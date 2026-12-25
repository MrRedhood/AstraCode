package com.astracode.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChatTerminalDraftSafetyUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun approvedAiShellRefusesDirtyDraftThenRunsActualCommandAfterExplicitSave(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val workPrefs=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
        val aiPrefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
        val oldActive=workPrefs.getString("active_workspace_id",null)
        val oldNamed=workPrefs.getString("named_workspaces",null)
        val oldAuto=if(aiPrefs.contains("editor_auto_save"))aiPrefs.getBoolean("editor_auto_save",true)else null
        val routeKeys=listOf("chat_route","provider","model_openai","chat_reviewed_endpoint")
        val oldRoute=routeKeys.associateWith{aiPrefs.getString(it,null)}
        val name="Dirty shell "+UUID.randomUUID().toString().take(8)
        val fileName="DirtyChat.kt"
        val calls=AtomicInteger()
        val fixtureError=AtomicReference<String?>(null)
        var workspaceId:String?=null
        val source=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                fun expect(value:Boolean,detail:String){
                    if(!value){fixtureError.compareAndSet(null,detail);error(detail)}
                }
                expect(provider==AiProvider.OPENAI&&model=="fixture-model"&&!literalOnly,"Unexpected test model")
                val reply=when(calls.getAndIncrement()){
                    0,2->"""ASTRA_TOOL {"name":"TERMINAL","input":"printf 'terminal changed' > DirtyChat.kt; printf guard-fixture-ok"}"""
                    1->{
                        expect("Save open drafts, finish recovery and leave Plan mode" in prompt,
                            "The approved command did not receive the native dirty-draft refusal")
                        "Dirty draft protected."
                    }
                    3->{
                        expect("Exit 0" in prompt&&"guard-fixture-ok" in prompt,
                            "The command did not execute successfully after saving: check the tool outcome")
                        "Clean command verified."
                    }
                    else->error("Unexpected model step")
                }
                onEvent(AiStreamEvent.TextDelta(reply))
                return reply
            }
        }
        fun awaitTag(tag:String){
            compose.waitUntil(15_000){runCatching{compose.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
        }
        fun editorText()=compose.onNodeWithTag("file-editor-input").fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        fun openChat(){
            compose.onNodeWithTag("open-editor-drawer-button").performClick()
            compose.onNodeWithContentDescription("Open AI chat").performClick()
            awaitTag("ai-chat-composer")
            compose.waitUntil(15_000){runCatching{
                compose.onNodeWithTag("ai-chat-composer").assertIsEnabled()
            }.isSuccess}
        }
        fun closeChat(){
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithContentDescription("Send message").assertIsDisplayed()
            }.isSuccess}
            compose.onNodeWithContentDescription("Chat menu").performClick()
            compose.onNodeWithText("Close AI chat").performClick()
            awaitTag("file-editor-input")
        }
        fun send(text:String){
            compose.onNodeWithTag("ai-chat-composer").performTextInput(text)
            compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        fun completed(id:String,expected:String):AiConversationMessage{
            val store=AiConversationStore(context)
            try{
                var match:AiConversationMessage?=null
                compose.waitUntil(20_000){
                    fixtureError.get()?.let{throw AssertionError(it)}
                    match=store.listThreads(id).firstOrNull()?.let{thread->
                        store.loadMessages(thread.id).firstOrNull{it.role==AiConversationRole.ASSISTANT&&it.content==expected}
                    }
                    match!=null
                }
                return requireNotNull(match)
            }finally{store.close()}
        }
        try{
            workPrefs.edit().putString("active_workspace_id","private").commit()
            aiPrefs.edit().putBoolean("editor_auto_save",false).putString("chat_route","openai")
                .putString("model_openai","fixture-model").commit()
            compose.activityRule.scenario.recreate()
            compose.activityRule.scenario.onActivity{it.chatReplySource=source}
            awaitTag("bottom-nav-editor")
            compose.onNodeWithTag("bottom-nav-editor").performClick()
            compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
            compose.onNodeWithTag("workspace-create-name").performTextInput(name)
            compose.onNodeWithTag("workspace-create-confirm").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(15_000){workPrefs.getString("active_workspace_id",null)?.startsWith("managed-")==true}
            val id=requireNotNull(workPrefs.getString("active_workspace_id",null));workspaceId=id
            ChatPermissions(AccessLevel.FULL).save(aiPrefs,id)
            aiPrefs.edit().putBoolean("chat-tools-$id-v2",true)
                .putStringSet("chat-tools-$id",setOf(ChatTool.TERMINAL.name)).commit()
            compose.waitUntil(15_000){compose.onAllNodesWithText("Creating project…").fetchSemanticsNodes().isEmpty()}
            awaitTag("bottom-nav-files")
            compose.onNodeWithTag("bottom-nav-files").performClick()
            awaitTag("workspace-create-menu-button")
            compose.onNodeWithTag("workspace-create-menu-button").performClick()
            compose.onNodeWithTag("new-file-button").performClick()
            compose.onNodeWithTag("new-file-name-input").performTextInput(fileName)
            compose.onNodeWithTag("confirm-create-file").performClick()
            awaitTag("file-editor-input")
            val file=File(context.filesDir,"named-workspaces/$id/$fileName")
            assertTrue(file.isFile);assertEquals("",file.readText())
            compose.onNodeWithTag("file-editor-input").performTextReplacement("unsaved draft")
            assertEquals("unsaved draft",editorText())
            openChat()
            send("Run the reviewed command against this project.")
            val blocked=completed(id,"Dirty draft protected.")
            assertTrue(blocked.activity.any{it.kind==ActivityKind.COMMAND&&!it.succeeded})
            assertEquals("",file.readText())
            closeChat()
            assertEquals("unsaved draft",editorText())
            // Explicit user save, not a side effect of opening chat or granting tools.
            compose.onNodeWithTag("save-file-button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(15_000){file.readText()=="unsaved draft"&&
                compose.onAllNodesWithText("Saved $fileName").fetchSemanticsNodes().isNotEmpty()}
            openChat()
            send("Run the reviewed command again after saving the draft.")
            val success=completed(id,"Clean command verified.")
            assertTrue(success.activity.any{it.kind==ActivityKind.COMMAND&&it.succeeded})
            assertEquals(4,calls.get())
            assertEquals("terminal changed",file.readText())
            closeChat()
            compose.waitUntil(15_000){runCatching{editorText()=="terminal changed"}.getOrDefault(false)}
        }finally{
            compose.activityRule.scenario.onActivity{it.chatReplySource=null}
            workPrefs.edit().apply{
                if(oldActive==null)remove("active_workspace_id")else putString("active_workspace_id",oldActive)
                if(oldNamed==null)remove("named_workspaces")else putString("named_workspaces",oldNamed)
            }.commit()
            compose.activityRule.scenario.recreate()
            workspaceId?.let{id->
                val store=AiConversationStore(context)
                try{store.listThreads(id).forEach{store.deleteThread(it.id)}}finally{store.close()}
                File(context.filesDir,"named-workspaces/$id").deleteRecursively()
                aiPrefs.edit().remove("active_ai_thread_$id").remove("access-level-$id").remove("access-grants-$id")
                    .remove("chat-tools-$id").remove("chat-tools-$id-v2").commit()
            }
            aiPrefs.edit().apply {
                if(oldAuto==null)remove("editor_auto_save")else putBoolean("editor_auto_save",oldAuto)
                oldRoute.forEach{(key,value)->if(value==null)remove(key)else putString(key,value)}
            }.commit()
        }
    }
}
