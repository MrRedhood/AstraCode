package com.astracode.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

class ChatConversationInboxUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun pinArchiveAndRestoreKeepTheOpenChatAndDraft() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-organize-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Existing chat")
        val other=store.createThread(workspace,"Second chat")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Existing assistant reply")
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id).commit()
        var shown by mutableStateOf(true)
        fun clickAvailable(tag:String){
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        }
        fun conversationMenu(action:String){
            clickAvailable("chat-history-options-"+thread.id)
            clickAvailable("chat-history-"+action+"-"+thread.id)
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                conversationStore=store,preferences=prefs)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Existing assistant reply").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Keep this unsent")
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-history-thread-"+thread.id).fetchSemanticsNodes().isNotEmpty()}
            conversationMenu("pin")
            compose.waitUntil(10_000){store.listOrganizedThreads(workspace,filter=AiConversationFilter.PINNED).any{it.thread.id==thread.id}}
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("chat-history-thread-"+thread.id).assertTextContains("Pinned",substring=true)}.isSuccess}
            conversationMenu("archive")
            compose.waitUntil(10_000){store.listOrganizedThreads(workspace,filter=AiConversationFilter.ARCHIVED).any{it.thread.id==thread.id}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-history-thread-"+thread.id).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithTag("chat-history-filter-archived").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-history-thread-"+thread.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-history-thread-"+thread.id).assertTextContains("Archived",substring=true)
            conversationMenu("archive")
            compose.waitUntil(10_000){store.listOrganizedThreads(workspace,filter=AiConversationFilter.ARCHIVED).isEmpty()}
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-filter-active").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("chat-history-filter-active").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-history-thread-"+thread.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-history-thread-"+thread.id).assertTextContains("Pinned",substring=true)
            compose.onNodeWithContentDescription("Close history").performClick()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Keep this unsent",substring=true)
            assertEquals("Existing assistant reply",store.loadMessages(thread.id).single().content)
            assertNotNull(store.getThread(other.id))
        }finally{
            // Do not close the database under an in-flight organizer query or mutation.
            val quiet=runCatching{compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-history-loading").fetchSemanticsNodes().isEmpty()};compose.waitForIdle()}.isSuccess
            val disposed=runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}.isSuccess
            if(quiet&&disposed){store.deleteThread(thread.id);store.deleteThread(other.id);store.close();prefs.edit().clear().commit()}
        }
    }


    @Test fun newChatUsesGlobalSelectionBeforeAndAfterReopeningUnsentDraft(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-new-route-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val recovery=AiRecovery(store)
        val old=store.createThread(workspace,"Historical route")
        store.appendMessage(old.id,AiConversationRole.ASSISTANT,"Historical reply")
        val historical=ChatRoute(AiProvider.GROQ,"historical-model")
        val default=ChatRoute(AiProvider.OPENAI,"default-model")
        historical.persist(prefs,old.id)
        default.persist(prefs,null)
        prefs.edit().putString("active_ai_thread_"+workspace,old.id).putBoolean("save_drafts_"+workspace,true).commit()
        val assistant=WorkspaceAiAssistant(context)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet();error("Opening or drafting a conversation cannot send a provider request")
            }
        }
        var shown by mutableStateOf(true)
        fun awaitRoute(expected:ChatRoute){
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithTag("chat-active-model").assertTextContains(expected.model)
                compose.onNodeWithTag("chat-active-provider").assertTextContains(expected.label)
            }.isSuccess}
        }
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,assistant=assistant,
                conversationStore=store,preferences=prefs,replySource=source)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Historical reply").fetchSemanticsNodes().isNotEmpty()}
            awaitRoute(historical)
            compose.onNodeWithContentDescription("New chat").assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            awaitRoute(default)
            assertNull(prefs.getString("active_ai_thread_"+workspace,null))
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Unsent new route draft")
            compose.waitUntil(12_000){recovery.draft(workspace,null)=="Unsent new route draft"}
            compose.runOnIdle{shown=false}
            compose.waitForIdle()
            compose.runOnIdle{shown=true}
            awaitRoute(default)
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithTag("ai-chat-composer").assertTextContains("Unsent new route draft")
            }.isSuccess}
            assertEquals(historical,ChatRoute.read(prefs,old.id))
            assertEquals(default,ChatRoute.read(prefs))
            assertEquals(listOf(old.id),store.listThreads(workspace).map{it.id})
            assertEquals("Historical reply",store.loadMessages(old.id).single().content)
            assertEquals(0,calls.get())
        }finally{
            compose.runOnIdle{shown=false}
            compose.waitForIdle()
            prefs.edit().putBoolean("save_drafts_"+workspace,false).commit()
            recovery.clearDrafts(workspace)
            store.deleteThread(old.id);store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun retainedDraftInboxResumesEncryptedExactSlotAndDiscardsOnlyThatDraft() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-draft-inbox-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val active=store.createThread(workspace,"Current chat")
        val saved=store.createThread(workspace,"Saved draft chat")
        val foreign=store.createThread(workspace+"-other","Other project")
        store.appendMessage(active.id,AiConversationRole.ASSISTANT,"Open this first")
        store.appendMessage(saved.id,AiConversationRole.ASSISTANT,"Keep this conversation")
        val recovery=AiRecovery(store)
        recovery.saveDraft(workspace,saved.id,"Retained test draft")
        recovery.saveDraft(workspace,null,"Unsent new chat")
        recovery.saveDraft(workspace+"-other",foreign.id,"Foreign draft")
        assertEquals(setOf(saved.id,null),recovery.listDraftSlots(workspace).map{it.threadId}.toSet())
        assertEquals(listOf(foreign.id),recovery.listDraftSlots(workspace+"-other").map{it.threadId})
        val encrypted=store.readableDatabase.rawQuery("SELECT payload FROM ai_recovery WHERE workspace_id=? AND slot=?",arrayOf(workspace,saved.id)).use{rows->
            assertTrue(rows.moveToFirst());rows.getBlob(0)
        }
        assertFalse(String(encrypted,Charsets.UTF_8).contains("Retained test draft"))
        prefs.edit().putString("active_ai_thread_"+workspace,active.id).putBoolean("save_drafts_"+workspace,true).commit()
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                conversationStore=store,preferences=prefs)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Open this first").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-drafts").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-history-drafts").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-draft-inbox-list").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-draft-inbox-list").performScrollToNode(hasTestTag("draft-inbox-entry-new"))
            compose.onNodeWithTag("draft-inbox-entry-new").assertExists()
            compose.onNodeWithTag("chat-draft-inbox-list").performScrollToNode(hasTestTag("draft-inbox-entry-"+saved.id))
            compose.onNodeWithTag("draft-inbox-entry-"+foreign.id).assertDoesNotExist()
            compose.onNodeWithTag("draft-inbox-resume-"+saved.id).performScrollTo().performClick()
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertTextContains("Retained test draft",substring=true)}.isSuccess}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-draft-inbox").fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-drafts").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-history-drafts").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("draft-inbox-entry-"+saved.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("draft-inbox-discard-"+saved.id).performScrollTo().performClick()
            compose.onNodeWithTag("draft-inbox-confirm-discard").performClick()
            compose.waitUntil(10_000){recovery.listDraftSlots(workspace).none{it.threadId==saved.id}}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("draft-inbox-entry-"+saved.id).fetchSemanticsNodes().isEmpty()}
            assertNull(recovery.draft(workspace,saved.id))
            assertEquals("Unsent new chat",recovery.draft(workspace,null))
            assertEquals("Foreign draft",recovery.draft(workspace+"-other",foreign.id))
            assertEquals("Keep this conversation",store.loadMessages(saved.id).single().content)
        }finally{
            recovery.clearDrafts(workspace);recovery.clearDrafts(workspace+"-other")
            store.deleteThread(active.id);store.deleteThread(saved.id);store.deleteThread(foreign.id)
            store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun encryptedDraftCasRejectsNewCiphertextAtSameTimeAndKeepsOtherProjectQuota(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="draft-cas-"+UUID.randomUUID();val other=workspace+"-other"
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val recovery=AiRecovery(store)
        val thread=store.createThread(workspace,"CAS fixture")
        val allOther=mutableListOf<AiConversationThread>()
        try{
            recovery.saveDraft(workspace,thread.id,"Reviewed old draft")
            val old=recovery.listDraftSlots(workspace).single()
            recovery.saveDraft(workspace,thread.id,"Newer encrypted draft")
            // Defeat timestamp/rowid-only protection. SQLite can reuse rowid
            // after deleting the old row in saveDraft, and timestamps can tie.
            store.writableDatabase.execSQL("UPDATE ai_recovery SET saved_at=? WHERE workspace_id=? AND kind='draft' AND slot=?",
                arrayOf<Any>(old.savedAtEpochMillis,workspace,thread.id))
            val replacement=recovery.listDraftSlots(workspace).single()
            assertEquals(old.savedAtEpochMillis,replacement.savedAtEpochMillis)
            assertNotEquals(old.version,replacement.version)
            assertFalse(recovery.discardReviewedDraft(workspace,thread.id,old))
            assertFalse(recovery.discardReviewedDraft(workspace,thread.id,null))
            assertEquals("Newer encrypted draft",recovery.draft(workspace,thread.id))
            // A different project's retained quota must not evict this copy.
            repeat(25){index->
                val row=store.createThread(other,"Quota fixture "+index);allOther+=row
                recovery.saveDraft(other,row.id,"Other project's draft "+index)
            }
            assertEquals(24,recovery.listDraftSlots(other).size)
            assertEquals(replacement,recovery.listDraftSlots(workspace).single())
            assertEquals("Newer encrypted draft",recovery.draft(workspace,thread.id))
            assertFalse(recovery.discardReviewedDraft(other,thread.id,replacement))
            // A queued save from a newer composer must not be cancelled by a
            // stale retained-only review.
            prefs.edit().putBoolean("save_drafts_"+workspace,true).commit()
            val disk=DraftRecovery(context,prefs,workspace)
            disk.save(thread.id,"New queued text")
            assertFalse(runBlocking{disk.discard(thread.id,replacement,null)})
            runBlocking{withTimeout(12_000){while(recovery.draft(workspace,thread.id)!="New queued text")delay(50)}}
            val current=recovery.listDraftSlots(workspace).single()
            assertTrue(recovery.discardReviewedDraft(workspace,thread.id,current))
            assertNull(recovery.draft(workspace,thread.id))
            assertEquals(24,recovery.listDraftSlots(other).size)
        }finally{
            prefs.edit().putBoolean("save_drafts_"+workspace,false).commit()
            recovery.clearDrafts(workspace);recovery.clearDrafts(other)
            allOther.forEach{store.deleteThread(it.id)}
            store.deleteThread(thread.id);store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun staleInboxConfirmationRefusesReplacedSavedDraftAndNewButtonKeepsUnsentText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="draft-inbox-cas-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val recovery=AiRecovery(store)
        val active=store.createThread(workspace,"Current")
        val saved=store.createThread(workspace,"Saved")
        store.appendMessage(active.id,AiConversationRole.ASSISTANT,"Current fixture reply")
        recovery.saveDraft(workspace,saved.id,"Original retained draft")
        val old=recovery.listDraftSlots(workspace).single()
        prefs.edit().putString("active_ai_thread_"+workspace,active.id).putBoolean("save_drafts_"+workspace,true).commit()
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                conversationStore=store,preferences=prefs)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Current fixture reply").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-drafts").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-history-drafts").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("draft-inbox-entry-"+saved.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("draft-inbox-discard-"+saved.id).performScrollTo().performClick()
            recovery.saveDraft(workspace,saved.id,"Replacement while review open")
            store.writableDatabase.execSQL("UPDATE ai_recovery SET saved_at=? WHERE workspace_id=? AND kind='draft' AND slot=?",
                arrayOf<Any>(old.savedAtEpochMillis,workspace,saved.id))
            compose.onNodeWithTag("draft-inbox-confirm-discard").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText("The draft changed or its saved copy could not be verified",substring=true).fetchSemanticsNodes().isNotEmpty()}
            assertEquals("Replacement while review open",recovery.draft(workspace,saved.id))
            compose.waitUntil(10_000){compose.onAllNodes(hasTestTag("draft-inbox-discard-"+saved.id) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
            // Refreshed exact receipt permits normal explicitly confirmed discard.
            compose.onNodeWithTag("draft-inbox-discard-"+saved.id).performScrollTo().performClick()
            compose.onNodeWithTag("draft-inbox-confirm-discard").performClick()
            compose.waitUntil(10_000){recovery.draft(workspace,saved.id)==null}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("draft-inbox-entry-"+saved.id).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithText("Close",substring=false).performClick()
            compose.onNodeWithText("New",substring=false).performClick()
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Do not lose this new draft")
            compose.waitUntil(12_000){recovery.draft(workspace,null)=="Do not lose this new draft"}
            compose.onNodeWithContentDescription("History").performClick()
            compose.onNodeWithText("New",substring=false).performClick()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Do not lose this new draft",substring=true)
            assertEquals("Do not lose this new draft",recovery.draft(workspace,null))
            assertNotNull(store.getThread(saved.id))
        }finally{
            prefs.edit().putBoolean("save_drafts_"+workspace,false).commit()
            recovery.clearDrafts(workspace);store.deleteThread(active.id);store.deleteThread(saved.id)
            store.close();prefs.edit().clear().commit()
        }
    }

    @Test fun staleLiveDraftConfirmationKeepsDifferentTextWithSameLength(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="draft-live-cas-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Live")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Live fixture reply")
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id).commit()
        val draftStore=ChatDrafts(thread.id)
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                conversationStore=store,preferences=prefs,draftStore=draftStore)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Live fixture reply").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai-chat-composer").performTextInput("Old text")
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-drafts").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-history-drafts").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("draft-inbox-entry-"+thread.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("draft-inbox-discard-"+thread.id).performScrollTo().performClick()
            compose.runOnIdle{draftStore.text.value="New text"}
            compose.onNodeWithTag("draft-inbox-confirm-discard").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithText("The draft changed after review",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{assertEquals("New text",draftStore.text.value)}
        }finally{store.deleteThread(thread.id);store.close();prefs.edit().clear().commit()}
    }

    @Test fun recordedReviewAcknowledgmentReopensForNewEvidenceAndJumpsToOriginalReply(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="chat-review-inbox-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val active=store.createThread(workspace,"Current thread")
        val source=store.createThread(workspace,"Source diagnostics")
        store.appendMessage(active.id,AiConversationRole.ASSISTANT,"Currently here")
        val failed=store.appendMessage(source.id,AiConversationRole.ASSISTANT,"Older failing reply",
            activity=listOf(MessageActivity(ActivityKind.COMMAND,"compile",succeeded=false)))
        repeat(6){index->store.appendMessage(source.id,AiConversationRole.ASSISTANT,
            "Later reply ${index+1}. "+"Additional retained source details. ".repeat(8))}
        store.appendMessage(source.id,AiConversationRole.ASSISTANT,"A later clean reply")
        prefs.edit().putString("active_ai_thread_"+workspace,active.id).commit()
        val assistant=WorkspaceAiAssistant(context)
        var shown by mutableStateOf(true)
        try{
            compose.setContent{AstraCodeTheme{if(shown)AiChatScreen(workspace,assistant=assistant,
                conversationStore=store,preferences=prefs)}}
            compose.waitUntil(10_000){compose.onAllNodesWithText("Currently here").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithContentDescription("History").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-history-review").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithTag("chat-history-review").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("review-inbox-entry-"+failed.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("review-inbox-ack-"+failed.id).performScrollTo().performClick()
            compose.waitUntil(10_000){store.listReviewInbox(workspace).entries.single().acknowledged}
            compose.waitUntil(10_000){compose.onAllNodesWithTag("review-inbox-entry-"+failed.id).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithTag("review-inbox-filter-acknowledged").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("review-inbox-entry-"+failed.id).fetchSemanticsNodes().isNotEmpty()}
            store.addActivity(source.id,failed.id,listOf(MessageActivity(ActivityKind.COMMAND,"new failed receipt",succeeded=false)))
            compose.onNodeWithTag("review-inbox-refresh").performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("review-inbox-filter-needsreview").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("review-inbox-filter-needsreview").performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("review-inbox-entry-"+failed.id).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("review-inbox-open-"+failed.id).performScrollTo().assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-review-inbox").fetchSemanticsNodes().isEmpty()&&
                runCatching{compose.onNodeWithText("Older failing reply").assertIsDisplayed();
                    compose.onNodeWithTag("chat-follow-toggle").assertIsDisplayed().assertIsEnabled()
                        .assertTextContains("Jump to latest")}.isSuccess}
            compose.onNodeWithText("Older failing reply").assertIsDisplayed()
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Jump to latest")
            assertEquals(source.id,prefs.getString("active_ai_thread_"+workspace,null))
            assertFalse(store.listReviewInbox(workspace).entries.single().acknowledged)
            compose.onNodeWithTag("chat-follow-toggle").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-follow-toggle").fetchSemanticsNodes().isEmpty()&&
                runCatching{compose.onNodeWithText("A later clean reply").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithText("A later clean reply").assertIsDisplayed()
        }finally{
            compose.runOnIdle{shown=false}
            compose.waitForIdle()
            compose.onNodeWithTag("ai-chat-composer").assertDoesNotExist()
            store.deleteThread(active.id);store.deleteThread(source.id);store.close();prefs.edit().clear().commit()
        }
    }
}
