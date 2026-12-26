package com.astracode.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.AiSecretRedactor
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.filesystem.TextFileSnapshot
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import kotlinx.coroutines.*

internal fun contentId(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }

internal fun cleaned(text: String) = AiSecretRedactor.redact(text).content

/** Encrypted app-private restart data. Bind a record to its workspace and purpose. */
internal class ProjectRecords(context: Context, workspace: String) {
    private val folder = File(context.noBackupFilesDir,"project-history/" + contentId(workspace.toByteArray()))
    private companion object {
        const val ALIAS = "com.astracode.project.history.v1"
        @Synchronized fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS,null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build())
            }.generateKey()
        }
    }
    @Synchronized fun save(slot: String, data: Map<String,String>) {
        folder.mkdirs()
        val file = AtomicFile(File(folder,slot))
        if (data.isEmpty()) { file.delete(); return }
        val plain = JSONObject(data).toString().toByteArray()
        require(plain.size <= 10 * 1024 * 1024) { "Snapshot exceeds 10 MiB" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD((folder.name + slot).toByteArray())
        val encoded = cipher.doFinal(plain)
        val target = file.startWrite()
        try {
            target.write(cipher.iv)
            target.write(encoded)
            file.finishWrite(target)
        } catch (e: Throwable) { file.failWrite(target); throw e }
    }
    @Synchronized fun read(slot: String): Map<String,String> {
        val file = AtomicFile(File(folder,slot))
        val data = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return emptyMap() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        cipher.updateAAD((folder.name + slot).toByteArray())
        val obj = JSONObject(cipher.doFinal(data,12,data.size-12).decodeToString())
        return obj.keys().asSequence().associateWith { obj.getString(it) }
    }
}

internal data class Revision(val path: String,val before: String?,val after: String?) {
    fun reverse() = Revision(path,after,before)
    fun diff(): String {
        val old = before.orEmpty().lines()
        val new = after.orEmpty().lines()
        val first = (0 until minOf(old.size,new.size)).firstOrNull { old[it] != new[it] } ?: minOf(old.size,new.size)
        var last = 0
        while (last + first < minOf(old.size,new.size) && old[old.lastIndex-last] == new[new.lastIndex-last]) last++
        return "$path · line " + (first+1) + "\n" +
            (old.subList(first,old.size-last).map { "− $it" } + new.subList(first,new.size-last).map { "+ $it" })
                .joinToString("\n").take(12000)
    }
}

private fun projectTextSnapshot(storage:WorkspaceStorage,path:String):TextFileSnapshot? {
    WorkspaceSafety.validatePath(path)
    require(isAiWorkspaceTextFile(path)) { "Unsupported source path $path" }
    if (!storage.exists(path)) return null
    require((findWorkspaceEntry(storage,path)?.sizeBytes ?: -1L) in 0L..524288L) { "Source limit is 512 KiB per file" }
    val file = storage.readTextFresh(path)
    require(file.sourceByteLength in 0L..524288L) { "Source limit is 512 KiB per file" }
    require(!file.wasRepaired && !file.hadLeadingBom && file.text == cleaned(file.text)) { "Protected file $path" }
    return file
}
internal fun projectText(storage:WorkspaceStorage,path:String):String? = projectTextSnapshot(storage,path)?.text

internal suspend fun projectSources(storage: WorkspaceStorage): Map<String,String> {
    val files = requireNotNull(chatSnapshot(storage)) { "Could not scan the whole project" }
    val result = linkedMapOf<String,String>()
    var total = 0
    for ((path,entry) in files) {
        currentCoroutineContext().ensureActive()
        if (entry.sizeBytes !in 0..524288L || !isAiWorkspaceTextFile(path)) continue
        val text = try { projectText(storage,path) } catch (_: IllegalArgumentException) { null } ?: continue
        total += text.toByteArray().size
        require(total <= 4*1024*1024 && result.size < 2000) { "Use a smaller project for source checkpoints (4 MiB or 2,000 files)" }
        result[path] = text
    }
    return result
}

