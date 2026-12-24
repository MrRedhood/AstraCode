package com.astracode.connectors

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val INTERRUPTED_USAGE_NOTICE = "Response interrupted. Review completed actions and recorded request usage."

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
    val inherited: Boolean = false,
)

/** Usage evidence for one request made on behalf of a comparison agent. */
data class AiAgentUsage(
    val agent: String, val providerId: String, val modelId: String,
    val metered: AiTokenUsage?, val estimatedInputTokens: Long,
)

/** Redacted, clipped proposal preview attached to its existing assistant message. */
data class AiComparisonTestEvidence(
    val baseCommit: String,val patchSha256: String,val commandSha256: String,
    val baselineExit: Int,val candidateExit: String,val observedAt: Long,
) {
    fun validate() {
        val digest=Regex("[a-f0-9]{64}")
        require(baseCommit.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) &&
            patchSha256.matches(digest) && commandSha256.matches(digest) &&
            baselineExit in 0..255 && (candidateExit=="REJECTED" || candidateExit.toIntOrNull()?.let { it in 0..255 }==true) && observedAt>=0)
    }
    internal fun encode(): JSONObject {
        validate()
        return JSONObject().put("base",baseCommit).put("patch",patchSha256).put("command",commandSha256)
            .put("baseline",baselineExit).put("candidate",candidateExit).put("at",observedAt)
    }
    companion object {
        internal fun decode(value: JSONObject) = AiComparisonTestEvidence(value.getString("base"),value.getString("patch"),
            value.getString("command"),value.getInt("baseline"),value.getString("candidate"),value.getLong("at")).also { it.validate() }
    }
}
data class AiComparisonReply(val label: String, val response: String, val clipped: Boolean = false,
    val testEvidence: AiComparisonTestEvidence? = null)
data class AiComparisonReview(val messageId: Long, val replies: List<AiComparisonReply>)

data class AiContextReceipt(
    val recent: String, val decisions: String, val architecture: String, val archived: String,
    val followUp: String?, val textFiles: Int, val mediaFiles: Int, val planOnly: Boolean,
    val references: List<String> = emptyList(),
)
data class AiSavedContextReceipt(val messageId: Long, val receipt: AiContextReceipt)

data class AiWorkspaceTask(val id: String, val body: String, val completed: Boolean)

