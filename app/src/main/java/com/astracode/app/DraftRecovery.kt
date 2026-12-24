package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiRecovery
import com.astracode.connectors.AiRecoveredDraftSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Serialize disk updates off the UI thread. A closed chat never retains the activity. */
internal class DraftRecovery(context: Context, private val prefs: SharedPreferences, private val workspace: String) {
    private val app = context.applicationContext
    private val key = "save_drafts_$workspace"
    var enabled by mutableStateOf(prefs.getBoolean(key, false))
        private set
    var failed by mutableStateOf(false)
        private set

    private data class Slot(val workspace: String, val thread: String?)
    private class Pending(val value: String) { var job: ScheduledFuture<*>? = null }

    private companion object {
        val queue = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        val pending = mutableMapOf<Slot, Pending>()
    }

    fun enable(value: Boolean, current: String?, text: String) {
        prefs.edit().putBoolean(key, value).apply()
        enabled = value
        failed = false
        if (value) {
            save(current, text)
        } else {
            synchronized(pending) {
                pending.keys.filter { it.workspace == workspace }.forEach { pending.remove(it)?.job?.cancel(false) }
                queue.execute {
                    try { AiConversationStore(app).use { AiRecovery(it).clearDrafts(workspace) } }
                    catch (_: Exception) { failed = true }
                }
            }
        }
    }

    fun save(thread: String?, text: String) {
        if (!enabled) return
        val slot = Slot(workspace, thread)
        val next = Pending(if (text.length <= 65536) text else "")
        synchronized(pending) {
            pending.put(slot, next)?.job?.cancel(false)
            next.job = queue.schedule({
                try {
                    if (prefs.getBoolean(key, false)) AiConversationStore(app).use {
                        AiRecovery(it).saveDraft(workspace, thread, next.value)
                    }
                } catch (_: Exception) { failed = true }
                finally { synchronized(pending) { if (pending[slot] === next) pending.remove(slot) } }
            }, if (next.value.isEmpty()) 0L else 350L, TimeUnit.MILLISECONDS)
        }
    }

    suspend fun load(thread: String?): String? = withContext(Dispatchers.IO) {
        if (!prefs.getBoolean(key, false)) return@withContext null
        val current = synchronized(pending) { pending[Slot(workspace, thread)] }
        if (current != null) return@withContext current.value
        try { AiConversationStore(app).use { AiRecovery(it).draft(workspace, thread) } }
        catch (_: Exception) { failed = true; null }
    }

    /** Only committed encrypted slots are listed; pending exact clears are hidden immediately. */
    suspend fun retainedSlots():List<AiRecoveredDraftSlot> = withContext(Dispatchers.IO) {
        if(!prefs.getBoolean(key,false))return@withContext emptyList()
        val saved=AiConversationStore(app).use{AiRecovery(it).listDraftSlots(workspace)}
        synchronized(pending){saved.filterNot{pending[Slot(workspace,it.threadId)]?.value?.isBlank()==true}}
    }

    /** Discard only the inspected encrypted receipt and the exact reviewed live
     * text's queued save. A different/newly committed save belongs to a newer
     * draft; do not cancel it or delete its ciphertext. */
    suspend fun discard(thread:String?,expected:AiRecoveredDraftSlot?,reviewedLiveText:String?):Boolean=withContext(Dispatchers.IO){
        try{
            val slot=Slot(workspace,thread)
            require(expected==null||expected.threadId==thread)
            val future=synchronized(pending){
                val captured=pending[slot]
                if(captured!=null&&captured.value!=reviewedLiveText)return@withContext false
                queue.submit<Boolean>{
                    // A save already running may commit a new encrypted version
                    // before this serialized task starts. Refuse, then refresh.
                    if(synchronized(pending){pending[slot]!==captured})return@submit false
                    val removed=AiConversationStore(app).use{AiRecovery(it).discardReviewedDraft(workspace,thread,expected)}
                    if(!removed)return@submit false
                    synchronized(pending){
                        // A newer edit can be scheduled while the DB call runs.
                        // It must win and remains queued; never cancel that save.
                        if(pending[slot]!==captured)false
                        else {pending.remove(slot)?.job?.cancel(false);true}
                    }
                }
            }
            future.get()
        }catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){failed=true;false}
    }

}
