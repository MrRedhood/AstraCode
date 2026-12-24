package com.astracode.connectors

import android.content.Context
import kotlin.test.*
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36])
class ChatOrganizationStoreTest {
    private lateinit var context:Context
    private lateinit var store:AiConversationStore
    @Before fun setup(){
        context=RuntimeEnvironment.getApplication()
        context.deleteDatabase("astracode_ai_conversations.db")
        store=AiConversationStore(context)
    }
    @After fun cleanup(){store.close();context.deleteDatabase("astracode_ai_conversations.db")}

    @Test fun pinArchiveRestoreAndSearchAreScopedReversibleAndPersistent(){
        val older=store.createThread("project-a","Old site",100)
        val newer=store.createThread("project-a","New app",300)
        val foreign=store.createThread("project-b","Foreign",400)
        store.appendMessage(older.id,AiConversationRole.USER,"Keep my source",nowEpochMillis=120)
        assertTrue(store.setConversationOrganization("project-a",older.id,pinned=true))
        assertFalse(store.setConversationOrganization("project-a",foreign.id,pinned=true))
        assertEquals(listOf(older.id,newer.id),store.listOrganizedThreads("project-a").map{it.thread.id})
        assertTrue(store.setConversationOrganization("project-a",older.id,archived=true))
        assertEquals(listOf(newer.id),store.listOrganizedThreads("project-a").map{it.thread.id})
        assertTrue(store.listOrganizedThreads("project-a","my source",AiConversationFilter.ARCHIVED).single().pinned)
        assertTrue(store.listOrganizedThreads("project-a",filter=AiConversationFilter.PINNED).isEmpty())
        store.close();store=AiConversationStore(context)
        val archived=store.listOrganizedThreads("project-a",filter=AiConversationFilter.ARCHIVED).single()
        assertTrue(archived.archived&&archived.pinned)
        assertEquals(older.id,archived.thread.id)
        assertEquals("Keep my source",store.loadMessages(older.id).single().content)
        assertEquals(2,store.listThreads("project-a").size) // export/legacy history retains archive
        assertTrue(store.setConversationOrganization("project-a",older.id,archived=false))
        val restored=store.listOrganizedThreads("project-a",filter=AiConversationFilter.PINNED).single()
        assertEquals(older.id,restored.thread.id)
        assertFalse(restored.archived)
        val branch=store.forkThread("project-a",older.id,store.loadMessages(older.id).single().id)
        assertFalse(store.listOrganizedThreads("project-a",filter=AiConversationFilter.ALL).single{it.thread.id==branch.id}.pinned)
        store.deleteThread(older.id)
        assertTrue(store.listOrganizedThreads("project-a",filter=AiConversationFilter.PINNED).isEmpty())
    }

    @Test fun reviewAcknowledgmentIsScopedAndNewEvidenceReappears(){
        val thread=store.createThread("project-a","Review")
        val other=store.createThread("project-b","Other")
        val first=store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Result",activity=listOf(
            MessageActivity(ActivityKind.READ,"ok.kt"),
            MessageActivity(ActivityKind.COMMAND,"compile",succeeded=false),
            MessageActivity(ActivityKind.EDITED,"edit denied",succeeded=false,policyDecision=ToolPolicyDecision.Declined)
        ))
        val interrupted=store.appendMessage(thread.id,AiConversationRole.ASSISTANT,INTERRUPTED_USAGE_NOTICE)
        store.appendMessage(other.id,AiConversationRole.ASSISTANT,"Other failure",activity=listOf(MessageActivity(ActivityKind.READ,"foreign",succeeded=false)))
        val inbox=store.listReviewInbox("project-a")
        assertEquals(setOf(first.id,interrupted.id),inbox.entries.map{it.messageId}.toSet())
        assertFalse(inbox.clipped)
        val observed=inbox.entries.single{it.messageId==first.id}
        assertEquals(1,observed.failed)
        assertEquals(1,observed.blocked)
        assertTrue(inbox.entries.single{it.messageId==interrupted.id}.interrupted)
        val digest=assertNotNull(observed.fingerprint)
        assertFalse(store.setReviewAcknowledged("project-b",first.id,digest,true))
        assertTrue(store.setReviewAcknowledged("project-a",first.id,digest,true))
        store.close();store=AiConversationStore(context)
        assertTrue(store.listReviewInbox("project-a").entries.single{it.messageId==first.id}.acknowledged)
        store.addActivity(thread.id,first.id,listOf(MessageActivity(ActivityKind.COMMAND,"new failure",succeeded=false)))
        val changed=store.listReviewInbox("project-a").entries.single{it.messageId==first.id}
        assertFalse(changed.acknowledged)
        assertEquals(2,changed.failed)
        assertNotEquals(digest,changed.fingerprint)
        assertFalse(store.setReviewAcknowledged("project-a",first.id,digest,true))
        val newDigest=assertNotNull(changed.fingerprint)
        assertTrue(store.setReviewAcknowledged("project-a",first.id,newDigest,true))
        assertTrue(store.setReviewAcknowledged("project-a",first.id,newDigest,false))
        assertFalse(store.listReviewInbox("project-a").entries.single{it.messageId==first.id}.acknowledged)
        store.forkThread("project-a",thread.id,interrupted.id)
        assertEquals(2,store.listReviewInbox("project-a").entries.size)
        store.deleteThread(thread.id)
        assertTrue(store.listReviewInbox("project-a").entries.isEmpty())
    }

    @Test fun giantPagedEvidenceCannotBeAcknowledgedAsComplete(){
        val thread=store.createThread("large")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Many failures",activity=List(13*80){index->
            MessageActivity(ActivityKind.READ,"file-"+index,succeeded=false)
        })
        val entry=store.listReviewInbox("large").entries.single()
        assertEquals(12*80,entry.failed)
        assertNull(entry.fingerprint)
        assertFalse(entry.acknowledged)
    }

    @Test fun versionElevenUpgradeRetainsHistoryAndCreatesLocalMetadata(){
        val thread=store.createThread("upgrade")
        store.appendMessage(thread.id,AiConversationRole.USER,"Preserve this")
        store.writableDatabase.execSQL("DROP TABLE conversation_organization")
        store.writableDatabase.execSQL("DROP TABLE chat_review_acknowledgments")
        store.writableDatabase.version=11
        store.close();store=AiConversationStore(context)
        assertEquals(12,store.readableDatabase.version)
        assertEquals("Preserve this",store.loadMessages(thread.id).single().content)
        assertTrue(store.setConversationOrganization("upgrade",thread.id,pinned=true))
        assertEquals(thread.id,store.listOrganizedThreads("upgrade",filter=AiConversationFilter.PINNED).single().thread.id)
    }
}