internal fun sourceChanges(old: Map<String,String>, new: Map<String,String>) =
    (old.keys + new.keys).filter { old[it] != new[it] }.map { Revision(it,old[it],new[it]) }

internal fun saveSource(storage: WorkspaceStorage, edit: Revision) {
    val path = edit.path
    val current=projectTextSnapshot(storage,path)
    check(current?.text == edit.before) { "$path changed. Review the latest version." }
    when {
        edit.after == null -> WorkspaceSafety.moveToTrash(storage,path,expectedBytes=requireNotNull(current).text.toByteArray(Charsets.UTF_8))
        edit.before == null -> changeChatFile(storage,ToolCall(ChatTool.CREATE,path,edit.after))
        else -> {
            // The same validated fresh read supplies the exact raw-byte
            // baseline. Do not check text and then perform an unconditional
            // write that could erase a later outside edit.
            val expected=checkNotNull(requireNotNull(current).sourceSha256){"Could not verify saved file bytes. Review the latest version."}
            storage.writeTextIfUnchanged(path,edit.after,expected)
        }
    }
}

/** Validate the entire batch first. Keep the journal until verification or a verified rollback. */
internal fun applyRevisions(storage: WorkspaceStorage, records: ProjectRecords, changes: List<Revision>) {
    require(changes.isNotEmpty() && changes.distinctBy { it.path }.size == changes.size)
    check(records.read("pending").isEmpty()) { "Recover the interrupted transaction first" }
    changes.forEach {
        check(projectText(storage,it.path) == it.before) { "Stale edit for " + it.path }
        require(it.after == null || (it.after == cleaned(it.after) && it.after.toByteArray().size <= 524288))
    }
    fun journal(items:List<Revision>)=items.associate { it.path to JSONObject()
        .put("old",it.before ?: JSONObject.NULL).put("new",it.after ?: JSONObject.NULL).toString() }
    records.save("pending",journal(changes))
    val attempted=mutableListOf<Revision>()
    val verifiedApplied=mutableListOf<Revision>()
    try {
        changes.forEach {
            attempted+=it
            saveSource(storage,it)
            check(projectText(storage,it.path) == it.after)
            verifiedApplied+=it
        }
    } catch (error: Exception) {
        // Only undo edits whose actual publication was verified in this run.
        // An unattempted revision with its proposed after-text on disk may
        // belong to an outside writer; its equality proves no ownership.
        verifiedApplied.asReversed().forEach {
            runCatching {
                if(projectText(storage,it.path)==it.after)saveSource(storage,it.reverse())
            }
        }
        // Keep uncertain attempted files for explicit recovery. Never add an
        // unrelated, unattempted file to the rollback list. The original
        // atomic journal is retained if saving the reduced record fails.
        val outstanding=attempted.filterNot{
            runCatching{projectText(storage,it.path)==it.before}.getOrDefault(false)
        }
        runCatching{records.save("pending",journal(outstanding))}.onFailure{error.addSuppressed(it)}
        throw error
    }
    records.save("pending",emptyMap())
}

internal fun pendingRecoveryPlan(storage: WorkspaceStorage,records:ProjectRecords):List<Revision> =
    records.read("pending").toSortedMap().mapNotNull { (path,row) ->
        val data = JSONObject(row)
        val old = if (data.isNull("old")) null else data.getString("old")
        val new = if (data.isNull("new")) null else data.getString("new")
        val current = projectText(storage,path)
        check(current == old || current == new) { "Resolve a conflicting external edit to $path first" }
        if (current == old) null else Revision(path,new,old)
    }
internal fun recoverTransaction(storage: WorkspaceStorage, records: ProjectRecords, expected:List<Revision>?=null):List<Revision> {
    val rollback=pendingRecoveryPlan(storage,records)
    if(expected!=null)check(rollback==expected){"Interrupted files changed after review. Inspect recovery again."}
    rollback.forEach { saveSource(storage,it); check(projectText(storage,it.path) == it.after) }
    records.save("pending",emptyMap())
    return rollback
}

internal fun contextFor(task:String,files:Map<String,String>,focus:String?):String =
    buildTaskSourceEvidence(task,files,focus).excerpts

