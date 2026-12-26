package com.astracode.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiRecovery
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the actual Home -> Chat route, rather than just the Home callback. */
@RunWith(AndroidJUnit4::class)
class HomeSingleSendUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get()=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
    private val workspacePrefs get()=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)

    private fun withWorkspace(run:(String,String)->Unit){
        val keys=listOf("named_workspaces","active_workspace_id","active_document_uri")
        val previous=keys.associateWith{workspacePrefs.getString(it,null)}
        val routeKeys=listOf("chat_route","model_openai","provider","chat_reviewed_endpoint")
        val previousRoute=routeKeys.associateWith{prefs.getString(it,null)}
        val id="managed-"+UUID.randomUUID().toString()
        val name="Home send "+id.takeLast(8)
        Files.createDirectory(newManagedWorkspacePath(context.filesDir.toPath(),id))
        val fixtureRecords=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray()))
        try{
            val bookmarks=previous["named_workspaces"]?.let{runCatching{JSONArray(it)}.getOrNull()}?:JSONArray()
            bookmarks.put(JSONObject().put("id",id).put("name",name))
            assertTrue(workspacePrefs.edit().putString("named_workspaces",bookmarks.toString())
                .putString("active_workspace_id",id).remove("active_document_uri").commit())
            assertTrue(prefs.edit().putString("chat_route","openai").putString("model_openai","home-fixture")
                .putBoolean("chat-plan-$id",false).commit())
            run(id,name)
        }finally{
            // Finish the actual Activity before removing only our disposable fixture.
            try{compose.activityRule.scenario.close()}
            finally{
                val restore=workspacePrefs.edit()
                for((key,value)in previous){if(value==null)restore.remove(key)else restore.putString(key,value)}
                assertTrue(restore.commit())
                val restoreRoute=prefs.edit()
                for((key,value)in previousRoute){if(value==null)restoreRoute.remove(key)else restoreRoute.putString(key,value)}
                listOf("active_ai_thread_$id","chat-plan-$id","save_drafts_$id","access-level-$id","access-grants-$id")
                    .forEach{restoreRoute.remove(it)}
                assertTrue(restoreRoute.commit())
                AiConversationStore(context).use{store->
                    AiRecovery(store).clearDrafts(id)
                    store.listThreads(id).forEach{thread->
                        store.deleteThread(thread.id)
                        prefs.edit().remove("chat_route_"+thread.id).remove("chat_model_"+thread.id)
                            .remove("chat_reviewed_endpoint_"+thread.id).commit()
                    }
                }
                deleteManagedWorkspaceTree(context.filesDir.toPath(),id)
                fixtureRecords.deleteRecursively()
            }
        }
    }
    private fun launch(name:String,source:ChatReplySource){
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity{it.chatReplySource=source}
        compose.waitUntil(10_000){runCatching{
            compose.onNodeWithTag("home-active-workspace").assertIsDisplayed().assertTextContains(name)
        }.isSuccess}
    }
    private fun sendHome(text:String){
        val draft=compose.onNodeWithTag("home-prompt")
        draft.performScrollTo().performTextInput(text)
        draft.assertTextContains(text)
        // The enabled Home action is invoked once. Use its actual accessibility
        // click to avoid a keyboard animation racing the physical hit location.
        val send=compose.onNodeWithTag("home-continue")
        send.performScrollTo().assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun closeChat(){
        compose.waitUntil(10_000){runCatching{compose.onNodeWithContentDescription("Send message").assertIsDisplayed()}.isSuccess}
        compose.onNodeWithContentDescription("Chat menu").assertIsDisplayed().performClick()
        compose.onNodeWithText("Close AI chat").performClick()
        compose.waitUntil(10_000){compose.onAllNodesWithTag("ai-chat-composer").fetchSemanticsNodes().isEmpty()}
    }

    @Test fun homeSendSubmitsExactlyOnceAndReopenOrRecreateDoesNotReplay()=withWorkspace{id,name->
        val calls=AtomicInteger()
        val observed=AtomicReference<List<String>?>(null)
        val reply="Home single send completed."
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet()
                observed.set(listOf(provider.id,model,prompt,history,literalOnly.toString(),media.size.toString()))
                onEvent(AiStreamEvent.TextDelta(reply))
                return reply
            }
        }
        launch(name,source)
        compose.onNodeWithTag("home-request-mode-generate").performScrollTo().performClick()
        sendHome("hello")
        compose.waitUntil(15_000){
            AiConversationStore(context).use{store->
                store.listThreads(id).singleOrNull()?.let{thread->
                    store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT&&it.content==reply}
                }==true
            }
        }
        assertEquals(listOf("openai","home-fixture","hello","","true","0"),observed.get())
        assertEquals(1,calls.get())
        closeChat()
        // An empty Home action opens the existing conversation; never resends.
        compose.onNodeWithTag("home-continue").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(10_000){runCatching{compose.onNodeWithText(reply).assertIsDisplayed()}.isSuccess}
        assertEquals(1,calls.get())
        closeChat()
        launch(name,source)
        compose.onNodeWithTag("home-continue").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(10_000){runCatching{compose.onNodeWithText(reply).assertIsDisplayed()}.isSuccess}
        assertEquals(1,calls.get())
        AiConversationStore(context).use{store->
            val messages=store.loadMessages(store.listThreads(id).single().id)
            assertEquals(listOf("hello"),messages.filter{it.role==AiConversationRole.USER}.map{it.content})
            assertEquals(listOf(reply),messages.filter{it.role==AiConversationRole.ASSISTANT}.map{it.content})
        }
    }

    @Test fun missingConnectionKeepsTheExactDraftAndNeverRetriesAutomatically()=withWorkspace{id,name->
        val calls=AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=false
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet();error("Missing configuration must never make a request")
            }
        }
        launch(name,source)
        sendHome("keep this exact prompt")
        compose.waitUntil(10_000){runCatching{compose.onNodeWithText("Provider connection").assertIsDisplayed()}.isSuccess}
        compose.onNodeWithTag("model-picker-cancel-connection").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithTag("ai-chat-composer").assertTextContains("keep this exact prompt")
        closeChat()
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.waitUntil(10_000){runCatching{
            compose.onNodeWithTag("ai-chat-composer").assertIsDisplayed().assertTextContains("keep this exact prompt")
        }.isSuccess}
        compose.onNodeWithText("Provider connection").assertDoesNotExist()
        assertEquals(0,calls.get())
        AiConversationStore(context).use{assertTrue(it.listThreads(id).isEmpty())}
    }

    @Test fun retainedDraftIsRecoveredAndCombinedForReviewNotAutomaticallySent()=withWorkspace{id,name->
        val calls=AtomicInteger()
        assertTrue(prefs.edit().putBoolean("save_drafts_$id",true).commit())
        AiConversationStore(context).use{AiRecovery(it).saveDraft(id,null,"retained private draft")}
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet();error("Unrelated retained draft must never be automatically sent")
            }
        }
        launch(name,source)
        sendHome("new request")
        compose.waitUntil(10_000){runCatching{
            compose.onNodeWithTag("ai-chat-composer").assertIsDisplayed().assertTextContains("retained private draft\nnew request")
        }.isSuccess}
        assertEquals(0,calls.get())
        AiConversationStore(context).use{assertTrue(it.listThreads(id).isEmpty())}
    }
}
