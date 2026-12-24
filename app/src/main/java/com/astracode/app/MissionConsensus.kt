package com.astracode.app

import com.astracode.connectors.AiWorker
import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ConsensusVerdict { ACCEPTED,REJECTED,INVALID,UNAVAILABLE }
internal data class MissionConsensusEvidence(val key:String,val label:String,val verdict:ConsensusVerdict,val evidence:String)

internal fun reviewerRouteKey(provider:String,model:String)=contentId((provider+"\u0000"+model).toByteArray())
internal fun dedicatedReviewRole(worker:AiWorker):Boolean =
    Regex("(?i)\\b(review|reviewer|audit|auditor|verifier|verification)\\b").containsMatchIn(worker.role)
internal fun selectConsensusReviewers(workers:List<AiWorker>,authorKeys:Set<String>):List<AiWorker> =
    workers.filter(::dedicatedReviewRole).filter { reviewerRouteKey(it.provider.id,it.model) !in authorKeys }
        .distinctBy { reviewerRouteKey(it.provider.id,it.model) }.take(2)

internal fun parseIndependentReview(key:String,label:String,raw:String):MissionConsensusEvidence {
    val parsed=runCatching { ContractJson(raw.trim()).parse() as? Map<*,*> }.getOrNull()
    val passed=parsed?.get("passed") as? Boolean
    val reason=(parsed?.get("evidence") as? String)?.let(::cleaned)?.trim()?.take(600)
    if(parsed?.keys!=setOf("passed","evidence") || passed==null || reason.isNullOrBlank())
        return MissionConsensusEvidence(key,label,ConsensusVerdict.INVALID,"Reviewer did not return the required structured decision and evidence.")
    if(ExternalInstructionGuard.detect(reason).isNotEmpty()) return MissionConsensusEvidence(key,label,ConsensusVerdict.INVALID,
        "Suspicious external reviewer instructions were withheld.")
    return MissionConsensusEvidence(key,label,if(passed)ConsensusVerdict.ACCEPTED else ConsensusVerdict.REJECTED,reason)
}
// Never silently truncate a changed line or file before an acceptance decision.
internal fun completeConsensusDiff(changes:List<Revision>,limit:Int=15000):String = buildString {
    for(change in changes) {
        val before=change.before?.lines().orEmpty()
        val after=change.after?.lines().orEmpty()
        val prefix=(0 until minOf(before.size,after.size)).firstOrNull { before[it]!=after[it] } ?: minOf(before.size,after.size)
        var suffix=0
        while(prefix+suffix<minOf(before.size,after.size) && before[before.lastIndex-suffix]==after[after.lastIndex-suffix])suffix++
        append(change.path).append(" · ").append(if(change.before==null)"created" else if(change.after==null)"deleted" else "changed")
            .append(" · line ").append(prefix+1).append('\n')
        require(length<=limit) { "Independent review requires a smaller source diff." }
        for(line in before.subList(prefix,before.size-suffix)) {
            require(line.length<=limit-length-3) { "Independent review requires a smaller source diff." }
            append("- ").append(line).append('\n')
        }
        for(line in after.subList(prefix,after.size-suffix)) {
            require(line.length<=limit-length-3) { "Independent review requires a smaller source diff." }
            append("+ ").append(line).append('\n')
        }
    }
}

internal fun consensusSatisfied(rows:List<MissionConsensusEvidence>,authors:Set<String>):Boolean =
    rows.size==2 && rows.map { it.key }.distinct().size==2 && rows.all { it.key !in authors && it.verdict==ConsensusVerdict.ACCEPTED }

internal fun encodeConsensusEvidence(rows:List<MissionConsensusEvidence>):String=JSONArray().apply {
    require(rows.size<=2)
    rows.forEach { row -> put(JSONObject().put("key",row.key).put("label",cleaned(row.label).take(160))
        .put("verdict",row.verdict.name).put("evidence",cleaned(row.evidence).take(600))) }
}.toString()
internal fun decodeConsensusEvidence(raw:String?):List<MissionConsensusEvidence> {
    if(raw.isNullOrBlank())return emptyList()
    val data=JSONArray(raw);require(data.length()<=2)
    return List(data.length()) { i ->
        val row=data.getJSONObject(i);val key=row.getString("key");require(key.matches(Regex("[a-f0-9]{64}")))
        MissionConsensusEvidence(key,cleaned(row.getString("label")).take(160),
            ConsensusVerdict.valueOf(row.getString("verdict")),cleaned(row.getString("evidence")).take(600))
    }
}

internal suspend fun DevelopmentRun.runMissionConsensus(prompt:String):Pair<Boolean,String> {
    val authors=missionAuthorRoutes.toSet()
    val reviewers=eligibleConsensusReviewers(authors)
    require(reviewers.size==2) { "Two distinct configured reviewer routes separate from implementation routes are required." }
    val safe=cleaned(prompt)
    require(safe.length<=30000)
    withContext(Dispatchers.IO){reviewers.forEach{checkedWorkerEndpoint(it,reviewers)}}
    val labels=reviewers.joinToString("\n") { developmentRouteLabel(it.provider,it.model,it.baseUrl)+" · "+it.role }
    check(gate.review("Run two independent mission reviews?",
        "Both selected configured API routes receive exactly the reviewed diff/check excerpt below. Each may charge separately. No tool calls or extra project context.\n"+labels+"\n\n"+safe,
        "Run both reviews"))
    val rows=mutableListOf<MissionConsensusEvidence>()
    for(worker in reviewers) {
        val key=reviewerRouteKey(worker.provider.id,worker.model)
        val label=cleaned(worker.provider.displayName+" / "+worker.model).take(160)
        val row=try { parseIndependentReview(key,label,requestConsensusReviewer(worker,safe,reviewers)) }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){MissionConsensusEvidence(key,label,ConsensusVerdict.UNAVAILABLE,"Reviewer request did not complete; no substitute used.")}
        rows+=row
        saveMission(requireNotNull(mission).copy(consensusReviews=rows.toList()),"Independent reviewer · $label · ${row.verdict.name}")
    }
    val text=rows.joinToString("\n"){ "${it.label} · ${it.verdict.name} · ${it.evidence}" }
    return consensusSatisfied(rows,authors) to text
}
