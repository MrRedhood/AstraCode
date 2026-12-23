package com.astracode.app

import org.json.JSONArray
import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONObject

internal data class MissionHandoffReceipt(val from:Int,val to:Int,val changedFiles:Int,val excerptChars:Int,
    val digest:String,val truncated:Boolean,val redacted:Boolean) {
    init {
        require(from in 0..3 && to in 0..3 && from!=to && changedFiles in 0..8 &&
            excerptChars in 0..800 && digest.matches(Regex("[a-f0-9]{64}")))
    }
}
internal data class MissionBusDelivery(val context:String,val receipts:List<MissionHandoffReceipt>)

private fun declaredPredecessors(target:Int,size:Int,parents:(Int)->Collection<Int>):Set<Int> {
    val done=linkedSetOf<Int>()
    val visiting=hashSetOf<Int>()
    fun visit(index:Int) {
        require(index in 0 until size && index!=target && index !in visiting) { "Invalid mission communication dependency." }
        if(index in done)return
        visiting+=index
        parents(index).forEach { visit(it-1) }
        visiting-=index;done+=index
    }
    parents(target).forEach { visit(it-1) }
    return done
}

/** Builds actual typed, bounded messages only from validated declared prerequisite-owned proposals. */
internal fun missionBusDelivery(assignments:List<Assignment>,target:Assignment,staged:List<Revision>,
    validated:Set<Int>):MissionBusDelivery {
    val to=assignments.indexOf(target)
    require(to>=0 && assignments.size in 1..4)
    val predecessors=declaredPredecessors(to,assignments.size){assignments[it].after}
    require(validated.containsAll(predecessors)) { "Prerequisite proposals have not all validated." }
    val messages=mutableListOf<String>()
    val receipts=mutableListOf<MissionHandoffReceipt>()
    for(from in predecessors) {
        val paths=assignments[from].paths.toSet()
        val edits=staged.filter { it.path in paths }.sortedBy { it.path }
        require(edits.map { it.path }.distinct().size==edits.size)
        val raw=edits.joinToString("\n") { it.diff() }
        val safe=cleaned(raw)
        require(ExternalInstructionGuard.detect(safe).isEmpty()) { "Potential external instructions in prerequisite proposal. Review locally; no message sent." }
        var size=safe.length.coerceAtMost(800)
        var payload:String
        while(true) {
            if(size in 1 until safe.length && Character.isHighSurrogate(safe[size-1]) && Character.isLowSurrogate(safe[size]))size--
            payload=JSONObject().put("type","validated_prerequisite_proposal")
                .put("senderTask",from+1).put("recipientTask",to+1).put("changedFiles",edits.size)
                .put("excerpt",safe.take(size)).put("truncated",size<safe.length)
                .put("redacted",safe!=raw).toString()
            if(payload.length<=1200)break
            require(size>0)
            size=(size-100).coerceAtLeast(0)
        }
        require(payload.length<=1200)
        messages+=payload
        receipts+=MissionHandoffReceipt(from,to,edits.size,size,contentId(payload.toByteArray()),size<safe.length,safe!=raw)
    }
    return MissionBusDelivery(messages.joinToString("\n").also { require(it.length<=3602) },receipts)
}
internal fun encodeMissionBusReceipts(rows:List<MissionHandoffReceipt>):String {
    require(rows.size<=12 && rows.map { it.from to it.to }.distinct().size==rows.size)
    return JSONArray(rows.map { row -> JSONObject().put("from",row.from).put("to",row.to).put("files",row.changedFiles)
        .put("chars",row.excerptChars).put("digest",row.digest).put("truncated",row.truncated).put("redacted",row.redacted) }).toString()
}
internal fun decodeMissionBusReceipts(raw:String?):List<MissionHandoffReceipt> {
    if(raw.isNullOrBlank())return emptyList()
    require(raw.length<=5000)
    val array=JSONArray(raw);require(array.length()<=12)
    val rows=List(array.length()) { index ->
        val row=array.getJSONObject(index)
        MissionHandoffReceipt(row.getInt("from"),row.getInt("to"),row.getInt("files"),row.getInt("chars"),
            row.getString("digest"),row.getBoolean("truncated"),row.getBoolean("redacted"))
    }
    require(rows.map { it.from to it.to }.distinct().size==rows.size)
    return rows
}
internal fun validateMissionBusReceipts(rows:List<MissionHandoffReceipt>,graph:List<MissionGraphTask>,validated:Set<Int>) {
    require(rows.size<=12 && rows.map { it.from to it.to }.distinct().size==rows.size)
    for(row in rows) {
        require(row.from in validated && row.to in validated && row.from in graph.indices && row.to in graph.indices)
        require(graph[row.from].ordinal==row.from && graph[row.to].ordinal==row.to && row.changedFiles<=graph[row.from].fileCount)
        require(row.from in declaredPredecessors(row.to,graph.size){graph[it].after}) { "Receipt is not a declared handoff." }
    }
}
