package com.astracode.connectors

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AiConversationRole(val wireValue: String) {
    USER("user"),
    ASSISTANT("assistant"),
    SYSTEM("system");

    companion object {
        fun fromWireValue(value: String): AiConversationRole =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

data class AiConversationThread(
    val id: String,
    val workspaceId: String,
    val title: String,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val messageCount: Int,
)

data class AiConversationMessage(
    val id: Long,
    val threadId: String,
    val role: AiConversationRole,
    val content: String,
    val providerId: String?,
    val modelId: String?,
    val createdAtEpochMillis: Long,
    val durationMillis: Long?,
    val estimatedInputTokens: Long?,
    val activity: List<MessageActivity> = emptyList(),
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
)

/**
 * Workspace-scoped local conversation storage.
 *
 * Only conversation text and non-secret request metadata are persisted here.
 * Provider credentials remain in ApiKeyVault.
 */
class AiConversationStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
), java.io.Closeable {
    // The API 26 platform helper has close() but does not implement AutoCloseable.
    override fun close() = super<SQLiteOpenHelper>.close()

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY NOT NULL,
                workspace_id TEXT NOT NULL,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX conversations_workspace_updated
            ON conversations(workspace_id, updated_at DESC)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                thread_id TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                provider_id TEXT,
                model_id TEXT,
                created_at INTEGER NOT NULL,
                duration_ms INTEGER,
                estimated_input_tokens INTEGER,
                input_tokens INTEGER,
                output_tokens INTEGER,
                cost_usd REAL,
                activity TEXT,
                FOREIGN KEY(thread_id) REFERENCES conversations(id) ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX messages_thread_created ON messages(thread_id, created_at, id)")
        AiRecovery.create(db)
        createActivityPages(db)
    }

    // Keep each SQLite cursor row small even when one command generates hundreds of files.
    private fun createActivityPages(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS activity_pages (
            message_id INTEGER NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
            page INTEGER NOT NULL, events TEXT NOT NULL, PRIMARY KEY(message_id, page)
        )""")
    }

    private fun writeActivity(db: SQLiteDatabase, id: Long, events: List<MessageActivity>) {
        db.delete("activity_pages", "message_id=?", arrayOf(id.toString()))
        val first = if (events.size <= PAGE_SIZE) MessageActivity.encode(events) else {
            events.chunked(PAGE_SIZE).forEachIndexed { page, chunk ->
                db.insertOrThrow("activity_pages", null, ContentValues().apply {
                    put("message_id", id)
                    put("page", page)
                    put("events", MessageActivity.encode(chunk))
                })
            }
            PAGED
        }
        db.update("messages", ContentValues().apply { put("activity", first) }, "id=?", arrayOf(id.toString()))
    }

    private fun readActivity(db: SQLiteDatabase, id: Long, value: String?): List<MessageActivity> {
        if (value != PAGED) return MessageActivity.decode(value)
        return db.query("activity_pages", arrayOf("events"), "message_id=?", arrayOf(id.toString()),
            null, null, "page").use { cursor ->
            buildList { while (cursor.moveToNext()) addAll(MessageActivity.decode(cursor.getString(0))) }
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion in 1..5 && newVersion == 6)
        createActivityPages(db)
        if (oldVersion == 1) AiRecovery.create(db)
        val missing = db.rawQuery("SELECT * FROM messages LIMIT 0", null).use { it.getColumnIndex("activity") == -1 }
        for (column in listOf("input_tokens","output_tokens")) {
            if (db.rawQuery("SELECT * FROM messages LIMIT 0",null).use { it.getColumnIndex(column) < 0 }) {
                db.execSQL("ALTER TABLE messages ADD COLUMN $column INTEGER")
            }
        }
        if (db.rawQuery("SELECT * FROM messages LIMIT 0",null).use { it.getColumnIndex("cost_usd") < 0 })
            db.execSQL("ALTER TABLE messages ADD COLUMN cost_usd REAL")
        if (missing) db.execSQL("ALTER TABLE messages ADD COLUMN activity TEXT")
    }

    fun createThread(
        workspaceId: String,
        title: String = DEFAULT_TITLE,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): AiConversationThread {
        validateWorkspaceId(workspaceId)
        val normalizedTitle = normalizeTitle(title)
        val id = UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put("id", id)
            put("workspace_id", workspaceId)
            put("title", normalizedTitle)
            put("created_at", nowEpochMillis)
            put("updated_at", nowEpochMillis)
        }
        writableDatabase.insertOrThrow("conversations", null, values)
        return AiConversationThread(id, workspaceId, normalizedTitle, nowEpochMillis, nowEpochMillis, 0)
    }

    fun getThread(threadId: String): AiConversationThread? {
        readableDatabase.query(
            "conversations",
            THREAD_COLUMNS,
            "id = ?",
            arrayOf(threadId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return cursor.toThread(5)
        }
    }

    fun listThreads(
        workspaceId: String,
        searchQuery: String = "",
        limit: Int = MAX_LISTED_THREADS,
    ): List<AiConversationThread> {
        validateWorkspaceId(workspaceId)
        require(limit in 1..MAX_LISTED_THREADS)
        val search = searchQuery.trim()
        val where = if (search.isBlank()) {
            "c.workspace_id = ?"
        } else {
            "c.workspace_id = ? AND (" +
                "instr(lower(c.title), lower(?)) > 0 OR EXISTS (" +
                "SELECT 1 FROM messages m WHERE m.thread_id = c.id AND instr(lower(m.content), lower(?)) > 0))"
        }
        val args = if (search.isBlank()) {
            arrayOf(workspaceId)
        } else {
            arrayOf(workspaceId, search, search)
        }
        val sql = """
            SELECT c.id, c.workspace_id, c.title, c.created_at, c.updated_at,
                (SELECT COUNT(*) FROM messages m WHERE m.thread_id = c.id) AS message_count
            FROM conversations c
            WHERE $where
            ORDER BY c.updated_at DESC
            LIMIT ?
        """.trimIndent()
        val selectionArgs = args + limit.toString()
        val results = mutableListOf<AiConversationThread>()
        readableDatabase.rawQuery(sql, selectionArgs).use { cursor ->
            while (cursor.moveToNext()) results += cursor.toThread(5)
        }
        return results
    }

    fun renameThread(threadId: String, title: String, nowEpochMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("title", normalizeTitle(title))
            put("updated_at", nowEpochMillis)
        }
        check(writableDatabase.update("conversations", values, "id = ?", arrayOf(threadId)) == 1) {
            "Conversation was not found"
        }
    }

    /**
     * Removes a user message and every later turn so the user can edit and
     * resubmit it without retaining an assistant answer to the old prompt.
     */
    fun removeMessagesFrom(threadId: String, messageId: Long) {
        val db = writableDatabase
        val role = db.query(
            "messages",
            arrayOf("role"),
            "thread_id = ? AND id = ?",
            arrayOf(threadId, messageId.toString()),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) {
                throw IllegalArgumentException("Conversation message was not found")
            }
            AiConversationRole.fromWireValue(cursor.getString(0))
        }
        require(role == AiConversationRole.USER) {
            "Only a user message can be edited or used to remove later turns"
        }

        val firstUserMessageId = db.rawQuery(
            "SELECT id FROM messages WHERE thread_id = ? AND role = ? ORDER BY id ASC LIMIT 1",
            arrayOf(threadId, AiConversationRole.USER.wireValue),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
        val existingTitle = getThread(threadId)?.title
            ?: throw IllegalArgumentException("Conversation was not found")

        db.beginTransaction()
        try {
            db.delete(
                "messages",
                "thread_id = ? AND id >= ?",
                arrayOf(threadId, messageId.toString()),
            )
            val updatedTitle = if (firstUserMessageId == messageId) {
                val firstUserMessage = db.rawQuery(
                    "SELECT content FROM messages WHERE thread_id = ? AND role = ? ORDER BY id ASC LIMIT 1",
                    arrayOf(threadId, AiConversationRole.USER.wireValue),
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                firstUserMessage?.let(::normalizeTitle) ?: DEFAULT_TITLE
            } else {
                existingTitle
            }
            val values = ContentValues().apply {
                put("title", updatedTitle)
                put("updated_at", System.currentTimeMillis())
            }
            check(db.update("conversations", values, "id = ?", arrayOf(threadId)) == 1) {
                "Conversation was not found"
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteThread(threadId: String) {
        check(writableDatabase.delete("conversations", "id = ?", arrayOf(threadId)) == 1) {
            "Conversation was not found"
        }
    }

    fun appendMessage(
        threadId: String,
        role: AiConversationRole,
        content: String,
        providerId: String? = null,
        modelId: String? = null,
        durationMillis: Long? = null,
        estimatedInputTokens: Long? = null,
        nowEpochMillis: Long = System.currentTimeMillis(),
        activity: List<MessageActivity> = emptyList(),
        usage: AiTokenUsage? = null,
    ): AiConversationMessage {
        require(content.isNotBlank()) { "Conversation messages cannot be empty" }
        require(content.length <= MAX_MESSAGE_CHARS) { "Conversation message is too large" }
        val safeContent = AiSecretRedactor.redact(content).content
        require(safeContent.isNotBlank()) { "Conversation messages cannot be empty after secret redaction" }
        require(durationMillis == null || durationMillis >= 0)
        require(estimatedInputTokens == null || estimatedInputTokens >= 0)
        val threadBeforeInsert = getThread(threadId)
            ?: throw IllegalArgumentException("Conversation was not found")
        val db = writableDatabase
        db.beginTransaction()
        val id: Long
        try {
            val values = ContentValues().apply {
                put("thread_id", threadId)
                put("role", role.wireValue)
                put("content", safeContent)
                putNullable("provider_id", providerId)
                putNullable("model_id", modelId)
                put("created_at", nowEpochMillis)
                putNullable("duration_ms", durationMillis)
                putNullable("estimated_input_tokens", estimatedInputTokens)
                putNullable("input_tokens", usage?.inputTokens)
                putNullable("output_tokens", usage?.outputTokens)
                usage?.estimatedCostUsd?.takeIf { it.isFinite() && it >= 0 }?.let { put("cost_usd",it) }
                if (activity.isNotEmpty() && activity.size <= PAGE_SIZE) put("activity", MessageActivity.encode(activity))
            }
            id = db.insertOrThrow("messages", null, values)
            if (activity.size > PAGE_SIZE) writeActivity(db, id, activity)
            val title = if (
                role == AiConversationRole.USER &&
                threadBeforeInsert.messageCount == 0 &&
                threadBeforeInsert.title == DEFAULT_TITLE
            ) {
                normalizeTitle(safeContent)
            } else {
                threadBeforeInsert.title
            }
            db.update(
                "conversations",
                ContentValues().apply {
                    put("title", title)
                    put("updated_at", nowEpochMillis)
                },
                "id = ?",
                arrayOf(threadId),
            )
            db.execSQL(
                """
                DELETE FROM messages
                WHERE thread_id = ? AND id NOT IN (
                    SELECT id FROM messages WHERE thread_id = ?
                    ORDER BY created_at DESC, id DESC LIMIT ?
                )
                """.trimIndent(),
                arrayOf<Any>(threadId, threadId, MAX_MESSAGES_PER_THREAD),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return AiConversationMessage(
            id = id,
            threadId = threadId,
            role = role,
            content = safeContent,
            providerId = providerId,
            modelId = modelId,
            createdAtEpochMillis = nowEpochMillis,
            durationMillis = durationMillis,
            estimatedInputTokens = estimatedInputTokens,
            inputTokens = usage?.inputTokens,
            outputTokens = usage?.outputTokens,
            activity = activity.map { it.safe() },
        )
    }

    /** Update only the originating assistant turn. A deleted turn is never resurrected. */
    fun addActivity(thread: String, id: Long, entries: List<MessageActivity>, applied: Boolean = false) {
        val db = writableDatabase
        val where = "id=? AND thread_id=? AND role='assistant'"
        val args = arrayOf(id.toString(),thread)
        db.beginTransaction()
        try {
            val previous = db.query("messages",arrayOf("activity"),where,args,null,null,null).use {
                if (!it.moveToFirst()) return
                readActivity(db, id, it.getString(0))
            }
            val keep = if (applied) previous.filterNot { it.kind == ActivityKind.PROPOSED } else previous
            writeActivity(db, id, keep + entries)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun usageReport(workspaceId: String): String = buildString {
        validateWorkspaceId(workspaceId)
        appendLine("Saved chat replies · ~ marks token estimates. Costs include priced replies only.")
        readableDatabase.rawQuery("""
            SELECT provider_id,model_id,COUNT(*),SUM(COALESCE(input_tokens,estimated_input_tokens,0)),
                SUM(COALESCE(output_tokens,(length(content)+3)/4)),COUNT(input_tokens),COUNT(output_tokens),
                SUM(cost_usd),COUNT(cost_usd)
            FROM messages m JOIN conversations c ON c.id=m.thread_id
            WHERE c.workspace_id=? AND m.role='assistant'
            GROUP BY provider_id,model_id ORDER BY COUNT(*) DESC LIMIT 50
        """.trimIndent(),arrayOf(workspaceId)).use { rows ->
            while (rows.moveToNext()) {
                val count = rows.getLong(2)
                appendLine((rows.getString(0) ?: "Unknown") + " / " + rows.getString(1) + " · $count replies")
                append(if (rows.getLong(5) < count) "~" else "").append(rows.getLong(3)).append(" in · ")
                append(if (rows.getLong(6) < count) "~" else "").append(rows.getLong(4)).append(" out")
                if (rows.isNull(7)) appendLine(" · no price data")
                else appendLine(" · USD " + String.format(java.util.Locale.US,"%.5f",rows.getDouble(7)) +
                    " for " + rows.getLong(8) + " replies")
            }
        }
    }

    fun loadMessages(threadId: String, limit: Int = MAX_MESSAGES_PER_THREAD): List<AiConversationMessage> {
        require(limit in 1..MAX_MESSAGES_PER_THREAD)
        val results = mutableListOf<AiConversationMessage>()
        readableDatabase.query(
            "messages",
            MESSAGE_COLUMNS,
            "thread_id = ?",
            arrayOf(threadId),
            null,
            null,
            "created_at DESC, id DESC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) results += cursor.toMessage()
        }
        return results.asReversed()
    }

    /**
     * Builds bounded historical context for the next request. The caller adds
     * the current user prompt separately, so it should call this before saving
     * that new prompt.
     */
    fun buildHistoryContext(
        threadId: String, maxMessages: Int = MAX_CONTEXT_MESSAGES, retryingMessage: Long? = null,
    ): String {
        require(maxMessages in 1..MAX_CONTEXT_MESSAGES)
        val loaded = loadMessages(threadId, maxMessages)
        val messages = if (retryingMessage != null && loaded.lastOrNull()?.id == retryingMessage &&
            loaded.last().role == AiConversationRole.USER) loaded.dropLast(1) else loaded
        if (messages.isEmpty()) return ""
        val output = StringBuilder()
        output.appendLine("Earlier conversation messages (reference only; the current task has priority):")
        // Keep recent requests intact and compress older turns to their opening and conclusion.
        messages.forEachIndexed { index,message ->
            val label = when (message.role) {
                AiConversationRole.USER -> "User"
                AiConversationRole.ASSISTANT -> "AstraCode assistant"
                AiConversationRole.SYSTEM -> "System"
            }
            val remaining = messages.size - index
            val budget = minOf(MAX_HISTORY_MESSAGE_CHARS,
                (MAX_HISTORY_CONTEXT_CHARS - output.length) / remaining - 28,
                if (remaining > 4) 480 else MAX_HISTORY_MESSAGE_CHARS).coerceAtLeast(48)
            val text = AiSecretRedactor.redact(message.content).content
            val excerpt = if (text.length <= budget) text else text.take(budget / 2) +
                "\n[…excerpt…]\n" + text.takeLast(budget / 2 - 16)
            output.append('[').append(label).appendLine(']')
            output.appendLine(excerpt)
        }
        if (output.length > MAX_HISTORY_CONTEXT_CHARS) {
            output.setLength(MAX_HISTORY_CONTEXT_CHARS)
        }
        return output.toString()
    }

    fun exportThread(threadId: String): String {
        val thread = getThread(threadId) ?: throw IllegalArgumentException("Conversation was not found")
        val messages = JSONArray()
        loadMessages(threadId).forEach { message ->
            messages.put(
                JSONObject()
                    .put("id", message.id)
                    .put("role", message.role.wireValue)
                    .put("content", AiSecretRedactor.redact(message.content).content)
                    .put("provider", message.providerId ?: JSONObject.NULL)
                    .put("model", message.modelId ?: JSONObject.NULL)
                    .put("created_at", message.createdAtEpochMillis)
                    .put("duration_ms", message.durationMillis ?: JSONObject.NULL)
                    .put("input_tokens",message.inputTokens ?: JSONObject.NULL)
                    .put("output_tokens",message.outputTokens ?: JSONObject.NULL)
                    .put("estimated_input_tokens", message.estimatedInputTokens ?: JSONObject.NULL),
            )
        }
        return JSONObject()
            .put("format", "astracode-ai-conversation")
            .put("version", 1)
            .put(
                "conversation",
                JSONObject()
                    .put("id", thread.id)
                    .put("workspace_id", thread.workspaceId)
                    .put("title", thread.title)
                    .put("created_at", thread.createdAtEpochMillis)
                    .put("updated_at", thread.updatedAtEpochMillis),
            )
            .put("messages", messages)
            .toString(2)
    }

    private fun normalizeTitle(value: String): String {
        val safeTitle = AiSecretRedactor.redact(value).content
        val title = safeTitle.trim().replace(Regex("\\s+"), " ").take(MAX_TITLE_CHARS)
        return title.ifBlank { DEFAULT_TITLE }
    }

    private fun validateWorkspaceId(value: String) {
        require(value.isNotBlank() && value.length <= MAX_WORKSPACE_ID_CHARS) {
            "A valid workspace ID is required"
        }
    }

    private fun ContentValues.putNullable(key: String, value: String?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullable(key: String, value: Long?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun android.database.Cursor.toThread(messageCountIndex: Int): AiConversationThread =
        AiConversationThread(
            id = getString(getColumnIndexOrThrow("id")),
            workspaceId = getString(getColumnIndexOrThrow("workspace_id")),
            title = getString(getColumnIndexOrThrow("title")),
            createdAtEpochMillis = getLong(getColumnIndexOrThrow("created_at")),
            updatedAtEpochMillis = getLong(getColumnIndexOrThrow("updated_at")),
            messageCount = getInt(messageCountIndex),
        )

    private fun android.database.Cursor.toMessage(): AiConversationMessage {
        fun nullableString(column: String): String? {
            val index = getColumnIndexOrThrow(column)
            return if (isNull(index)) null else getString(index)
        }
        fun nullableLong(column: String): Long? {
            val index = getColumnIndexOrThrow(column)
            return if (isNull(index)) null else getLong(index)
        }
        return AiConversationMessage(
            id = getLong(getColumnIndexOrThrow("id")),
            threadId = getString(getColumnIndexOrThrow("thread_id")),
            role = AiConversationRole.fromWireValue(getString(getColumnIndexOrThrow("role"))),
            content = getString(getColumnIndexOrThrow("content")),
            providerId = nullableString("provider_id"),
            modelId = nullableString("model_id"),
            createdAtEpochMillis = getLong(getColumnIndexOrThrow("created_at")),
            durationMillis = nullableLong("duration_ms"),
            inputTokens = nullableLong("input_tokens"),
            outputTokens = nullableLong("output_tokens"),
            estimatedInputTokens = nullableLong("estimated_input_tokens"),
            activity = readActivity(readableDatabase, getLong(getColumnIndexOrThrow("id")), nullableString("activity")),
        )
    }

    private companion object {
        const val DATABASE_NAME = "astracode_ai_conversations.db"
        const val DATABASE_VERSION = 6
        const val PAGED = "pages"
        const val PAGE_SIZE = 80
        const val DEFAULT_TITLE = "New conversation"
        const val MAX_WORKSPACE_ID_CHARS = 256
        const val MAX_TITLE_CHARS = 80
        const val MAX_MESSAGE_CHARS = 250_000
        const val MAX_LISTED_THREADS = 200
        const val MAX_MESSAGES_PER_THREAD = 200
        const val MAX_CONTEXT_MESSAGES = 12
        const val MAX_HISTORY_MESSAGE_CHARS = 3_000
        const val MAX_HISTORY_CONTEXT_CHARS = 16_000
        val THREAD_COLUMNS = arrayOf(
            "id", "workspace_id", "title", "created_at", "updated_at",
            "(SELECT COUNT(*) FROM messages m WHERE m.thread_id = conversations.id) AS message_count",
        )
        val MESSAGE_COLUMNS = arrayOf(
            "id", "thread_id", "role", "content", "provider_id", "model_id",
            "created_at", "duration_ms", "estimated_input_tokens", "activity", "input_tokens", "output_tokens",
        )
    }
}
