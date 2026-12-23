package com.astracode.connectors

import android.content.Context
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiConversationStoreTest {
    private lateinit var context: Context
    private lateinit var store: AiConversationStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("astracode_ai_conversations.db")
        store = AiConversationStore(context)
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase("astracode_ai_conversations.db")
    }

    @Test
    fun createsWorkspaceScopedThreadAndAutoTitlesFirstUserMessage() {
        val thread = store.createThread("workspace-one", nowEpochMillis = 100L)
        assertEquals("New conversation", thread.title)
        assertEquals(0, thread.messageCount)

        store.appendMessage(
            threadId = thread.id,
            role = AiConversationRole.USER,
            content = "Build a settings screen",
            providerId = "openai",
            modelId = "gpt-example",
            estimatedInputTokens = 12,
            nowEpochMillis = 200L,
        )

        val saved = store.getThread(thread.id)
        assertNotNull(saved)
        assertEquals("Build a settings screen", saved.title)
        assertEquals(1, saved.messageCount)
        assertEquals(200L, saved.updatedAtEpochMillis)
        assertEquals("workspace-one", saved.workspaceId)
    }

    @Test fun teamChargesAreScopedAndNotCopiedToForks() {
        val thread = store.createThread("primary")
        val reply = store.appendMessage(thread.id, AiConversationRole.ASSISTANT, "Compare UI",
            providerId = "team", modelId = "Review", agentUsage = listOf(
                AiAgentUsage("Review","openai","sample",AiTokenUsage(100,20,estimatedCostUsd = .025),95),
                AiAgentUsage("Review","openai","sample",null,25),
                AiAgentUsage("Design","local","other",null,40),
            ))
        val report = store.usageReport("primary")
        assertTrue(report.contains("Review · openai / sample · 2 requests"))
        assertTrue(report.contains("~125 in · 20 out for 1/2 requests · USD 0.02500 for 1/2 requests"))
        assertTrue(report.contains("~40 in · output unreported · no price data"))
        assertFalse(store.usageReport("different").contains("Comparison agents"))
        store.forkThread("primary",thread.id,reply.id)
        assertEquals(report,store.usageReport("primary"))
        store.deleteThread(thread.id)
        assertFalse(store.usageReport("primary").contains("Comparison agents"))
    }

    @Test fun contextReceiptRetentionIsOptInScopedAndErasedOnDisable() {
        val one = store.createThread("one")
        val receipt = AiContextReceipt("Recent", "Decision", "Architecture", "Older", null, 1, 0, true,
            listOf("Text reference · README.md · 100 prepared characters","Selected skill instructions · Android"))
        store.appendMessage(one.id,AiConversationRole.ASSISTANT,"Not retained",contextReceipt = receipt)
        assertNull(store.latestContextReceipt("one",one.id))
        assertFalse(store.keepsContextReceipts("one"))
        store.setContextReceipts("one",true)
        assertTrue(store.keepsContextReceipts("one"))
        val result = store.appendMessage(one.id,AiConversationRole.ASSISTANT,"Retained",contextReceipt = receipt)
        store.close()
        store = AiConversationStore(context)
        assertEquals(AiSavedContextReceipt(result.id,receipt),store.latestContextReceipt("one",one.id))
        assertNull(store.latestContextReceipt("two",one.id))
        val fork = store.forkThread("one",one.id,result.id)
        assertNull(store.latestContextReceipt("one",fork.id))
        assertFalse(store.keepsContextReceipts("two"))
        store.setContextReceipts("one",false)
        assertNull(store.latestContextReceipt("one",one.id))
        assertEquals(0,store.readableDatabase.rawQuery("SELECT count(*) FROM context_receipts",null).use { it.moveToFirst(); it.getInt(0) })
        store.setContextReceipts("one",true)
        assertNull(store.latestContextReceipt("one",one.id))
        store.appendMessage(one.id,AiConversationRole.ASSISTANT,"New receipt",contextReceipt=receipt)
        store.deleteThread(one.id)
        assertEquals(0,store.readableDatabase.rawQuery("SELECT count(*) FROM context_receipts",null).use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun latestComparisonPreviewIsScopedRetainedAndNotReplayable() {
        val thread = store.createThread("one")
        val options = listOf(AiComparisonReply("Design", "Use a compact toolbar"),
            AiComparisonReply("Review", "Compare accessibility"))
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Old comparison",comparisonReplies = options)
        val newest = store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"New comparison",comparisonReplies = options)
        store.close()
        store = AiConversationStore(context)
        assertEquals(AiComparisonReview(newest.id,options),store.latestComparisonReview("one",thread.id))
        assertNull(store.latestComparisonReview("two",thread.id))
        val branch = store.forkThread("one",thread.id,newest.id)
        assertNull(store.latestComparisonReview("one",branch.id))
        assertEquals(1,store.readableDatabase.rawQuery("SELECT count(*) FROM comparison_reviews",null).use { it.moveToFirst(); it.getInt(0) })
        store.deleteThread(thread.id)
        assertNull(store.latestComparisonReview("one",thread.id))
        assertEquals(0,store.readableDatabase.rawQuery("SELECT count(*) FROM comparison_reviews",null).use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun pairedComparisonEvidencePersistsOnlyOnExactOriginalReview() {
        val thread=store.createThread("comparison-test")
        val original=store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Two proposals",comparisonReplies=listOf(
            AiComparisonReply("A","Patch A"),AiComparisonReply("B","Patch B")))
        val left=AiComparisonTestEvidence("a".repeat(40),"b".repeat(64),"c".repeat(64),1,"0",123)
        val right=left.copy(patchSha256="d".repeat(64),candidateExit="1")
        assertFailsWith<IllegalStateException> {
            store.saveComparisonTestPair("wrong-workspace",thread.id,original.id,0,left,1,right)
        }
        store.saveComparisonTestPair("comparison-test",thread.id,original.id,0,left,1,right)
        store.close()
        store=AiConversationStore(context)
        val saved=assertNotNull(store.latestComparisonReview("comparison-test",thread.id))
        assertEquals(left,saved.replies[0].testEvidence)
        assertEquals(right,saved.replies[1].testEvidence)
        val fork=store.forkThread("comparison-test",thread.id,original.id)
        assertNull(store.latestComparisonReview("comparison-test",fork.id))
        store.deleteThread(thread.id)
        assertNull(store.latestComparisonReview("comparison-test",thread.id))
    }

    @Test fun interruptedRequestUsageIsRecordedWithoutSyntheticAnswerInContext() {
        val thread=store.createThread("interrupted-usage")
        val user=store.appendMessage(thread.id,AiConversationRole.USER,"Retry this prompt")
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,INTERRUPTED_USAGE_NOTICE,
            providerId="openai",modelId="model",estimatedInputTokens=30,agentUsage=listOf(
                AiAgentUsage("Chat request · interrupted","openai","model",AiTokenUsage(25,5,estimatedCostUsd=.003),30)))
        val report=store.usageReport("interrupted-usage")
        assertTrue(report.contains("Chat request · interrupted"))
        assertTrue(report.contains("USD 0.00300 for 1/1 requests"))
        assertFalse(store.buildHistoryContext(thread.id).contains(INTERRUPTED_USAGE_NOTICE))
        assertFalse(store.buildHistoryContext(thread.id,retryingMessage=user.id).contains("Retry this prompt"))
        assertEquals(2,store.loadMessages(thread.id).size)
    }

    @Test fun versionTenMigrationPreservesTranscriptBeforeAddingComparisonPreviewTable() {
        val old = store.createThread("migration-ten")
        store.appendMessage(old.id,AiConversationRole.USER,"Existing note")
        store.writableDatabase.execSQL("DROP TABLE comparison_reviews")
        store.writableDatabase.execSQL("DROP TABLE context_receipts")
        store.writableDatabase.execSQL("DROP TABLE workspace_context_receipts")
        store.writableDatabase.version = 10
        store.close()
        store = AiConversationStore(context)
        assertEquals(11,store.readableDatabase.version)
        assertEquals("Existing note",store.loadMessages(old.id).single().content)
        assertNull(store.latestComparisonReview("migration-ten",old.id))
        assertFalse(store.keepsContextReceipts("migration-ten"))
        assertNull(store.latestContextReceipt("migration-ten",old.id))
    }

    @Test fun versionEightConversationsOpenWithoutLosingMessagesWhenUsageTableIsAdded() {
        val thread = store.createThread("migration")
        store.appendMessage(thread.id,AiConversationRole.USER,"Preserve this")
        store.writableDatabase.execSQL("DROP TABLE agent_usage")
        store.writableDatabase.execSQL("DROP TABLE pruned_user_memory")
        store.writableDatabase.execSQL("DROP TABLE workspace_user_memory")
        store.writableDatabase.version = 8
        store.close()
        store = AiConversationStore(context)
        assertEquals("Preserve this",store.loadMessages(thread.id).single().content)
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Saved",agentUsage = listOf(
            AiAgentUsage("Reviewer","test","test",null,3)))
        assertTrue(store.usageReport("migration").contains("Reviewer · test / test"))
    }

    @Test fun olderUserMemoryIsOptInBoundedAndDeletedWithoutCopyingToForks() {
        val thread = store.createThread("archive-project")
        assertFalse(store.keepsOlderUserExcerpts("archive-project"))
        store.appendMessage(thread.id,AiConversationRole.USER,"Earlier objective",nowEpochMillis = 1)
        repeat(200) { index ->
            store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Old reply $index",nowEpochMillis = index + 2L)
        }
        assertTrue(store.olderUserExcerpts("archive-project",thread.id).isEmpty())
        store.setOlderUserExcerpts("archive-project",true)
        store.appendMessage(thread.id,AiConversationRole.USER,"Always preserve the editor docs.",nowEpochMillis = 201L)
        store.appendMessage(thread.id,AiConversationRole.USER,"~~~kotlin\nprivate code\n~~~",nowEpochMillis = 202L)
        repeat(200) { index ->
            store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"New reply $index",nowEpochMillis = index + 203L)
        }
        assertEquals(listOf("Always preserve the editor docs."),store.olderUserExcerpts("archive-project",thread.id))
        assertTrue(store.olderUserExcerpts("unrelated",thread.id).isEmpty())
        assertFalse(store.loadMessages(thread.id).any { it.content.contains("preserve the editor") })
        val branch = store.forkThread("archive-project",thread.id,store.loadMessages(thread.id).last().id)
        assertTrue(store.olderUserExcerpts("archive-project",branch.id).isEmpty())
        store.setOlderUserExcerpts("archive-project",false)
        assertFalse(store.keepsOlderUserExcerpts("archive-project"))
        store.setOlderUserExcerpts("archive-project",true)
        assertTrue(store.olderUserExcerpts("archive-project",thread.id).isEmpty())
    }

    @Test fun existingVersionNineChatsMigrateWithOlderMemoryOff() {
        val old = store.createThread("migration-nine")
        store.appendMessage(old.id,AiConversationRole.USER,"Existing note")
        store.writableDatabase.execSQL("DROP TABLE pruned_user_memory")
        store.writableDatabase.execSQL("DROP TABLE workspace_user_memory")
        store.writableDatabase.version = 9
        store.close()
        store = AiConversationStore(context)
        assertEquals(11,store.readableDatabase.version)
        assertFalse(store.keepsOlderUserExcerpts("migration-nine"))
        assertEquals("Existing note",store.loadMessages(old.id).single().content)
    }

    @Test fun aSavedWorkspaceTaskStaysPrivateAndHasReversibleCompletion() {
        val task = store.saveWorkspaceTask("one", "Check CI")
        assertEquals(listOf(task), store.loadWorkspaceTasks("one"))
        assertTrue(store.loadWorkspaceTasks("two").isEmpty())
        assertFalse(store.setWorkspaceTaskCompleted("two", task.id, true))
        assertTrue(store.setWorkspaceTaskCompleted("one", task.id, true))
        assertTrue(store.loadWorkspaceTasks("one").single().completed)
        assertTrue(store.setWorkspaceTaskCompleted("one", task.id, false))
        assertFalse(store.deleteWorkspaceTask("two", task.id))
        assertFalse(store.loadWorkspaceTasks("one").single().completed)
        assertTrue(store.deleteWorkspaceTask("one", task.id))
        assertTrue(store.loadWorkspaceTasks("one").isEmpty())
    }

    @Test fun forkCopiesOnlyTheChosenPrefixWithoutBillingOrReplayingActions() {
        val source = store.createThread("project", "Source")
        val id = source.id
        store.appendMessage(id, AiConversationRole.USER, "original goal", nowEpochMillis = 100)
        val point = store.appendMessage(
            id, AiConversationRole.ASSISTANT, "original answer", providerId = "sample",
            nowEpochMillis = 100, durationMillis = 750, estimatedInputTokens = 10,
            activity = listOf(MessageActivity(ActivityKind.EDITED, "Source.kt")),
        )
        store.appendMessage(id, AiConversationRole.USER, "later turn", nowEpochMillis = 100)
        val originalUsage = store.usageReport("project")
        assertTrue(runCatching { store.forkThread("different", id, point.id) }.isFailure)
        assertTrue(runCatching { store.forkThread("project", id, Long.MAX_VALUE) }.isFailure)
        val fork = store.forkThread("project", id, point.id)
        assertEquals("Branch: Source", fork.title)
        assertEquals(2, fork.messageCount)
        val copied = store.loadMessages(fork.id)
        assertEquals(listOf("original goal", "original answer"), copied.map { it.content })
        assertTrue(copied.none { it.id == point.id })
        assertTrue(copied.all { it.inherited && it.activity.isEmpty() && it.durationMillis == null })
        assertEquals(originalUsage, store.usageReport("project"))
        store.appendMessage(fork.id, AiConversationRole.USER, "independent")
        assertEquals(listOf("original goal", "original answer", "later turn"), store.loadMessages(id).map { it.content })
        store.deleteThread(id)
        assertEquals(3, store.loadMessages(fork.id).size)
        assertFalse(store.loadMessages(fork.id).last().inherited)
    }

    @Test fun compactHistoryKeepsRecentDecisionsAndUsageIsScoped() {
        val id = store.createThread("project").id
        repeat(11) { store.appendMessage(id,AiConversationRole.USER,"older text ".repeat(520)) }
        store.appendMessage(id,AiConversationRole.ASSISTANT,"latest text ".repeat(500) + "ship this decision",
            providerId="qwen-local",modelId="qwen2.5-coder:1.5b",usage=AiTokenUsage(42,10,52,0,0.0))
        val context = store.buildHistoryContext(id)
        assertTrue(context.length <= 16000)
        assertTrue(context.contains("ship this decision"))
        assertTrue(store.usageReport("project").contains("42 in · 10 out"))
        assertFalse(store.usageReport("another").contains("qwen-local"))
    }

    @Test
    fun retryExcludesOnlyThePendingPromptFromHistory() {
        val id = store.createThread("retry").id
        store.appendMessage(id, AiConversationRole.USER, "First turn")
        val first = store.appendMessage(id, AiConversationRole.ASSISTANT, "Answer")
        val last = store.appendMessage(id, AiConversationRole.USER, "Try again")
        val context = store.buildHistoryContext(id, retryingMessage = last.id)
        assertFalse(context.contains("Try again"))
        assertTrue(context.contains("Answer"))
        assertTrue(store.buildHistoryContext(id, retryingMessage = first.id).contains("Try again"))
        assertEquals(3, store.loadMessages(id).size)
    }

    @Test
    fun savesMessagesAndBuildsBoundedHistoryContext() {
        val thread = store.createThread("workspace-one")
        store.appendMessage(thread.id, AiConversationRole.USER, "Create a login screen")
        store.appendMessage(
            thread.id,
            AiConversationRole.ASSISTANT,
            "Summary: created a login proposal",
            providerId = "anthropic",
            modelId = "claude-example",
            durationMillis = 1_500L,
            estimatedInputTokens = 800L,
        )

        val messages = store.loadMessages(thread.id)
        assertEquals(2, messages.size)
        assertEquals(AiConversationRole.USER, messages[0].role)
        assertEquals(AiConversationRole.ASSISTANT, messages[1].role)
        assertEquals(1_500L, messages[1].durationMillis)
        assertEquals("claude-example", messages[1].modelId)

        val history = store.buildHistoryContext(thread.id)
        assertTrue(history.contains("Create a login screen"))
        assertTrue(history.contains("created a login proposal"))
        assertTrue(history.contains("reference only"))
        assertTrue(history.length <= 16_000)
    }

    @Test
    fun editingUserMessageRemovesThatTurnAndAllLaterTurns() {
        val thread = store.createThread("workspace-one")
        store.appendMessage(thread.id, AiConversationRole.USER, "First prompt")
        val firstAssistant = store.appendMessage(thread.id, AiConversationRole.ASSISTANT, "First answer")
        val editedPrompt = store.appendMessage(thread.id, AiConversationRole.USER, "Outdated second prompt")
        store.appendMessage(thread.id, AiConversationRole.ASSISTANT, "Outdated second answer")
        store.renameThread(thread.id, "Pinned database investigation")

        store.removeMessagesFrom(thread.id, editedPrompt.id)

        val remaining = store.loadMessages(thread.id)
        assertEquals(2, remaining.size)
        assertEquals(listOf(AiConversationRole.USER, AiConversationRole.ASSISTANT), remaining.map { it.role })
        assertEquals("First answer", remaining.last().content)
        assertEquals(2, store.getThread(thread.id)?.messageCount)
        assertEquals("Pinned database investigation", store.getThread(thread.id)?.title)

        assertFailsWith<IllegalArgumentException> {
            store.removeMessagesFrom(thread.id, firstAssistant.id)
        }
    }

    @Test
    fun keepsCustomThreadTitleWhenFirstUserMessageArrives() {
        val thread = store.createThread("workspace-one", "My chosen title")
        store.appendMessage(thread.id, AiConversationRole.USER, "First user message")

        assertEquals("My chosen title", store.getThread(thread.id)?.title)
    }

    @Test
    fun searchesOnlyWithinRequestedWorkspace() {
        val first = store.createThread("workspace-one", "Alpha thread")
        store.appendMessage(first.id, AiConversationRole.USER, "Configure a Kotlin compiler")

        val second = store.createThread("workspace-two", "Beta thread")
        store.appendMessage(second.id, AiConversationRole.USER, "Configure a Rust compiler")

        val titleMatches = store.listThreads("workspace-one", "alpha")
        assertEquals(listOf(first.id), titleMatches.map { it.id })

        val messageMatches = store.listThreads("workspace-one", "Kotlin compiler")
        assertEquals(listOf(first.id), messageMatches.map { it.id })

        assertTrue(store.listThreads("workspace-one", "Rust compiler").isEmpty())
        assertTrue(store.listThreads("workspace-two", "Rust compiler").any { it.id == second.id })
    }

    @Test
    fun renamesAndDeletesThreadAndCascadesMessages() {
        val thread = store.createThread("workspace-one")
        store.appendMessage(thread.id, AiConversationRole.USER, "A conversation to remove")

        store.renameThread(thread.id, "  Updated   title  ", nowEpochMillis = 500L)
        val renamed = store.getThread(thread.id)
        assertNotNull(renamed)
        assertEquals("Updated title", renamed.title)
        assertEquals(500L, renamed.updatedAtEpochMillis)

        store.deleteThread(thread.id)
        assertNull(store.getThread(thread.id))
        assertTrue(store.loadMessages(thread.id).isEmpty())
    }

    @Test
    fun exportsMessagesAndMetadataWithoutCredentialFields() {
        val thread = store.createThread("workspace-one", "Export test")
        store.appendMessage(
            thread.id,
            AiConversationRole.USER,
            "Make a file browser",
            providerId = "openrouter",
            modelId = "model-id",
        )
        val exported = store.exportThread(thread.id)

        assertTrue(exported.contains("astracode-ai-conversation"))
        assertTrue(exported.contains("Export test"))
        assertTrue(exported.contains("openrouter"))
        assertTrue(exported.contains("model-id"))
        assertFalse(exported.contains("api_key"))
        assertFalse(exported.contains("password"))
        assertFalse(exported.contains("Bearer "))
        assertFalse(exported.contains("sk-"))
    }

    @Test
    fun capsStoredMessageCountPerThread() {
        val thread = store.createThread("workspace-one")
        repeat(205) { index ->
            store.appendMessage(
                thread.id,
                AiConversationRole.USER,
                "Message " + index,
                nowEpochMillis = index.toLong() + 1L,
            )
        }

        val saved = store.getThread(thread.id)
        assertNotNull(saved)
        assertEquals(200, saved.messageCount)
        val messages = store.loadMessages(thread.id)
        assertEquals(200, messages.size)
        assertTrue(messages.first().content.contains("Message 5"))
        assertTrue(messages.last().content.contains("Message 204"))
    }

    @Test
    fun normalizesLongOrBlankThreadTitles() {
        val blank = store.createThread("workspace-one", "   ")
        assertEquals("New conversation", blank.title)

        val longTitle = store.createThread("workspace-one", "x".repeat(120))
        assertEquals(80, longTitle.title.length)
    }

    @Test
    fun activityPersistsWithoutEnteringHistoryOrOtherThreads() {
        val thread = store.createThread("one")
        val other = store.createThread("two")
        val answer = store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Review",
            activity = listOf(MessageActivity(ActivityKind.PROPOSED,"src/Changed.kt")))
        val edit = MessageActivity(ActivityKind.EDITED,"src/Changed.kt",12)
        store.addActivity(other.id,answer.id,listOf(edit),true)
        assertEquals(answer,store.loadMessages(thread.id).single())
        store.addActivity(thread.id,answer.id,listOf(edit),true)
        assertEquals(listOf(edit),store.loadMessages(thread.id).single().activity)
        assertFalse(store.buildHistoryContext(thread.id).contains("Changed.kt"))
        store.deleteThread(thread.id)
        store.addActivity(thread.id,answer.id,listOf(edit))
        assertNull(store.getThread(thread.id))
    }

    @Test
    fun migrationAddsUsageToRealVersionThreeColumns() {
        val thread = store.createThread("migration", "Activity")
        val original = store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Saved reply",
            estimatedInputTokens = 17L, activity = listOf(MessageActivity(ActivityKind.READ,"app.kt")))
        store.writableDatabase.apply {
            execSQL("DROP TABLE agent_usage")
            execSQL("DROP TABLE pruned_user_memory")
            execSQL("DROP TABLE workspace_user_memory")
            execSQL("DROP TABLE activity_pages")
            execSQL("ALTER TABLE messages RENAME TO prior_messages")
            execSQL("""CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL,
                provider_id TEXT, model_id TEXT, created_at INTEGER NOT NULL, duration_ms INTEGER,
                estimated_input_tokens INTEGER, activity TEXT,
                FOREIGN KEY(thread_id) REFERENCES conversations(id) ON DELETE CASCADE
            )""".trimIndent())
            execSQL("""INSERT INTO messages SELECT id, thread_id, role, content, provider_id,
                model_id, created_at, duration_ms, estimated_input_tokens, activity FROM prior_messages""")
            execSQL("DROP TABLE prior_messages")
            version = 3
        }
        store.close()
        store = AiConversationStore(context)
        assertEquals(11, store.readableDatabase.version)
        assertEquals(original,store.loadMessages(thread.id).single())
        val usage = AiTokenUsage(inputTokens = 41L,outputTokens = 23L)
        store.writableDatabase.execSQL("UPDATE messages SET input_tokens=41, output_tokens=23")
        val updated = store.loadMessages(thread.id).single()
        assertEquals(usage.inputTokens,updated.inputTokens)
        assertEquals(usage.outputTokens,updated.outputTokens)
        store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Comparison after migration",agentUsage = listOf(
            AiAgentUsage("Migrated reviewer","test","test",null,12)))
        assertTrue(store.usageReport("migration").contains("Migrated reviewer · test / test"))
    }

    @Test
    fun migrationAndPagingKeepEveryGeneratedPathAndCascadeDeletes() {
        val thread = store.createThread("multi-file")
        val first = store.appendMessage(thread.id, AiConversationRole.ASSISTANT, "Changed files",
            activity = listOf(MessageActivity(ActivityKind.CREATED, "first.txt")))
        store.writableDatabase.apply {
            execSQL("DROP TABLE agent_usage")
            execSQL("DROP TABLE pruned_user_memory")
            execSQL("DROP TABLE workspace_user_memory")
            execSQL("DROP TABLE activity_pages")
            version = 4
        }
        store.close()
        store = AiConversationStore(context)
        val batch = List(235) { MessageActivity(ActivityKind.CREATED, "dir/file-$it.txt") }
        store.addActivity(thread.id, first.id, batch)
        val next = store.appendMessage(thread.id, AiConversationRole.ASSISTANT, "Another batch", activity = batch)
        val loaded = store.loadMessages(thread.id)
        assertEquals(first.activity + batch, loaded.first().activity)
        assertEquals(batch, next.activity)
        assertEquals(next, loaded.last())
        store.deleteThread(thread.id)
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM activity_pages", null).use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
    }

    @Test
    fun databaseMigrationKeepsExistingThreadsAndMessages() {
        val thread = store.createThread("old", "Old version")
        val original = store.appendMessage(thread.id, AiConversationRole.USER, "Existing content")
        store.writableDatabase.apply {
            execSQL("DROP TABLE agent_usage")
            execSQL("DROP TABLE pruned_user_memory")
            execSQL("DROP TABLE workspace_user_memory")
            execSQL("DROP TABLE ai_recovery")
            version = 1
        }
        store.close()
        store = AiConversationStore(context)
        assertEquals(11, store.readableDatabase.version)
        assertEquals(original, store.loadMessages(thread.id).single())
        assertEquals("old", store.getThread(thread.id)?.workspaceId)
        assertNull(AiRecovery(store).load("old"))
    }
}
