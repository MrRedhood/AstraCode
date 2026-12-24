package com.astracode.app

import com.astracode.connectors.AiWorker
import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ConsensusVerdict { ACCEPTED,REJECTED,INVALID,UNAVAILABLE }
internal data class MissionConsensusEvidence(val key:String,val label:String,val verdict:ConsensusVerdict,val evidence:String,
    val checklistSha:String="",val assessments:List<MissionChecklistAssessment> = emptyList()){
    init{
        require(checklistSha.isEmpty()||checklistSha.matches(Regex("[a-f0-9]{64}")))
        require(assessments.isEmpty()||checklistSha.isNotEmpty())
    }
}

internal fun reviewerRouteKey(provider:String,model:String)=contentId((provider+"\u0000"+model).toByteArray())
internal fun dedicatedReviewRole(worker:AiWorker):Boolean =
    Regex("(?i)\\b(review|reviewer|audit|auditor|verifier|verification)\\b").containsMatchIn(worker.role)
internal fun selectConsensusReviewers(workers:List<AiWorker>,authorKeys:Set<String>):List<AiWorker> =
    workers.filter(::dedicatedReviewRole).filter { reviewerRouteKey(it.provider.id,it.model) !in authorKeys }
        .distinctBy { reviewerRouteKey(it.provider.id,it.model) }.take(2)

internal fun parseIndependentReview(key:String,label:String,raw:String,checklist:MissionReviewChecklist?=null):MissionConsensusEvidence {
    fun invalid(reason:String)=MissionConsensusEvidence(key,label,ConsensusVerdict.INVALID,reason,checklist?.sha.orEmpty())
    val parsed=runCatching { ContractJson(raw.trim(),maxChars=if(checklist==null)524288 else 48_000).parse() as? Map<*,*> }.getOrNull()
    val passed=parsed?.get("passed") as? Boolean
    val reason=(parsed?.get("evidence") as? String)?.let(::cleaned)?.trim()?.take(600)
    val keys=if(checklist==null)setOf("passed","evidence")else setOf("passed","evidence","criteria")
    if(parsed?.keys!=keys || passed==null || reason.isNullOrBlank())
        return invalid("Reviewer did not return the required structured decision and evidence.")
    if(ExternalInstructionGuard.detect(reason).isNotEmpty())return invalid("Suspicious external reviewer instructions were withheld.")
    if(checklist==null)return MissionConsensusEvidence(key,label,if(passed)ConsensusVerdict.ACCEPTED else ConsensusVerdict.REJECTED,reason)
    val assessments=runCatching{parseMissionChecklistAssessments(parsed?.get("criteria"),checklist)}.getOrNull()
        ?:return invalid("Reviewer checklist is incomplete or contains invalid, duplicate or unknown criteria or evidence references.")
    val resolved=assessments.all{it.verdict==MissionChecklistVerdict.SUPPORTED}
    val accepted=passed&&resolved
    val detail=if(passed&&!resolved)"Reviewer left explicit criteria unresolved despite its overall pass. "+reason else reason
    return MissionConsensusEvidence(key,label,if(accepted)ConsensusVerdict.ACCEPTED else ConsensusVerdict.REJECTED,
        detail.take(600),checklist.sha,assessments)
}
// Compatibility entry for a complete bounded review; never truncate a changed line.
internal fun completeConsensusDiff(changes:List<Revision>,limit:Int=REVIEW_PACKET_BYTES):String=
    buildSourceReviewPacket(changes,limit).wire

internal fun consensusSatisfied(rows:List<MissionConsensusEvidence>,authors:Set<String>):Boolean =
    rows.size==2 && rows.map { it.key }.distinct().size==2 && rows.all { it.key !in authors && it.verdict==ConsensusVerdict.ACCEPTED }

internal fun encodeConsensusEvidence(rows:List<MissionConsensusEvidence>):String=JSONArray().apply {
    require(rows.size<=2)
    rows.forEach { row ->
        val encoded=JSONObject().put("key",row.key).put("label",cleaned(row.label).take(160))
            .put("verdict",row.verdict.name).put("evidence",cleaned(row.evidence).take(600))
        if(row.checklistSha.isNotBlank())encoded.put("checklist",row.checklistSha).put("criteria",encodeMissionChecklistAssessments(row.assessments))
        put(encoded)
    }
}.toString()
internal fun decodeConsensusEvidence(raw:String?):List<MissionConsensusEvidence> {
    if(raw.isNullOrBlank())return emptyList()
    val data=JSONArray(raw);require(data.length()<=2)
    return List(data.length()) { i ->
        val row=data.getJSONObject(i);val key=row.getString("key");require(key.matches(Regex("[a-f0-9]{64}")))
        MissionConsensusEvidence(key,cleaned(row.getString("label")).take(160),
            ConsensusVerdict.valueOf(row.getString("verdict")),cleaned(row.getString("evidence")).take(600),
            row.optString("checklist"),decodeMissionChecklistAssessments(row.optJSONArray("criteria")))
    }
}

internal suspend fun DevelopmentRun.runMissionConsensus(prompt:String,checklist:MissionReviewChecklist?=null):Pair<Boolean,String> {
    val authors=readDurableMissionAuthors()
    val reviewers=eligibleConsensusReviewers(authors)
    require(reviewers.size==2) { "Two distinct configured reviewer routes separate from implementation routes are required." }
    val safe=cleaned(prompt)
    require(safe.length<=30000){"Complete reviewer request exceeds the consensus limit. Shorten criteria or split the mission; no reviewer request sent."}
    withContext(Dispatchers.IO){reviewers.forEach{checkedWorkerEndpoint(it,reviewers)}}
    val labels=reviewers.joinToString("\n") { developmentRouteLabel(it.provider,it.model,it.baseUrl)+" · "+it.role }
    check(gate.review("Run two independent mission reviews?",
        "Both selected configured API routes receive exactly the reviewed diff/check excerpt below. Each may charge separately. No tool calls or extra project context.\n"+labels+"\n\n"+safe,
        "Run both reviews"))
    val rows=mutableListOf<MissionConsensusEvidence>()
    for(worker in reviewers) {
        val key=reviewerRouteKey(worker.provider.id,worker.model)
        val label=cleaned(worker.provider.displayName+" / "+worker.model).take(160)
        val row=try { parseIndependentReview(key,label,requestConsensusReviewer(worker,safe,reviewers),checklist) }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){MissionConsensusEvidence(key,label,ConsensusVerdict.UNAVAILABLE,"Reviewer request did not complete; no substitute used.",checklist?.sha.orEmpty())}
        rows+=row
        saveMission(requireNotNull(mission).copy(consensusReviews=rows.toList()),"Independent reviewer · $label · ${row.verdict.name}")
    }
    val text=rows.joinToString("\n"){ "${it.label} · ${it.verdict.name} · ${it.evidence}" }
    return consensusSatisfied(rows,readDurableMissionAuthors()) to text
}
