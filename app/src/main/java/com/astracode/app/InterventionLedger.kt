package com.astracode.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal data class Intervention(val id: String,val title: String,val origin: String,val at: Long,val process: String,val interrupted: Boolean) {
    fun encode() = JSONObject().put("title",title).put("origin",origin).put("at",at).put("process",process)
        .put("interrupted",interrupted).toString()
    fun isInterrupted(current: String) = interrupted || process != current
    companion object {
        fun decode(id: String,text: String): Intervention = JSONObject(text).let {
            Intervention(id,it.getString("title"),it.getString("origin"),it.getLong("at"),it.getString("process"),it.getBoolean("interrupted"))
        }
    }
}
private const val InterventionSlot = "pending-interventions"
private val interventionProcess = UUID.randomUUID().toString()
private val interventionLock = Mutex()

internal fun interventionTitle(title: String) = cleaned(title.take(1000)).filterNot(Char::isISOControl).take(140).ifBlank { "Review requested" }

internal fun unresolvedInterventions(rows: Map<String,String>,current: String): List<Intervention> =
    rows.map { (id,data) -> Intervention.decode(id,data) }.sortedByDescending { it.at }.map { if (it.isInterrupted(current)) it.copy(interrupted=true) else it }

internal class InterventionLedger(private val records: ProjectRecords,private val origin: String) {
    init { require(origin in setOf("Chat","Development")) }
    suspend fun begin(title: String): String = withContext(Dispatchers.IO) {
        interventionLock.withLock {
            val id = UUID.randomUUID().toString()
            val rows = records.read(InterventionSlot).toMutableMap()
            val interrupted = unresolvedInterventions(rows,interventionProcess).filter { it.interrupted }
            // Retain the newest bounded history and never silently discard a live decision.
            interrupted.asReversed().take((rows.size-39).coerceAtLeast(0)).forEach { rows.remove(it.id) }
            require(rows.size < 40) { "Too many active review requests." }
            rows[id] = Intervention(id,interventionTitle(title),origin,System.currentTimeMillis(),interventionProcess,false).encode()
            records.save(InterventionSlot,rows)
            id
        }
    }
    suspend fun finish(id: String,interrupted: Boolean) = withContext(Dispatchers.IO) {
        interventionLock.withLock {
            val rows = records.read(InterventionSlot).toMutableMap()
            rows[id]?.let { saved ->
                if (interrupted) rows[id] = Intervention.decode(id,saved).copy(interrupted=true).encode()
                else rows.remove(id)
                records.save(InterventionSlot,rows)
            }
        }
    }
    suspend fun list(): List<Intervention> = withContext(Dispatchers.IO) {
        interventionLock.withLock { unresolvedInterventions(records.read(InterventionSlot),interventionProcess) }
    }
    suspend fun dismiss(id: String) = withContext(Dispatchers.IO) {
        interventionLock.withLock {
            val rows = records.read(InterventionSlot).toMutableMap()
            rows[id]?.let {
                require(Intervention.decode(id,it).isInterrupted(interventionProcess)) { "Respond to the active review instead." }
                rows.remove(id)
                records.save(InterventionSlot,rows)
            }
        }
    }
}
