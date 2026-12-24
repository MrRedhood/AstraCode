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
        store.appendMessage(source.id,AiConversationRole.ASSISTANT,"A later clean reply")
        prefs.edit().putString("active_ai_thread_"+workspace,active.id).commit()
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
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
            compose.onNodeWithTag("review-inbox-open-"+failed.id).performScrollTo().performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("chat-review-inbox").fetchSemanticsNodes().isEmpty()&&
                compose.onAllNodesWithText("Older failing reply").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-follow-toggle").assertTextContains("Jump to latest")
            assertEquals(source.id,prefs.getString("active_ai_thread_"+workspace,null))
            assertFalse(store.listReviewInbox(workspace).entries.single().acknowledged)
        }finally{store.deleteThread(active.id);store.deleteThread(source.id);store.close();prefs.edit().clear().commit()}
    }
}