/** Organization is local metadata, not part of provider history or forked transcripts. */
enum class AiConversationFilter { ACTIVE, PINNED, ARCHIVED, ALL }
data class AiOrganizedThread(val thread:AiConversationThread,val pinned:Boolean,val archived:Boolean)
data class AiReviewEntry(
    val threadId:String,val threadTitle:String,val messageId:Long,val createdAtEpochMillis:Long,
    val failed:Int,val blocked:Int,val interrupted:Boolean,val examples:List<MessageActivity>,
    val fingerprint:String?,val acknowledged:Boolean,
)
data class AiReviewInbox(val entries:List<AiReviewEntry>,val clipped:Boolean)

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
        createForks(db)
        createWorkspaceTasks(db)
        createAgentUsage(db)
        createPrunedUserMemory(db)
        createComparisonReviews(db)
        createChatOrganization(db)
    }

    private fun createChatOrganization(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS conversation_organization (
            thread_id TEXT PRIMARY KEY NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
            pinned INTEGER NOT NULL DEFAULT 0 CHECK(pinned IN (0,1)),
            archived INTEGER NOT NULL DEFAULT 0 CHECK(archived IN (0,1))
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS chat_review_acknowledgments (
            message_id INTEGER PRIMARY KEY NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
            fingerprint TEXT NOT NULL, acknowledged_at INTEGER NOT NULL
        )""")
    }

    private fun createForks(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS conversation_forks (
            thread_id TEXT PRIMARY KEY NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
            source_thread_id TEXT NOT NULL,
            source_message_id INTEGER NOT NULL,
            last_inherited_id INTEGER NOT NULL
        )""")
    }

    private fun createWorkspaceTasks(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS chat_workspace_tasks (
            id TEXT PRIMARY KEY NOT NULL, workspace_id TEXT NOT NULL, body TEXT NOT NULL,
            completed INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE INDEX IF NOT EXISTS chat_tasks_workspace ON chat_workspace_tasks
            (workspace_id, completed, updated_at)""")
    }

    fun saveWorkspaceTask(workspaceId: String, content: String): AiWorkspaceTask {
        validateWorkspaceId(workspaceId)
        val body = AiSecretRedactor.redact(content).content.trim().take(6_000)
        require(body.isNotBlank()) { "Task cannot be empty" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val count = db.rawQuery("SELECT COUNT(*) FROM chat_workspace_tasks WHERE workspace_id=?",
                arrayOf(workspaceId)).use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
            require(count < 100) { "Remove a task before saving another" }
            val id = UUID.randomUUID().toString()
            db.insertOrThrow("chat_workspace_tasks", null, ContentValues().apply {
                put("id", id)
                put("workspace_id", workspaceId)
                put("body", body)
                put("updated_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
            return AiWorkspaceTask(id, body, false)
        } finally {
            db.endTransaction()
        }
    }

    /** Stable external issue identity; preserves existing task text/completion and avoids duplicate imports. */
    fun saveExternalWorkspaceTask(workspaceId:String, externalKey:String, content:String): Pair<AiWorkspaceTask,Boolean> {
        validateWorkspaceId(workspaceId)
        require(externalKey.matches(Regex("[a-f0-9]{64}")))
        val body=AiSecretRedactor.redact(content).content.trim().take(6000)
        require(body.isNotBlank())
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest((workspaceId+"\u0000"+externalKey).toByteArray())
            .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        val id="external-"+digest
        val db=writableDatabase
        db.beginTransaction()
        try {
            val prior=db.query("chat_workspace_tasks",arrayOf("body","completed"),"workspace_id=? AND id=?",arrayOf(workspaceId,id),null,null,null)
                .use{cursor->if(cursor.moveToFirst())AiWorkspaceTask(id,cursor.getString(0),cursor.getInt(1)!=0) else null}
            if(prior!=null){db.setTransactionSuccessful();return prior to false}
            val count=db.rawQuery("SELECT COUNT(*) FROM chat_workspace_tasks WHERE workspace_id=?",arrayOf(workspaceId))
                .use{cursor->cursor.moveToFirst();cursor.getInt(0)}
            require(count<100){"Remove a task before saving another"}
            db.insertOrThrow("chat_workspace_tasks",null,ContentValues().apply{
                put("id",id);put("workspace_id",workspaceId);put("body",body);put("updated_at",System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
            return AiWorkspaceTask(id,body,false) to true
        }finally{db.endTransaction()}
    }

    fun loadWorkspaceTasks(workspaceId: String): List<AiWorkspaceTask> {
        validateWorkspaceId(workspaceId)
        return readableDatabase.query("chat_workspace_tasks", arrayOf("id", "body", "completed"),
            "workspace_id=?", arrayOf(workspaceId), null, null, "completed, updated_at DESC, id",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(AiWorkspaceTask(cursor.getString(0),
                    cursor.getString(1), cursor.getInt(2) != 0))
            }
        }
    }

    fun setWorkspaceTaskCompleted(workspaceId: String, id: String, completed: Boolean): Boolean {
        validateWorkspaceId(workspaceId)
        return writableDatabase.update("chat_workspace_tasks", ContentValues().apply {
            put("completed", if (completed) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }, "workspace_id=? AND id=?", arrayOf(workspaceId, id)) == 1
    }

    fun deleteWorkspaceTask(workspaceId: String, id: String): Boolean {
        validateWorkspaceId(workspaceId)
        return writableDatabase.delete("chat_workspace_tasks", "workspace_id=? AND id=?",
            arrayOf(workspaceId, id)) == 1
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

    private fun createAgentUsage(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS agent_usage (
            id INTEGER PRIMARY KEY AUTOINCREMENT, message_id INTEGER NOT NULL,
            agent TEXT NOT NULL, provider_id TEXT NOT NULL, model_id TEXT NOT NULL,
            input_tokens INTEGER, output_tokens INTEGER, input_estimate INTEGER NOT NULL, cost_usd REAL,
            FOREIGN KEY(message_id) REFERENCES messages(id) ON DELETE CASCADE
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS agent_usage_message ON agent_usage(message_id)")
    }

    private fun saveAgentUsage(db: SQLiteDatabase, id: Long, usage: List<AiAgentUsage>) {
        fun clean(text: String, limit: Int): String = AiSecretRedactor.redact(text.take(1024)).content
            .filterNot { it.isISOControl() }.trim().take(limit).ifBlank { "Unknown" }
        for (item in usage.take(64)) {
            db.insertOrThrow("agent_usage",null,ContentValues().apply {
                put("message_id",id)
                put("agent",clean(item.agent,80))
                put("provider_id",clean(item.providerId,80))
                put("model_id",clean(item.modelId,120))
                putNullable("input_tokens",item.metered?.inputTokens?.takeIf { it in 0..1_000_000_000L })
                putNullable("output_tokens",item.metered?.outputTokens?.takeIf { it in 0..1_000_000_000L })
                put("input_estimate",item.estimatedInputTokens.coerceIn(0L,1_000_000_000L))
                item.metered?.estimatedCostUsd?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }?.let { put("cost_usd",it) }
            })
        }
    }

    private fun createComparisonReviews(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS comparison_reviews (
            message_id INTEGER PRIMARY KEY NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
            replies TEXT NOT NULL
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS workspace_context_receipts (
            workspace_id TEXT PRIMARY KEY NOT NULL
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS context_receipts (
            message_id INTEGER PRIMARY KEY NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
            receipt TEXT NOT NULL
        )""")
    }

    private fun keepsContextReceipts(db: SQLiteDatabase, workspaceId: String): Boolean =
        db.rawQuery("SELECT 1 FROM workspace_context_receipts WHERE workspace_id=?",arrayOf(workspaceId))
            .use { it.moveToFirst() }

    fun keepsContextReceipts(workspaceId: String): Boolean {
        validateWorkspaceId(workspaceId)
        return keepsContextReceipts(readableDatabase,workspaceId)
    }

    fun setContextReceipts(workspaceId: String, enabled: Boolean) {
        validateWorkspaceId(workspaceId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (enabled) db.insertWithOnConflict("workspace_context_receipts",null,ContentValues().apply {
                put("workspace_id",workspaceId)
            },SQLiteDatabase.CONFLICT_IGNORE)
            else {
                db.delete("workspace_context_receipts","workspace_id=?",arrayOf(workspaceId))
                db.delete("context_receipts","message_id IN (SELECT m.id FROM messages m JOIN conversations c ON c.id=m.thread_id WHERE c.workspace_id=?)",arrayOf(workspaceId))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun saveContextReceipt(db: SQLiteDatabase, threadId: String, messageId: Long, receipt: AiContextReceipt) {
        fun safe(value: String) = AiSecretRedactor.redact(value).content.take(32_000)
        val json = JSONObject().put("recent",safe(receipt.recent)).put("decisions",safe(receipt.decisions))
            .put("architecture",safe(receipt.architecture)).put("archived",safe(receipt.archived))
            .put("followUp",receipt.followUp?.let(::safe) ?: JSONObject.NULL)
            .put("textFiles",receipt.textFiles.coerceIn(0,100)).put("mediaFiles",receipt.mediaFiles.coerceIn(0,100))
            .put("planOnly",receipt.planOnly)
            .put("references",JSONArray(receipt.references.take(64).map { safe(it).filterNot(Char::isISOControl).take(180) }))
        db.delete("context_receipts","message_id IN (SELECT id FROM messages WHERE thread_id=?)",arrayOf(threadId))
        db.insertOrThrow("context_receipts",null,ContentValues().apply { put("message_id",messageId); put("receipt",json.toString()) })
    }

    fun latestContextReceipt(workspaceId: String, threadId: String): AiSavedContextReceipt? {
        validateWorkspaceId(workspaceId)
        return readableDatabase.rawQuery("""
            SELECT r.message_id,r.receipt FROM context_receipts r JOIN messages m ON m.id=r.message_id
            JOIN conversations c ON c.id=m.thread_id JOIN workspace_context_receipts w ON w.workspace_id=c.workspace_id
            WHERE c.workspace_id=? AND c.id=? AND m.role='assistant' ORDER BY m.created_at DESC,m.id DESC LIMIT 1
        """.trimIndent(),arrayOf(workspaceId,threadId)).use { rows ->
            if (!rows.moveToFirst()) return@use null
            runCatching {
                val json = JSONObject(rows.getString(1))
                fun safe(key: String) = AiSecretRedactor.redact(json.getString(key)).content.take(32_000)
                AiSavedContextReceipt(rows.getLong(0),AiContextReceipt(safe("recent"),safe("decisions"),
                    safe("architecture"),safe("archived"),if (json.isNull("followUp")) null else safe("followUp"),
                    json.getInt("textFiles"),json.getInt("mediaFiles"),json.getBoolean("planOnly"),
                    json.optJSONArray("references")?.let { values -> (0 until minOf(values.length(),64)).map { index ->
                        AiSecretRedactor.redact(values.getString(index)).content.filterNot(Char::isISOControl).take(180)
                    } }.orEmpty()))
            }.getOrNull()
        }
    }

    private fun saveComparisonReview(db: SQLiteDatabase, threadId: String, messageId: Long, replies: List<AiComparisonReply>) {
        if (replies.size < 2) return
        val json = JSONArray()
        replies.take(8).forEach { reply ->
            val content = AiSecretRedactor.redact(reply.response).content
            json.put(JSONObject()
                .put("label", AiSecretRedactor.redact(reply.label.take(1024)).content.filterNot(Char::isISOControl).take(150))
                .put("response", content.take(18_000))
                .put("clipped", reply.clipped || content.length > 18_000))
        }
        // Retain only the latest comparison preview per conversation; full replies remain in the transcript.
        db.delete("comparison_reviews","message_id IN (SELECT id FROM messages WHERE thread_id = ?)",arrayOf(threadId))
        db.insertOrThrow("comparison_reviews",null,ContentValues().apply {
            put("message_id",messageId)
            put("replies",json.toString())
        })
    }

    fun latestComparisonReview(workspaceId: String, threadId: String): AiComparisonReview? {
        validateWorkspaceId(workspaceId)
        return readableDatabase.rawQuery("""
            SELECT r.message_id,r.replies FROM comparison_reviews r
            JOIN messages m ON m.id=r.message_id JOIN conversations c ON c.id=m.thread_id
            WHERE c.workspace_id=? AND c.id=? AND m.role='assistant'
            ORDER BY m.created_at DESC,m.id DESC LIMIT 1
        """.trimIndent(),arrayOf(workspaceId,threadId)).use { rows ->
            if (!rows.moveToFirst()) return@use null
            runCatching {
                val data = JSONArray(rows.getString(1))
                require(data.length() in 2..8)
                AiComparisonReview(rows.getLong(0), List(data.length()) { index ->
                    val item = data.getJSONObject(index)
                    AiComparisonReply(AiSecretRedactor.redact(item.getString("label")).content.take(150),
                        AiSecretRedactor.redact(item.getString("response")).content.take(18_000),item.getBoolean("clipped"),
                        item.optJSONObject("test")?.let { runCatching { AiComparisonTestEvidence.decode(it) }.getOrNull() })
                })
            }.getOrNull()
        }
    }


    /** Store observed metadata only on the exact extant comparison message; no patch/test output or command. */
    fun saveComparisonTestPair(workspaceId: String,threadId: String,messageId: Long,
                               leftIndex: Int,left: AiComparisonTestEvidence,rightIndex: Int,right: AiComparisonTestEvidence) {
        validateWorkspaceId(workspaceId)
        left.validate(); right.validate()
        require(leftIndex!=rightIndex && left.baseCommit==right.baseCommit && left.commandSha256==right.commandSha256 &&
            left.baselineExit==right.baselineExit && left.observedAt==right.observedAt)
        val db=writableDatabase
        db.beginTransaction()
        try {
            val raw=db.rawQuery("""
                SELECT r.replies FROM comparison_reviews r JOIN messages m ON m.id=r.message_id
                JOIN conversations c ON c.id=m.thread_id WHERE r.message_id=? AND c.workspace_id=? AND c.id=? AND m.role='assistant'
            """.trimIndent(),arrayOf(messageId.toString(),workspaceId,threadId)).use {
                if(it.moveToFirst()) it.getString(0) else error("Comparison review no longer exists in this conversation.")
            }
            val data=JSONArray(raw)
            require(data.length() in 2..8 && leftIndex in 0 until data.length() && rightIndex in 0 until data.length())
            data.getJSONObject(leftIndex).put("test",left.encode())
            data.getJSONObject(rightIndex).put("test",right.encode())
            check(db.update("comparison_reviews",ContentValues().apply { put("replies",data.toString()) },
                "message_id=?",arrayOf(messageId.toString()))==1)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun createPrunedUserMemory(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS workspace_user_memory (
            workspace_id TEXT PRIMARY KEY NOT NULL
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS pruned_user_memory (
            thread_id TEXT PRIMARY KEY NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
            excerpts TEXT NOT NULL
        )""")
    }

    private fun archivePrunedUserMessages(db: SQLiteDatabase, threadId: String) {
        val nearTrim = db.rawQuery("""
            SELECT id,created_at,content
            FROM messages
            WHERE thread_id=? AND role='user' AND length(content)<=2000 AND id NOT IN (
                SELECT id FROM messages WHERE thread_id=? ORDER BY created_at DESC,id DESC LIMIT ?
            )
            ORDER BY created_at DESC,id DESC LIMIT 24
        """.trimIndent(),arrayOf(threadId,threadId,MAX_MESSAGES_PER_THREAD.toString())).use { rows ->
            buildList {
                while (rows.moveToNext())
                    PrunedUserMemory.excerpt(rows.getLong(0),rows.getLong(1),rows.getString(2))?.let { add(it) }
            }
        }
        if (nearTrim.isEmpty()) return
        val old = db.query("pruned_user_memory",arrayOf("excerpts"),"thread_id=?",arrayOf(threadId),null,null,null)
            .use { row -> if (row.moveToFirst()) PrunedUserMemory.decode(row.getString(0)) else emptyList() }
        db.insertWithOnConflict("pruned_user_memory",null,ContentValues().apply {
            put("thread_id",threadId)
            put("excerpts",PrunedUserMemory.encode(PrunedUserMemory.combine(old,nearTrim)))
        },SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Archived excerpts are separately opt-in in the consumer and never expose whole discarded messages.
     * Scope lookup to the workspace as well as the conversation.
     */
    fun olderUserExcerpts(workspaceId: String, threadId: String): List<String> {
        validateWorkspaceId(workspaceId)
        return readableDatabase.rawQuery("""
            SELECT p.excerpts FROM pruned_user_memory p JOIN conversations c ON c.id=p.thread_id
            JOIN workspace_user_memory u ON c.workspace_id=u.workspace_id
            WHERE c.workspace_id=? AND p.thread_id=?
        """.trimIndent(),arrayOf(workspaceId,threadId)).use {
            if (it.moveToFirst()) PrunedUserMemory.decode(it.getString(0)).map(PrunedUserExcerpt::text)
            else emptyList()
        }
    }

    private fun keepsOlderUserExcerpts(db: SQLiteDatabase, workspaceId: String): Boolean = db.query(
        "workspace_user_memory",arrayOf("workspace_id"),"workspace_id=?",arrayOf(workspaceId),null,null,null,
    ).use { it.moveToFirst() }

    fun keepsOlderUserExcerpts(workspaceId: String): Boolean {
        validateWorkspaceId(workspaceId)
        return keepsOlderUserExcerpts(readableDatabase,workspaceId)
    }

    /** Declining disables retention and erases archived excerpts for this workspace atomically. */
    fun setOlderUserExcerpts(workspaceId: String, retain: Boolean) {
        validateWorkspaceId(workspaceId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (retain) db.insertWithOnConflict("workspace_user_memory",null,ContentValues().apply {
                put("workspace_id",workspaceId)
            },SQLiteDatabase.CONFLICT_IGNORE)
            else {
                db.delete("workspace_user_memory","workspace_id=?",arrayOf(workspaceId))
                db.delete("pruned_user_memory","thread_id IN (SELECT id FROM conversations WHERE workspace_id=?)",
                    arrayOf(workspaceId))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion in 1..11 && newVersion == 12)
        createChatOrganization(db)
        if(oldVersion==11)return
        createComparisonReviews(db)
        if (oldVersion == 10) return
        createPrunedUserMemory(db)
        if (oldVersion == 9) return
        createAgentUsage(db)
        if (oldVersion == 8) return
        createForks(db)
        createWorkspaceTasks(db)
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
    ): AiConversationThread = createThreadWithId(workspaceId,title,nowEpochMillis,UUID.randomUUID().toString())

    private fun createThreadWithId(workspaceId: String, title: String, nowEpochMillis: Long, id: String): AiConversationThread {
        validateWorkspaceId(workspaceId)
        val normalizedTitle = normalizeTitle(title)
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

    /** Duplicate a local transcript prefix without replaying tools, copying usage or changing files. */
    fun forkThread(
        workspaceId: String,
        sourceThreadId: String,
        throughMessageId: Long,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): AiConversationThread = forkThreadWithId(workspaceId,sourceThreadId,throughMessageId,nowEpochMillis,UUID.randomUUID().toString())

    /** Finish the same previously journaled source-restore fork without producing duplicate chats. */
    fun finishPairedSourceFork(
        workspaceId: String, sourceThreadId: String, throughMessageId: Long, branchId: String,
    ): AiConversationThread {
        validateWorkspaceId(workspaceId)
        require(UUID.fromString(branchId).toString() == branchId)
        val prior = getThread(branchId)
        if (prior != null) {
            require(prior.workspaceId == workspaceId && readableDatabase.query(
                "conversation_forks",arrayOf("thread_id"),"thread_id=? AND source_thread_id=? AND source_message_id=?",
                arrayOf(branchId,sourceThreadId,throughMessageId.toString()),null,null,null,
            ).use { it.moveToFirst() }) { "Saved branch is not the branch for this source restore." }
            return prior
        }
        return forkThreadWithId(workspaceId,sourceThreadId,throughMessageId,System.currentTimeMillis(),branchId)
    }

    private fun forkThreadWithId(
        workspaceId: String, sourceThreadId: String, throughMessageId: Long, nowEpochMillis: Long, branchId: String,
    ): AiConversationThread {
        validateWorkspaceId(workspaceId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val source = getThread(sourceThreadId)?.takeIf { it.workspaceId == workspaceId }
                ?: throw IllegalArgumentException("Conversation not found in this workspace")
            val cutoff = db.rawQuery(
                "SELECT created_at FROM messages WHERE thread_id=? AND id=?",
                arrayOf(sourceThreadId, throughMessageId.toString()),
            ).use { cursor ->
                require(cursor.moveToFirst()) { "Message is no longer available" }
                cursor.getLong(0)
            }
            val fork = createThreadWithId(workspaceId, "Branch: " + source.title, nowEpochMillis, branchId)
            db.execSQL("""
                INSERT INTO messages (thread_id,role,content,provider_id,model_id,created_at)
                SELECT ?,role,content,provider_id,model_id,created_at FROM messages
                WHERE thread_id=? AND (created_at < ? OR (created_at = ? AND id <= ?))
                ORDER BY created_at,id
            """.trimIndent(), arrayOf<Any>(fork.id, sourceThreadId, cutoff, cutoff, throughMessageId))
            val (count, maxId) = db.rawQuery(
                "SELECT COUNT(*),MAX(id) FROM messages WHERE thread_id=?", arrayOf(fork.id),
            ).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) > 0) { "No messages to branch" }
                cursor.getInt(0) to cursor.getLong(1)
            }
            db.insertOrThrow("conversation_forks", null, ContentValues().apply {
                put("thread_id", fork.id)
                put("source_thread_id", sourceThreadId)
                put("source_message_id", throughMessageId)
                put("last_inherited_id", maxId)
            })
            db.setTransactionSuccessful()
            return fork.copy(messageCount = count)
        } finally {
            db.endTransaction()
        }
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

    /** Active, pinned and archived project views; legacy listThreads remains unchanged for export/recovery. */
    fun listOrganizedThreads(workspaceId:String,searchQuery:String="",filter:AiConversationFilter=AiConversationFilter.ACTIVE):List<AiOrganizedThread>{
        validateWorkspaceId(workspaceId)
        val search=searchQuery.trim().take(200)
        val scope=when(filter){
            AiConversationFilter.ACTIVE->" AND COALESCE(o.archived,0)=0"
            AiConversationFilter.PINNED->" AND COALESCE(o.archived,0)=0 AND COALESCE(o.pinned,0)=1"
            AiConversationFilter.ARCHIVED->" AND COALESCE(o.archived,0)=1"
            AiConversationFilter.ALL->""
        }
        val matching=if(search.isBlank())""else
            " AND (instr(lower(c.title),lower(?))>0 OR EXISTS(SELECT 1 FROM messages m WHERE m.thread_id=c.id AND instr(lower(m.content),lower(?))>0))"
        val args=if(search.isBlank())arrayOf(workspaceId,MAX_LISTED_THREADS.toString())
            else arrayOf(workspaceId,search,search,MAX_LISTED_THREADS.toString())
        return readableDatabase.rawQuery("""
            SELECT c.id,c.workspace_id,c.title,c.created_at,c.updated_at,
                (SELECT COUNT(*) FROM messages m WHERE m.thread_id=c.id) AS message_count,
                COALESCE(o.pinned,0),COALESCE(o.archived,0)
            FROM conversations c LEFT JOIN conversation_organization o ON o.thread_id=c.id
            WHERE c.workspace_id=?$scope$matching
            ORDER BY COALESCE(o.archived,0),COALESCE(o.pinned,0) DESC,c.updated_at DESC,c.id
            LIMIT ?
        """.trimIndent(),args).use{rows->
            buildList{while(rows.moveToNext())add(AiOrganizedThread(rows.toThread(5),rows.getInt(6)!=0,rows.getInt(7)!=0))}
        }
    }

    /** Preserve an archived conversation and its pinned flag; restoring does not alter messages or drafts. */
    fun setConversationOrganization(workspaceId:String,threadId:String,pinned:Boolean?=null,archived:Boolean?=null):Boolean{
        validateWorkspaceId(workspaceId)
        require(pinned!=null||archived!=null)
        val db=writableDatabase
        db.beginTransaction()
        try{
            if(!db.rawQuery("SELECT 1 FROM conversations WHERE id=? AND workspace_id=?",arrayOf(threadId,workspaceId)).use{it.moveToFirst()})return false
            val old=db.query("conversation_organization",arrayOf("pinned","archived"),"thread_id=?",arrayOf(threadId),null,null,null).use{rows->
                if(rows.moveToFirst())(rows.getInt(0)!=0) to (rows.getInt(1)!=0) else false to false
            }
            val pin=pinned?:old.first
            val archive=archived?:old.second
            if(!pin&&!archive)db.delete("conversation_organization","thread_id=?",arrayOf(threadId))
            else check(db.insertWithOnConflict("conversation_organization",null,ContentValues().apply{
                put("thread_id",threadId);put("pinned",if(pin)1 else 0);put("archived",if(archive)1 else 0)
            },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
            db.setTransactionSuccessful()
            return true
        }finally{db.endTransaction()}
    }

    private data class ReviewEvidence(val failed:Int,val blocked:Int,val examples:List<MessageActivity>,val fingerprint:String?)

    /** Count only encoded failed/policy actions. Oversized paged evidence stays reviewable, but cannot be acknowledged as complete. */
    private fun reviewEvidence(db:SQLiteDatabase,messageId:Long,activity:String?,interrupted:Boolean):ReviewEvidence{
        var failed=0
        var blocked=0
        var complete=true
        val examples=ArrayList<MessageActivity>(3)
        val fingerprintParts=ArrayList<String>()
        fun consume(raw:String?){
            val decoded=MessageActivity.decode(raw)
            if(!raw.isNullOrBlank()&&raw.trim()!="[]"&&decoded.isEmpty())complete=false
            decoded.forEach{event->
                if(event.kind==ActivityKind.SUMMARY)return@forEach
                if(event.policyDecision!=null)blocked++
                else if(!event.succeeded)failed++
                else return@forEach
                if(examples.size<3)examples+=event
                fingerprintParts+=MessageActivity.encode(listOf(event))
            }
        }
        if(activity==PAGED){
            // Query only pages with encoded unsuccessful outcomes; avoid loading source transcripts or command logs.
            db.rawQuery("""SELECT events FROM activity_pages WHERE message_id=? AND instr(events,?)>0 ORDER BY page LIMIT ?""",
                arrayOf(messageId.toString(),"\"ok\":false",(MAX_REVIEW_PAGES+1).toString())).use{pages->
                var count=0
                while(pages.moveToNext()){
                    if(count++>=MAX_REVIEW_PAGES){complete=false;break}
                    consume(pages.getString(0))
                }
            }
        }else consume(activity)
        val digest=if(complete)SavedAgentRun.fingerprint(sequenceOf("chat-review-v1",messageId.toString(),interrupted.toString())+fingerprintParts.asSequence())else null
        return ReviewEvidence(failed,blocked,examples,digest)
    }

    /**
     * A bounded, project-local view of real saved failures, policy decisions and interrupted responses.
     * Inherited fork entries are not new executions. No message bodies are retrieved for this index.
     */
    fun listReviewInbox(workspaceId:String):AiReviewInbox{
        validateWorkspaceId(workspaceId)
        val db=readableDatabase
        val result=ArrayList<AiReviewEntry>()
        var clipped=false
        db.rawQuery("""
            SELECT m.id,m.thread_id,c.title,m.created_at,m.activity,CASE WHEN m.content=? THEN 1 ELSE 0 END,
                a.fingerprint
            FROM messages m JOIN conversations c ON c.id=m.thread_id
            LEFT JOIN conversation_forks f ON f.thread_id=m.thread_id
            LEFT JOIN chat_review_acknowledgments a ON a.message_id=m.id
            WHERE c.workspace_id=? AND m.role='assistant'
                AND (f.last_inherited_id IS NULL OR m.id>f.last_inherited_id)
                AND (m.content=? OR instr(COALESCE(m.activity,''),?)>0 OR
                    (m.activity=? AND EXISTS(SELECT 1 FROM activity_pages p WHERE p.message_id=m.id AND instr(p.events,?)>0)))
            ORDER BY m.created_at DESC,m.id DESC LIMIT ?
        """.trimIndent(),arrayOf(INTERRUPTED_USAGE_NOTICE,workspaceId,INTERRUPTED_USAGE_NOTICE,"\"ok\":false",PAGED,"\"ok\":false",(MAX_REVIEW_MESSAGES+1).toString())).use{rows->
            var examined=0
            while(rows.moveToNext()){
                if(examined++>=MAX_REVIEW_MESSAGES){clipped=true;break}
                val messageId=rows.getLong(0)
                val interrupted=rows.getInt(5)!=0
                val evidence=reviewEvidence(db,messageId,if(rows.isNull(4))null else rows.getString(4),interrupted)
                if(evidence.failed==0&&evidence.blocked==0&&!interrupted)continue
                val acknowledged=evidence.fingerprint!=null&&!rows.isNull(6)&&rows.getString(6)==evidence.fingerprint
                result+=AiReviewEntry(rows.getString(1),rows.getString(2),messageId,rows.getLong(3),
                    evidence.failed,evidence.blocked,interrupted,evidence.examples,evidence.fingerprint,acknowledged)
            }
        }
        return AiReviewInbox(result,clipped)
    }

    /** Acknowledge only the exact currently retained evidence, never mark a fix or alter the conversation. */
    fun setReviewAcknowledged(workspaceId:String,messageId:Long,fingerprint:String,acknowledged:Boolean):Boolean{
        validateWorkspaceId(workspaceId)
        require(messageId>0&&fingerprint.matches(Regex("[0-9a-f]{64}")))
        val db=writableDatabase
        db.beginTransaction()
        try{
            val evidence=db.rawQuery("""
                SELECT m.activity,CASE WHEN m.content=? THEN 1 ELSE 0 END
                FROM messages m JOIN conversations c ON c.id=m.thread_id
                LEFT JOIN conversation_forks f ON f.thread_id=m.thread_id
                WHERE c.workspace_id=? AND m.id=? AND m.role='assistant'
                  AND (f.last_inherited_id IS NULL OR m.id>f.last_inherited_id)
            """.trimIndent(),arrayOf(INTERRUPTED_USAGE_NOTICE,workspaceId,messageId.toString())).use{rows->
                if(!rows.moveToFirst())return false
                val interrupted=rows.getInt(1)!=0
                val current=reviewEvidence(db,messageId,if(rows.isNull(0))null else rows.getString(0),interrupted)
                if(current.failed==0&&current.blocked==0&&!interrupted)return false
                current
            }
            if(evidence.fingerprint!=fingerprint)return false
            if(acknowledged)check(db.insertWithOnConflict("chat_review_acknowledgments",null,ContentValues().apply{
                put("message_id",messageId);put("fingerprint",fingerprint);put("acknowledged_at",System.currentTimeMillis())
            },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
            else db.delete("chat_review_acknowledgments","message_id=? AND fingerprint=?",arrayOf(messageId.toString(),fingerprint))
            db.setTransactionSuccessful()
            return true
        }finally{db.endTransaction()}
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
        agentUsage: List<AiAgentUsage> = emptyList(),
        comparisonReplies: List<AiComparisonReply> = emptyList(),
        contextReceipt: AiContextReceipt? = null,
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
            if (role == AiConversationRole.ASSISTANT && agentUsage.isNotEmpty()) saveAgentUsage(db,id,agentUsage)
            if (role == AiConversationRole.ASSISTANT && comparisonReplies.size >= 2) saveComparisonReview(db,threadId,id,comparisonReplies)
            if (role == AiConversationRole.ASSISTANT && contextReceipt != null && keepsContextReceipts(db,threadBeforeInsert.workspaceId))
                saveContextReceipt(db,threadId,id,contextReceipt)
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
            if (keepsOlderUserExcerpts(db,threadBeforeInsert.workspaceId)) archivePrunedUserMessages(db,threadId)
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
        appendLine("Saved chat assistant entries (including interrupted notices) · ~ marks token estimates. Unreported interrupted output is omitted; costs are estimates for priced entries only.")
        readableDatabase.rawQuery("""
            SELECT provider_id,model_id,COUNT(*),SUM(COALESCE(input_tokens,estimated_input_tokens,0)),
                SUM(COALESCE(output_tokens,CASE WHEN content LIKE 'Response interrupted.%' THEN 0 ELSE (length(content)+3)/4 END)),COUNT(input_tokens),COUNT(output_tokens),
                SUM(cost_usd),COUNT(cost_usd)
            FROM messages m JOIN conversations c ON c.id=m.thread_id
            LEFT JOIN conversation_forks f ON f.thread_id=m.thread_id
            WHERE c.workspace_id=? AND m.role='assistant' AND (f.last_inherited_id IS NULL OR m.id > f.last_inherited_id)
            GROUP BY provider_id,model_id ORDER BY COUNT(*) DESC LIMIT 50
        """.trimIndent(),arrayOf(workspaceId)).use { rows ->
            while (rows.moveToNext()) {
                val count = rows.getLong(2)
                appendLine((rows.getString(0) ?: "Unknown") + " / " + rows.getString(1) + " · $count assistant entries")
                append(if (rows.getLong(5) < count) "~" else "").append(rows.getLong(3)).append(" in · ")
                append(if (rows.getLong(6) < count) "~" else "").append(rows.getLong(4)).append(" out")
                if (rows.isNull(7)) appendLine(" · no price data")
                else appendLine(" · USD " + String.format(java.util.Locale.US,"%.5f",rows.getDouble(7)) +
                    " for " + rows.getLong(8) + " replies")
            }
        }
        val agentLines = readableDatabase.rawQuery("""
            SELECT a.agent,a.provider_id,a.model_id,COUNT(*),
                SUM(COALESCE(a.input_tokens,a.input_estimate)),COUNT(a.input_tokens),
                SUM(a.output_tokens),COUNT(a.output_tokens),SUM(a.cost_usd),COUNT(a.cost_usd)
            FROM agent_usage a JOIN messages m ON m.id=a.message_id
            JOIN conversations c ON c.id=m.thread_id
            WHERE c.workspace_id=? AND m.role='assistant'
            GROUP BY a.agent,a.provider_id,a.model_id
            ORDER BY COUNT(*) DESC,a.agent,a.provider_id,a.model_id LIMIT 50
        """.trimIndent(), arrayOf(workspaceId)).use { rows ->
            buildString {
                while (rows.moveToNext()) {
                    val count = rows.getLong(3)
                    appendLine(rows.getString(0) + " · " + rows.getString(1) + " / " + rows.getString(2) + " · " + count + " requests")
                    append(if (rows.getLong(5) < count) "~" else "").append(rows.getLong(4)).append(" in · ")
                    if (rows.isNull(6)) append("output unreported")
                    else append(rows.getLong(6)).append(" out").apply {
                        if (rows.getLong(7) != count) append(" for " + rows.getLong(7) + "/" + count + " requests")
                    }
                    if (rows.isNull(8)) appendLine(" · no price data")
                    else appendLine(" · USD " + String.format(java.util.Locale.US,"%.5f",rows.getDouble(8)) +
                        " for " + rows.getLong(9) + "/" + count + " requests")
                }
            }
        }
        if (agentLines.isNotEmpty()) appendLine()
            .appendLine("Comparison agents and individual chat requests · observed attempts shown separately, not additional totals; interrupted attempts can still have reported cost.")
            .append(agentLines)
    }

    fun loadMessages(threadId: String, limit: Int = MAX_MESSAGES_PER_THREAD): List<AiConversationMessage> {
        require(limit in 1..MAX_MESSAGES_PER_THREAD)
        val inheritedThrough = readableDatabase.rawQuery(
            "SELECT last_inherited_id FROM conversation_forks WHERE thread_id=?", arrayOf(threadId),
        ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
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
            while (cursor.moveToNext()) {
                val message = cursor.toMessage()
                results += if (message.id <= inheritedThrough) message.copy(inherited = true) else message
            }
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
        val loaded = loadMessages(threadId, maxMessages).filterNot {
            it.role==AiConversationRole.ASSISTANT && it.content==INTERRUPTED_USAGE_NOTICE && it.activity.isEmpty()
        }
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

    /** Bounded retained transcript and task snapshot. Never includes provider credentials or request approvals. */
    fun archiveWorkspaceHistory(workspaceId:String):String {
        validateWorkspaceId(workspaceId)
        val db=readableDatabase
        db.beginTransaction()
        try {
            val count=db.rawQuery("SELECT COUNT(*) FROM conversations WHERE workspace_id=?",arrayOf(workspaceId)).use{it.moveToFirst();it.getInt(0)}
            require(count<=MAX_LISTED_THREADS){"Too many retained chats for one archive."}
            val threads=JSONArray()
            var bytes=0L
            listThreads(workspaceId,limit=MAX_LISTED_THREADS).forEach{thread->
                val rows=JSONArray()
                val messages=loadMessages(thread.id)
                require(messages.size==thread.messageCount){"Retained transcript changed during snapshot."}
                messages.forEach{msg->
                    val content=AiSecretRedactor.redact(msg.content).content
                    val activity=MessageActivity.encode(msg.activity)
                    bytes+=content.toByteArray().size+activity.toByteArray().size
                    require(bytes<=2L*1024*1024){"Retained chat archive exceeds 2 MiB."}
                    rows.put(JSONObject().put("id",msg.id).put("role",msg.role.wireValue).put("content",content)
                        .put("provider",msg.providerId?:JSONObject.NULL).put("model",msg.modelId?:JSONObject.NULL)
                        .put("created",msg.createdAtEpochMillis).put("activity",activity))
                }
                threads.put(JSONObject().put("id",thread.id).put("title",thread.title).put("messages",rows))
            }
            val tasks=JSONArray(loadWorkspaceTasks(workspaceId).map{JSONObject().put("body",it.body).put("completed",it.completed)})
            val raw=JSONObject().put("format","astra-time-machine-history-1").put("threads",threads).put("tasks",tasks).toString()
            require(raw.toByteArray().size<=3*1024*1024)
            db.setTransactionSuccessful()
            return raw
        }finally{db.endTransaction()}
    }

    /** Restore only to an empty new workspace, with historical/inherited messages, no usage or replay. */
    fun restoreArchivedWorkspaceHistory(workspaceId:String,raw:String) {
        validateWorkspaceId(workspaceId);require(raw.toByteArray().size<=3*1024*1024)
        val archive=JSONObject(raw);require(archive.getString("format")=="astra-time-machine-history-1")
        val threads=archive.getJSONArray("threads");val tasks=archive.getJSONArray("tasks")
        require(threads.length()<=MAX_LISTED_THREADS&&tasks.length()<=100)
        val db=writableDatabase
        db.beginTransaction()
        try{
            require(listThreads(workspaceId).isEmpty()&&loadWorkspaceTasks(workspaceId).isEmpty()){"Restore target history must be empty."}
            val seen=hashSetOf<String>()
            for(index in 0 until threads.length()){
                val row=threads.getJSONObject(index);val source=row.getString("id")
                require(seen.add(source)&&UUID.fromString(source).toString()==source)
                val messages=row.getJSONArray("messages");require(messages.length()<=MAX_MESSAGES_PER_THREAD)
                val thread=createThreadWithId(workspaceId,"Snapshot: "+row.getString("title"),System.currentTimeMillis(),UUID.randomUUID().toString())
                var lastId=0L;var sourceLast=0L;var timestamp=0L
                for(j in 0 until messages.length()){
                    val message=messages.getJSONObject(j)
                    val role=AiConversationRole.fromWireValue(message.getString("role"))
                    val content=message.getString("content");require(content.isNotBlank()&&content.length<=MAX_MESSAGE_CHARS&&AiSecretRedactor.redact(content).content==content)
                    val created=message.getLong("created");require(created>=timestamp);timestamp=created
                    sourceLast=message.getLong("id");require(sourceLast>0)
                    val values=ContentValues().apply{
                        put("thread_id",thread.id);put("role",role.wireValue);put("content",content);put("created_at",created)
                        if(!message.isNull("provider"))put("provider_id",message.getString("provider"))
                        if(!message.isNull("model"))put("model_id",message.getString("model"))
                    }
                    lastId=db.insertOrThrow("messages",null,values)
                    val activity=MessageActivity.decode(message.getString("activity"))
                    if(activity.isNotEmpty())writeActivity(db,lastId,activity)
                }
                if(lastId>0)db.insertOrThrow("conversation_forks",null,ContentValues().apply{
                    put("thread_id",thread.id);put("source_thread_id",source);put("source_message_id",sourceLast);put("last_inherited_id",lastId)
                })
            }
            for(index in 0 until tasks.length()){
                val task=tasks.getJSONObject(index);val body=task.getString("body")
                require(body.length in 1..6000 && AiSecretRedactor.redact(body).content==body)
                db.insertOrThrow("chat_workspace_tasks",null,ContentValues().apply{
                    put("id",UUID.randomUUID().toString());put("workspace_id",workspaceId);put("body",body)
                    put("completed",if(task.getBoolean("completed"))1 else 0);put("updated_at",System.currentTimeMillis())
                })
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    /** Only the unpublished fresh alternative workspace may be cleaned after a failed restore. */
    fun discardFreshArchivedWorkspaceHistory(workspaceId:String) {
        validateWorkspaceId(workspaceId)
        val db=writableDatabase
        db.beginTransaction()
        try{
            db.delete("conversations","workspace_id=?",arrayOf(workspaceId))
            db.delete("chat_workspace_tasks","workspace_id=?",arrayOf(workspaceId))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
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
        const val DATABASE_VERSION = 12
        const val MAX_REVIEW_MESSAGES = 100
        const val MAX_REVIEW_PAGES = 12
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
