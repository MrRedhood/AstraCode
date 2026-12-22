package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiConversationThread
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class PairedChatCheckpoint(
    val revision: String, val threadId: String, val messageId: Long, val title: String,
    val at: Long, val fileCount: Int,
)

internal data class PairedChatRestore(
    val marker: PairedChatCheckpoint, val reviewFingerprint: String, val edits: List<Revision>,
    val preservedLaterPaths: Int,
)

/** Explicitly-created local source coverage, independent from the tool engine's automatic recovery slot. */
internal class PairedChatCheckpoints(
    private val workspace: String, private val storage: WorkspaceStorage, private val records: ProjectRecords,
    private val queue: Mutex, private val checkReady: () -> Unit, private val refresh: (Map<String,ActivityKind>) -> Unit,
) {
    private companion object {
        const val Slot = "chat-source-checkpoint"
        const val Pending = "chat-source-restore-pending"
        const val FileKey = "file:"
    }

    private fun marker(saved: Map<String,String>): PairedChatCheckpoint? {
        if (saved.isEmpty()) return null
        val revision = saved.getValue("revision")
        require(UUID.fromString(revision).toString() == revision)
        val id = saved.getValue("thread")
        require(id.isNotBlank() && id.length <= 80)
        return PairedChatCheckpoint(revision,id,saved.getValue("message").toLong(),saved.getValue("title"),
            saved.getValue("at").toLong(),saved.keys.count { it.startsWith(FileKey) })
    }

    suspend fun read(): PairedChatCheckpoint? = withContext(Dispatchers.IO) { marker(records.read(Slot)) }
    suspend fun hasPendingRestore(): Boolean = withContext(Dispatchers.IO) { records.read(Pending).isNotEmpty() }

    suspend fun create(store: AiConversationStore, thread: AiConversationThread, message: Long): PairedChatCheckpoint =
        queue.withLock {
            checkReady()
            require(storage is FileManagementSystem && thread.workspaceId == workspace)
            withContext(Dispatchers.IO) {
                check(records.read(Pending).isEmpty()) { "Finish or discard the interrupted restore first." }
                require(store.getThread(thread.id)?.workspaceId == workspace &&
                    store.loadMessages(thread.id).any { it.id == message }) { "The conversation point is no longer available." }
                val files = projectSources(storage)
                val data = files.mapKeys { FileKey + it.key } + mapOf(
                    "revision" to UUID.randomUUID().toString(),"thread" to thread.id,"message" to message.toString(),
                    "title" to cleaned(thread.title).filterNot(Char::isISOControl).take(80),
                    "at" to System.currentTimeMillis().toString(),
                )
                records.save(Slot,data)
                requireNotNull(marker(data))
            }
        }

    suspend fun preview(expected: PairedChatCheckpoint, recoverLater: Boolean): PairedChatRestore =
        queue.withLock {
            checkReady()
            withContext(Dispatchers.IO) {
                check(records.read(Pending).isEmpty()) { "Finish or discard the interrupted restore first." }
                val data = records.read(Slot)
                check(marker(data)?.revision == expected.revision) { "The checkpoint changed. Open it again." }
                val original = data.filterKeys { it.startsWith(FileKey) }.mapKeys { it.key.removePrefix(FileKey) }
                val now = projectSources(storage)
                val later = now.keys - original.keys
                val destination = if (recoverLater) original else original + now.filterKeys { it in later }
                PairedChatRestore(expected,sourceFingerprint(now),sourceChanges(now,destination),
                    if (recoverLater) 0 else later.size)
            }
        }

    private suspend fun finishVerifiedRestore(store: AiConversationStore, data: Map<String,String>): AiConversationThread {
        check(records.read("pending").isEmpty()) { "Finish project recovery before completing this chat restore." }
        val actual = sourceFingerprint(projectSources(storage))
        check(actual == data.getValue("after")) {
            if (actual == data.getValue("before")) "Source changes did not finish. Discard this attempt and review the restore again."
            else "Source files changed after the restore began. Review them before discarding this interrupted attempt."
        }
        val fork = store.finishPairedSourceFork(workspace,data.getValue("thread"),data.getValue("message").toLong(),
            data.getValue("branch"))
        records.save(Pending,emptyMap())
        return fork
    }

    private fun publishRestore(data: Map<String,String>) {
        val changed = data.filterKeys { it.startsWith(FileKey) }.mapKeys { it.key.removePrefix(FileKey) }
            .mapValues { ActivityKind.valueOf(it.value) }
        if (changed.isNotEmpty()) runCatching { refresh(changed) }
    }

    suspend fun restore(store: AiConversationStore, plan: PairedChatRestore): AiConversationThread =
        queue.withLock {
            checkReady()
            withContext(NonCancellable) {
                val (fork,journal) = withContext(Dispatchers.IO) {
                    check(records.read(Pending).isEmpty()) { "Finish or discard the interrupted restore first." }
                    check(records.read("pending").isEmpty()) { "Finish project recovery before restoring." }
                    check(marker(records.read(Slot))?.revision == plan.marker.revision) { "The checkpoint changed. Open it again." }
                    val source = projectSources(storage)
                    check(sourceFingerprint(source) == plan.reviewFingerprint) {
                        "Saved source files changed after review. Preview the restore again."
                    }
                    require(store.getThread(plan.marker.threadId)?.workspaceId == workspace &&
                        store.loadMessages(plan.marker.threadId).any { it.id == plan.marker.messageId }) {
                        "The saved conversation point is no longer available."
                    }
                    val after = source.toMutableMap()
                    for (edit in plan.edits) {
                        val text = edit.after
                        if (text == null) after.remove(edit.path) else after[edit.path] = text
                    }
                    val data = plan.edits.associate { edit ->
                        FileKey + edit.path to when {
                            edit.after == null -> ActivityKind.REMOVED.name
                            edit.before == null -> ActivityKind.CREATED.name
                            else -> ActivityKind.EDITED.name
                        }
                    } + mapOf(
                        "before" to plan.reviewFingerprint,"after" to sourceFingerprint(after),
                        "branch" to UUID.randomUUID().toString(),"thread" to plan.marker.threadId,"message" to plan.marker.messageId.toString(),
                    )
                    records.save(Pending,data)
                    if (plan.edits.isNotEmpty()) applyRevisions(storage,records,plan.edits)
                    finishVerifiedRestore(store,data) to data
                }
                publishRestore(journal)
                fork
            }
        }

    suspend fun resumeRestore(store: AiConversationStore): AiConversationThread = queue.withLock {
        checkReady()
        withContext(NonCancellable) {
            val (fork,journal) = withContext(Dispatchers.IO) {
                val data = records.read(Pending)
                require(data.isNotEmpty()) { "No interrupted restore to finish." }
                finishVerifiedRestore(store,data) to data
            }
            publishRestore(journal)
            fork
        }
    }

    suspend fun discardRestore() = queue.withLock {
        checkReady()
        withContext(Dispatchers.IO) {
            check(records.read("pending").isEmpty()) { "Finish project recovery before discarding this restore record." }
            records.save(Pending,emptyMap())
        }
    }

    suspend fun remove(expectedRevision: String) = queue.withLock {
        withContext(Dispatchers.IO) {
            check(records.read(Pending).isEmpty()) { "Finish or discard the interrupted restore first." }
            if (marker(records.read(Slot))?.revision != expectedRevision) return@withContext false
            records.save(Slot,emptyMap())
            true
        }
    }

    suspend fun forgetForThread(threadId: String) = queue.withLock {
        withContext(Dispatchers.IO) {
            check(records.read(Pending)["thread"] != threadId) { "Finish or discard the interrupted restore before deleting this chat." }
            if (marker(records.read(Slot))?.threadId == threadId) records.save(Slot,emptyMap())
        }
    }
}
