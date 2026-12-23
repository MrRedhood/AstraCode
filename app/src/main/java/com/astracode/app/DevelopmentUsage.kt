package com.astracode.app

import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class DevelopmentUsageCount(val attempted: Long=0,val replies: Long=0,val input: Long=0,val output: Long=0) {
    init { require(attempted in 0..1_000_000_000 && replies in 0..attempted && input in 0..1_000_000_000_000 && output in 0..1_000_000_000_000) }
    fun encode() = JSONObject().put("attempted",attempted).put("replies",replies).put("input",input).put("output",output).toString()
    companion object {
        fun decode(value: String?) = if (value == null) DevelopmentUsageCount() else JSONObject(value).let {
            DevelopmentUsageCount(it.getLong("attempted"),it.getLong("replies"),it.getLong("input"),it.getLong("output"))
        }
    }
}

private const val UsageSlot = "development-usage-v1"
internal fun developmentTokenEstimate(text: String): Long = (text.length.toLong()+3L)/4L

internal fun updateDevelopmentUsage(old: Map<String,String>,label: String,estimate: Long,reply: Boolean): Map<String,String> {
    require(estimate in 0..10_000_000)
    require(label.length in 1..240 && label.none(Char::isISOControl) && cleaned(label) == label)
    val key = if (label in old || old.size < 48) label else "Other development routes"
    val value = DevelopmentUsageCount.decode(old[key])
    val next = if (reply) {
        require(value.replies < value.attempted) { "No recorded attempt for this reply" }
        value.copy(replies=value.replies+1,output=value.output+estimate)
    } else value.copy(attempted=value.attempted+1,input=value.input+estimate)
    return old + (key to next.encode())
}

internal class DevelopmentUsageLedger(private val records: ProjectRecords) {
    private val lock = Mutex()
    suspend fun record(label: String,estimate: Long,reply: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock { records.save(UsageSlot,updateDevelopmentUsage(records.read(UsageSlot),label,estimate,reply)) }
    }
    fun report(): String = renderDevelopmentUsage(records.read(UsageSlot))
}

internal fun renderDevelopmentUsage(rows: Map<String,String>): String = buildString {
    appendLine("Development requests · approximate text tokens only; no billing or media token claims. Attempted does not confirm provider receipt.")
    if (rows.isEmpty()) appendLine("No development requests recorded yet.")
    rows.toSortedMap().forEach { (label,json) ->
        val count = DevelopmentUsageCount.decode(json)
        appendLine("$label · ${count.attempted} attempts, ${count.replies} returned replies; ~${count.input} input tokens, ~${count.output} output tokens across returned replies.")
    }
}
