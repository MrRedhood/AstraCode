package com.astracode.connectors

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Metadata only: the payload remains encrypted until the exact draft is opened. */
data class AiRecoveredDraftSlot(val threadId:String?,val savedAtEpochMillis:Long)

/** Private, expiring local recovery. Conversation export never reads this table. */
class AiRecovery(private val store: AiConversationStore) {
    companion object {
        internal fun create(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS ai_recovery (
                    workspace_id TEXT NOT NULL, kind TEXT NOT NULL, slot TEXT NOT NULL,
                    thread_id TEXT REFERENCES conversations(id) ON DELETE CASCADE,
                    message_id INTEGER REFERENCES messages(id) ON DELETE CASCADE,
                    saved_at INTEGER NOT NULL, payload BLOB NOT NULL,
                    PRIMARY KEY (workspace_id, kind, slot)
                )""".trimIndent(),
            )
        }

        private const val LIFETIME_MS = 7L * 24 * 60 * 60 * 1000
        private const val ALIAS = "com.astracode.local-recovery.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEYSTORE = "AndroidKeyStore"

        @Synchronized
        private fun key(): SecretKey {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
            }.generateKey()
        }

        private fun binding(workspace: String, kind: String, slot: String) =
            SavedAgentRun.fingerprint(sequenceOf(workspace, kind, slot)).toByteArray()
    }

    private fun write(workspace: String, kind: String, slot: String, thread: String?, message: Long?, value: String) {
        val data = value.toByteArray()
        require(data.size <= if (kind == "agent") 768 * 1024 else 64 * 1024) { "Too large to save for recovery." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(binding(workspace, kind, slot))
        val iv = cipher.iv
        check(iv.size == 12)
        val encrypted = iv + cipher.doFinal(data)
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (thread != null) {
                require(store.getThread(thread)?.workspaceId == workspace) { "Conversation no longer available." }
            }
            if (message != null) {
                require(thread != null)
                require(db.rawQuery("SELECT 1 FROM messages WHERE thread_id=? AND id=? AND role='user'",
                    arrayOf(thread, message.toString())).use { it.moveToFirst() }) { "Original request no longer available." }
            }
            db.delete("ai_recovery", "saved_at < ?", arrayOf((now - LIFETIME_MS).toString()))
            db.delete("ai_recovery", "workspace_id=? AND kind=? AND slot=?", arrayOf(workspace, kind, slot))
            db.insertOrThrow("ai_recovery", null, ContentValues().apply {
                put("workspace_id", workspace)
                put("kind", kind)
                put("slot", slot)
                if (thread != null) put("thread_id", thread)
                if (message != null) put("message_id", message)
                put("saved_at", now)
                put("payload", encrypted)
            })
            db.execSQL("""DELETE FROM ai_recovery WHERE kind=? AND rowid NOT IN
                (SELECT rowid FROM ai_recovery WHERE kind=? ORDER BY saved_at DESC, rowid DESC LIMIT ?)""",
                arrayOf<Any>(kind, kind, if (kind == "agent") 8 else 24))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun read(workspace: String, kind: String, slot: String): String? {
        val db = store.writableDatabase
        db.delete("ai_recovery", "saved_at < ?", arrayOf((System.currentTimeMillis() - LIFETIME_MS).toString()))
        val data = db.query("ai_recovery", arrayOf("payload"), "workspace_id=? AND kind=? AND slot=?",
            arrayOf(workspace, kind, slot), null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return null
            cursor.getBlob(0)
        }
        require(data.size in 28..(768 * 1024 + 28))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(binding(workspace, kind, slot))
        return cipher.doFinal(data, 12, data.size - 12).decodeToString(throwOnInvalidSequence = true)
    }

    fun save(workspace: String, run: SavedAgentRun) =
        write(workspace, "agent", "", run.threadId, run.messageId, run.encode())

    fun load(workspace: String): SavedAgentRun? = read(workspace, "agent", "")?.let { SavedAgentRun.decode(it) }

    fun discard(workspace: String, message: Long? = null) {
        if (message == null) store.writableDatabase.delete("ai_recovery",
            "workspace_id=? AND kind='agent'", arrayOf(workspace))
        else store.writableDatabase.delete("ai_recovery",
            "workspace_id=? AND kind='agent' AND message_id=?", arrayOf(workspace, message.toString()))
    }

    fun saveDraft(workspace: String, thread: String?, text: String) {
        val slot = thread.orEmpty()
        if (text.isBlank() || text.length > 65536 || text.toByteArray().size > 65536 ||
            AiSecretRedactor.redact(text).wasRedacted) {
            store.writableDatabase.delete("ai_recovery",
                "workspace_id=? AND kind='draft' AND slot=?", arrayOf(workspace, slot))
        } else write(workspace, "draft", slot, thread, null, text)
    }

    fun draft(workspace: String, thread: String?): String? = read(workspace, "draft", thread.orEmpty())

    /** Discover only live, exact-workspace draft slots without decrypting any text. */
    fun listDraftSlots(workspace:String):List<AiRecoveredDraftSlot>{
        require(workspace.isNotBlank()&&workspace.length<=256)
        val cutoff=(System.currentTimeMillis()-LIFETIME_MS).toString()
        return store.readableDatabase.rawQuery("""
            SELECT r.thread_id,r.saved_at
            FROM ai_recovery r LEFT JOIN conversations c ON c.id=r.thread_id
            WHERE r.workspace_id=? AND r.kind='draft' AND r.saved_at>=?
                AND ((r.thread_id IS NULL AND r.slot='') OR (r.thread_id=r.slot AND c.workspace_id=?))
            ORDER BY r.saved_at DESC LIMIT 24
        """.trimIndent(),arrayOf(workspace,cutoff,workspace)).use{rows->
            buildList{while(rows.moveToNext())add(AiRecoveredDraftSlot(if(rows.isNull(0))null else rows.getString(0),rows.getLong(1)))}
        }
    }

    /** Remove one unsent encrypted draft slot, never a message, agent checkpoint or another workspace. */
    fun discardDraft(workspace:String,thread:String?){
        require(workspace.isNotBlank()&&workspace.length<=256)
        store.writableDatabase.delete("ai_recovery","workspace_id=? AND kind='draft' AND slot=?",arrayOf(workspace,thread.orEmpty()))
    }

    fun clearDrafts(workspace: String) {
        store.writableDatabase.delete("ai_recovery", "workspace_id=? AND kind='draft'", arrayOf(workspace))
    }
}
