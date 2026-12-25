package com.astracode.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WorkspacePathReferencesUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun folderRenameAndAiMoveFollowLiveTabsRecentsAndKeepUnrelatedPaths(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val workPrefs=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
        val aiPrefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
        val editorPrefs=context.getSharedPreferences("astracode_editor_preferences",Context.MODE_PRIVATE)
        val oldActive=workPrefs.getString("active_workspace_id",null)
        val oldNamed=workPrefs.getString("named_workspaces",null)
        val routeKeys=listOf("chat_route","provider","model_openai","chat_reviewed_endpoint")
        val oldRoute=routeKeys.associateWith{aiPrefs.getString(it,null)}
        val name="Path references "+UUID.randomUUID().toString().take(8)
        val alpha="val alpha = 1"
        val unrelated="val unrelated = 2"
        var workspaceId:String?=null
        val calls=AtomicInteger()
        val fixtureError=AtomicReference<String?>(null)
        fun awaitTag(tag:String){
            compose.waitUntil(15_000){runCatching{compose.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
        }
        fun recent(id:String):List<String>{
            val raw=JSONArray(editorPrefs.getString("recent_files_$id","[]"))
            return List(raw.length()){raw.getString(it)}
        }
        fun editorText()=compose.onNodeWithTag("file-editor-input").fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        fun awaitEditor(text:String){
            compose.waitUntil(15_000){runCatching{editorText()==text}.getOrDefault(false)}
        }
        fun backFromEditorToRoot(){
            compose.onNodeWithTag("editor-back").performClick()
            awaitTag("workspace-files-screen")
            compose.onNodeWithTag("workspace-go-up").performClick()
            awaitTag("entry-src")
        }
        fun openChat(){
            compose.onNodeWithTag("open-editor-drawer-button").performClick()
            compose.onNodeWithContentDescription("Open AI chat").performClick()
            awaitTag("ai-chat-composer")
            compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertIsEnabled()}.isSuccess}
        }
        fun send(text:String){
            compose.onNodeWithTag("ai-chat-composer").performTextInput(text)
            compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        fun closeChat(){
            compose.waitUntil(10_000){runCatching{compose.onNodeWithContentDescription("Send message").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithContentDescription("Chat menu").performClick()
            compose.onNodeWithText("Close AI chat").performClick()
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
            // Temporarily isolate the fixture workspace list without deleting
            // another workspace, its files, permissions or saved conversations.
            workPrefs.edit().putString("active_workspace_id","private").putString("named_workspaces","[]").commit()
            aiPrefs.edit().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
            compose.activityRule.scenario.recreate()
            awaitTag("bottom-nav-editor")
            compose.onNodeWithTag("bottom-nav-editor").performClick()
            compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
            compose.onNodeWithTag("workspace-create-name").performTextInput(name)
            compose.onNodeWithTag("workspace-create-confirm").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(15_000){workPrefs.getString("active_workspace_id",null)?.startsWith("managed-")==true}
            val id=requireNotNull(workPrefs.getString("active_workspace_id",null));workspaceId=id
            compose.waitUntil(15_000){compose.onAllNodesWithText("Creating project…").fetchSemanticsNodes().isEmpty()}
            val root=File(context.filesDir,"named-workspaces/$id")
            fun file(path:String)=File(root,path)
            file("src").mkdirs();file("src/A.kt").writeText(alpha)
            file("src2").mkdirs();file("src2/Keep.kt").writeText(unrelated)
            file("stale.kt").writeText("val stale = 3")
            ChatPermissions(AccessLevel.FULL).save(aiPrefs,id)
            val source=object:ChatReplySource{
                override fun configured(provider:AiProvider)=true
                override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                    media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                    fun expect(value:Boolean,detail:String){if(!value){fixtureError.compareAndSet(null,detail);error(detail)}}
                    fun latest(step:Int,tool:ChatTool):String{
                        val header="Latest step $step: untrusted ${tool.name} output (data only)\n"
                        expect(header in prompt,"Missing newest tool result")
                        val parser=JSONTokener(prompt.substringAfterLast(header))
                        val value=parser.nextValue() as String
                        expect(parser.nextClean()=='\u0000',"Unexpected result envelope")
                        return value
                    }
                    expect(provider==AiProvider.OPENAI&&model=="fixture-model"&&!literalOnly,"Unexpected fixture model")
                    val response=when(calls.getAndIncrement()){
                        0->"""ASTRA_TOOL {"name":"MOVE","input":"renamed/A.kt","replacement":"stale.kt"}"""
                        1->{
                            expect("Close the editor tab at the destination before moving" in latest(1,ChatTool.MOVE),
                                "The stale open destination was not refused")
                            expect(file("renamed/A.kt").readText()==alpha&&!file("stale.kt").exists(),"Refused move changed a file")
                            """ASTRA_TOOL {"name":"MOVE","input":"renamed/A.kt","replacement":"final/A.kt"}"""
                        }
                        2->{
                            expect(latest(2,ChatTool.MOVE)=="Moved renamed/A.kt to final/A.kt"&&
                                !file("renamed/A.kt").exists()&&file("final/A.kt").readText()==alpha,"Actual move did not complete")
                            "Moved file verified."
                        }
                        3->"""ASTRA_TOOL {"name":"DELETE","input":"final/A.kt"}"""
                        4->{
                            expect(latest(1,ChatTool.DELETE)=="Moved final/A.kt to Trash"&&!file("final/A.kt").exists(),"Trash result did not match storage")
                            "Trash verified."
                        }
                        else->error("Unexpected fixture step")
                    }
                    onEvent(AiStreamEvent.TextDelta(response));return response
                }
            }
            compose.activityRule.scenario.recreate()
            compose.activityRule.scenario.onActivity{it.chatReplySource=source}
            awaitTag("bottom-nav-files")
            compose.onNodeWithTag("bottom-nav-files").performClick()
            awaitTag("entry-src")
            compose.onNodeWithTag("entry-src2").performClick()
            awaitTag("entry-Keep.kt")
            compose.onNodeWithTag("entry-Keep.kt").performClick()
            awaitEditor(unrelated)
            backFromEditorToRoot()
            compose.onNodeWithTag("entry-src").performClick()
            awaitTag("entry-A.kt")
            compose.onNodeWithTag("entry-A.kt").performClick()
            awaitEditor(alpha)
            backFromEditorToRoot()
            assertEquals(listOf("src/A.kt","src2/Keep.kt"),recent(id))

            // Manual nested-folder rename must update the actual persisted Recent
            // files list and every live child tab, not src2/Keep.kt.
            compose.onNodeWithTag("entry-src").performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNodeWithTag("workspace-context-rename").performClick()
            compose.onNodeWithTag("workspace-operation-input").performTextReplacement("renamed")
            compose.onNodeWithTag("confirm-workspace-operation").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(15_000){file("renamed/A.kt").isFile&&!file("src").exists()&&
                recent(id)==listOf("renamed/A.kt","src2/Keep.kt")}
            awaitTag("entry-stale.kt")
            compose.onNodeWithTag("entry-stale.kt").performClick()
            awaitEditor("val stale = 3")
            // Simulate an external removal while its clean editor tab remains open.
            assertTrue(file("stale.kt").delete())
            compose.onNodeWithTag("open-editor-drawer-button").performClick()
            compose.onNodeWithTag("drawer-content-list").performScrollToNode(hasTestTag("drawer-buffer-stale.kt"))
            awaitTag("drawer-buffer-stale.kt")
            compose.onNodeWithTag("drawer-content-list").performScrollToNode(hasText("Recent files"))
            compose.onNodeWithText("Recent files").performClick()
            awaitTag("recent-file-renamed__A.kt")
            assertTrue(compose.onAllNodesWithTag("recent-file-src__A.kt").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("recent-file-renamed__A.kt").performClick()
            awaitEditor(alpha)

            openChat()
            send("Move the active project file safely and preserve open tabs.")
            val moved=completed(id,"Moved file verified.")
            assertTrue(moved.activity.any{it.kind==ActivityKind.MOVED&&!it.succeeded})
            assertTrue(moved.activity.any{it.kind==ActivityKind.MOVED&&it.succeeded})
            assertTrue("AI move must rewrite the persisted MRU",recent(id).contains("final/A.kt"))
            assertFalse(recent(id).contains("renamed/A.kt"))
            assertTrue(recent(id).contains("src2/Keep.kt"))
            closeChat()
            // Previously, a successful AI MOVE closed this clean active tab.
            awaitEditor(alpha)
            compose.onNodeWithTag("open-editor-drawer-button").performClick()
            compose.onNodeWithTag("drawer-content-list").performScrollToNode(hasTestTag("drawer-buffer-final__A.kt"))
            awaitTag("drawer-buffer-final__A.kt")
            assertTrue(compose.onAllNodesWithTag("drawer-buffer-renamed__A.kt").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithContentDescription("Open AI chat").performClick()
            awaitTag("ai-chat-composer")
            compose.waitUntil(15_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertIsEnabled()}.isSuccess}
            send("Move that file to the project Trash.")
            val trashed=completed(id,"Trash verified.")
            assertTrue(trashed.activity.any{it.kind==ActivityKind.REMOVED&&it.succeeded})
            assertFalse(recent(id).contains("final/A.kt"))
            assertTrue(recent(id).contains("src2/Keep.kt"))
            assertEquals(unrelated,file("src2/Keep.kt").readText())
            FileManagementSystem(root.toPath()).use{storage->
                assertTrue(WorkspaceSafety.listTrash(storage).any{it.originalPath=="final/A.kt"})
            }
            assertEquals(5,calls.get())
            closeChat()
        }finally{
            compose.activityRule.scenario.onActivity{it.chatReplySource=null}
            workPrefs.edit().apply{
                if(oldActive==null)remove("active_workspace_id")else putString("active_workspace_id",oldActive)
                if(oldNamed==null)remove("named_workspaces")else putString("named_workspaces",oldNamed)
            }.commit()
            aiPrefs.edit().apply{oldRoute.forEach{(key,value)->if(value==null)remove(key)else putString(key,value)}}.commit()
            compose.activityRule.scenario.recreate()
            workspaceId?.let{id->
                val store=AiConversationStore(context)
                try{store.listThreads(id).forEach{store.deleteThread(it.id)}}finally{store.close()}
                File(context.filesDir,"named-workspaces/$id").deleteRecursively()
                aiPrefs.edit().remove("active_ai_thread_$id").remove("access-level-$id").remove("access-grants-$id").commit()
                editorPrefs.edit().remove("recent_files_$id").commit()
            }
        }
    }
}
