package com.astracode.app

import com.astracode.connectors.AiTokenUsage
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class DevelopmentUsageCount(
    val attempted: Long=0,val replies: Long=0,val input: Long=0,val output: Long=0,
    val settled: Long=replies,val inputReported: Long=0,val inputCount: Long=0,
    val outputReported: Long=0,val outputCount: Long=0,val cachedReported: Long=0,val cachedCount: Long=0,
    val costUsd: Double=0.0,val pricedCount: Long=0
) {
    init {
        require(attempted in 0..1_000_000_000 && replies in 0..settled && settled in 0..attempted &&
            listOf(input,output,inputReported,outputReported,cachedReported).all { it in 0..1_000_000_000_000 } &&
            listOf(inputCount,outputCount,cachedCount,pricedCount).all { it in 0..settled } &&
            costUsd.isFinite() && costUsd in 0.0..1_000_000_000_000.0)
    }
    fun encode() = JSONObject().put("attempted",attempted).put("replies",replies).put("input",input).put("output",output)
        .put("settled",settled).put("inputReported",inputReported).put("inputCount",inputCount)
        .put("outputReported",outputReported).put("outputCount",outputCount).put("cachedReported",cachedReported)
        .put("cachedCount",cachedCount).put("costUsd",costUsd).put("pricedCount",pricedCount).toString()
    companion object {
        fun decode(value: String?) = if (value == null) DevelopmentUsageCount() else JSONObject(value).let {
            DevelopmentUsageCount(it.getLong("attempted"),it.getLong("replies"),it.getLong("input"),it.getLong("output"),
                it.optLong("settled",it.getLong("replies")),it.optLong("inputReported"),it.optLong("inputCount"),
                it.optLong("outputReported"),it.optLong("outputCount"),it.optLong("cachedReported"),it.optLong("cachedCount"),
                it.optDouble("costUsd",0.0),it.optLong("pricedCount"))
        }
    }
}

private const val UsageSlot = "development-usage-v1"
internal fun developmentTokenEstimate(text: String): Long = (text.length.toLong()+3L)/4L
private fun usageKey(old:Map<String,String>,label:String):String {
    require(label.length in 1..240 && label.none(Char::isISOControl) && cleaned(label) == label)
    return if(label in old || old.size<48)label else "Other development routes"
}
internal fun updateDevelopmentUsage(old: Map<String,String>,label: String,estimate: Long,reply: Boolean): Map<String,String> {
    require(estimate in 0..10_000_000)
    if(reply)return updateDevelopmentOutcome(old,label,estimate,true,null)
    val key=usageKey(old,label)
    val value=DevelopmentUsageCount.decode(old[key])
    return old+(key to value.copy(attempted=value.attempted+1,input=value.input+estimate).encode())
}
internal fun updateDevelopmentOutcome(old:Map<String,String>,label:String,outputEstimate:Long,replied:Boolean,metered:AiTokenUsage?):Map<String,String> {
    require(outputEstimate in 0..10_000_000 && (replied || outputEstimate==0L))
    val key=usageKey(old,label)
    val value=DevelopmentUsageCount.decode(old[key])
    require(value.settled<value.attempted) { "No recorded attempt for this outcome." }
    fun valid(tokens:Long?)=tokens?.takeIf { it in 0..1_000_000_000 }
    val input=valid(metered?.inputTokens);val output=valid(metered?.outputTokens);val cached=valid(metered?.cachedInputTokens)
    val cost=metered?.estimatedCostUsd?.takeIf { it.isFinite() && it in 0.0..1_000_000.0 }
    val next=value.copy(settled=value.settled+1,replies=value.replies+(if(replied)1 else 0),
        output=value.output+outputEstimate,inputReported=value.inputReported+(input?:0),inputCount=value.inputCount+(if(input!=null)1 else 0),
        outputReported=value.outputReported+(output?:0),outputCount=value.outputCount+(if(output!=null)1 else 0),
        cachedReported=value.cachedReported+(cached?:0),cachedCount=value.cachedCount+(if(cached!=null)1 else 0),
        costUsd=value.costUsd+(cost?:0.0),pricedCount=value.pricedCount+(if(cost!=null)1 else 0))
    return old+(key to next.encode())
}

internal class DevelopmentUsageLedger(private val records: ProjectRecords) {
    private val lock = Mutex()
    suspend fun record(label: String,estimate: Long,reply: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock { records.save(UsageSlot,updateDevelopmentUsage(records.read(UsageSlot),label,estimate,reply)) }
    }
    suspend fun outcome(label:String,outputEstimate:Long,replied:Boolean,metered:AiTokenUsage?)=withContext(Dispatchers.IO) {
        lock.withLock { records.save(UsageSlot,updateDevelopmentOutcome(records.read(UsageSlot),label,outputEstimate,replied,metered)) }
    }
    fun report(): String = renderDevelopmentUsage(records.read(UsageSlot))
}

internal fun renderDevelopmentUsage(rows: Map<String,String>): String = buildString {
    appendLine("Development requests · approximate text estimates and provider-reported metrics shown separately. Attempts do not confirm provider receipt; priced subset is estimated, not billing.")
    if (rows.isEmpty()) appendLine("No development requests recorded yet.")
    rows.toSortedMap().forEach { (label,json) ->
        val count = DevelopmentUsageCount.decode(json)
        appendLine("$label · ${count.attempted} attempts, ${count.replies} returned replies; ${count.settled-count.replies} recorded interrupted/failed outcomes; ~${count.input} input tokens, ~${count.output} output tokens for returned replies.")
        if(count.settled<count.attempted)appendLine("  ${count.attempted-count.settled} outcomes unrecorded (older or interrupted accounting).")
        if(count.inputCount>0) appendLine("  Reported input ${count.inputReported} for ${count.inputCount}/${count.attempted} requests")
        if(count.outputCount>0) appendLine("  Reported output ${count.outputReported} for ${count.outputCount}/${count.attempted} requests")
        if(count.cachedCount>0) appendLine("  Reported cached input ${count.cachedReported} for ${count.cachedCount}/${count.attempted} requests")
        if(count.pricedCount>0) appendLine("  Estimated USD "+String.format(java.util.Locale.US,"%.5f",count.costUsd)+" for ${count.pricedCount}/${count.attempted} requests")
        else appendLine("  No price data reported.")
    }
}
