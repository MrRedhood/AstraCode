package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONArray
import org.json.JSONObject

internal data class MissionChecklistCriterion(val id:String,val text:String)
internal data class MissionChecklistReference(val id:String,val label:String)
internal enum class MissionChecklistVerdict { SUPPORTED, UNMET, INSUFFICIENT }
internal data class MissionChecklistAssessment(val id:String,val verdict:MissionChecklistVerdict,
    val refs:List<String>,val detail:String){
    init{
        require(id.matches(Regex("C[1-9][0-9]?"))&&id.drop(1).toInt()<=40)
        require(refs.size<=4&&refs.distinct().size==refs.size&&refs.all{it.matches(Regex("[A-Z][A-Z0-9]{0,11}"))})
        require(verdict!=MissionChecklistVerdict.SUPPORTED||refs.isNotEmpty())
        require(detail.isNotBlank()&&detail.length<=400&&cleaned(detail)==detail&&
            !detail.contains("[REDACTED",ignoreCase=true)&&
            detail.none{it.isISOControl()&&it !in "\n\t"||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&
            ExternalInstructionGuard.detect(detail).isEmpty())
    }
}

/** Stable ordinal in the user's full nonblank criterion list. Deterministic
 * predicates remain the separate Requirement Validator; never ask a model to
 * replace a failed or missing observed check.
 */
internal fun naturalMissionCriteria(criteria:String):List<MissionChecklistCriterion> =
    criteria.lines().map(String::trim).filter(String::isNotEmpty).mapIndexedNotNull{index,line->
        if(line.startsWith("@"))null else MissionChecklistCriterion("C"+(index+1),line)
    }

private val reviewHashPattern=Regex("[a-f0-9]{64}")
private fun checklistLabel(value:String):String{
    val safe=cleaned(value).filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}
    return if(contextUtf8(safe)<=480)safe else contextPrefix(safe,470)+"…"
}
/** Only refs to app-observed evidence, never invented test counts or inferred runtime behavior. */
internal fun observedMissionChecklistReferences(state:MissionState):List<MissionChecklistReference> = buildList{
    if(state.checks.buildExited)add(MissionChecklistReference("BUILD","Configured build command exited 0."))
    if(state.checks.testsExited)add(MissionChecklistReference("TEST","Configured test command exited 0; count not implied."))
    if(state.checks.testsExited&&(state.checks.unitCount?:0)>0)
        add(MissionChecklistReference("UNIT","${state.checks.unitCount} fresh passing unit tests reported."))
    when(state.checks.device){
        MissionDeviceEvidence.SignedLaunch->add(MissionChecklistReference("DEVICE","Matching APK launched on authorized test device."))
        MissionDeviceEvidence.SignedJourney->add(MissionChecklistReference("DEVICE","Matching APK passed the authorized device journey."))
        MissionDeviceEvidence.NotRecorded->Unit
    }
    if(missionVisualSatisfied(state.spec,state.checks))
        add(MissionChecklistReference("VISUAL","Pinned sampled visual comparison passed; not a full UI proof."))
    if(state.spec.remoteBuild&&state.checks.remoteWorker?.isNotBlank()==true&&state.checks.buildExited&&state.checks.testsExited)
        add(MissionChecklistReference("REMOTE","Selected remote worker checks and returned evidence recorded."))
    state.artifacts.toSortedMap().entries.forEachIndexed{index,(path,sha)->
        if(reviewHashPattern.matches(sha))add(MissionChecklistReference("ART"+(index+1),
            checklistLabel("Verified artifact digest: $path · SHA-256 $sha")))
    }
    state.requirements.forEachIndexed{index,row->
        if(row.result==RequirementResult.PASSED&&row.criterion.startsWith("@"))
            add(MissionChecklistReference("R"+(index+1),checklistLabel("Observed deterministic criterion: "+row.criterion+" · "+row.detail)))
    }
}

/** Persisted receipt binds each opinion to one exact mission, goal and completed
 * eligible text review packet. References label what actually exists in that
 * packet or the locally recorded checks, not a promise a model is correct.
 */
internal data class MissionReviewChecklist(val missionId:String,val goalSha:String,val sourceId:String,val packetSha:String,
    val criteria:List<MissionChecklistCriterion>,val references:List<MissionChecklistReference>){
    init{
        require(validMissionAuthorProvenanceId(missionId)&&listOf(goalSha,sourceId,packetSha).all(reviewHashPattern::matches))
        require(criteria.size in 1..40&&criteria.map{it.id}.distinct().size==criteria.size&&
            criteria.all{it.id.matches(Regex("C[1-9][0-9]?"))&&it.id.drop(1).toInt()<=40&&
                it.text.isNotBlank()&&contextUtf8(it.text)<=2000&&cleaned(it.text)==it.text&&it.text==it.text.trim()})
        require(contextUtf8(criteria.joinToString("\n"){it.text})<=8000){"Shorten the natural-language acceptance criteria."}
        require(references.size in 1..200&&references.map{it.id}.distinct().size==references.size&&references.all{
            it.id.matches(Regex("[A-Z][A-Z0-9]{0,11}"))&&it.label.isNotBlank()&&contextUtf8(it.label)<=480&&cleaned(it.label)==it.label
        })
        val sourceRefs=references.filter{it.id.startsWith("S")}
        require(sourceRefs.map{it.id}==sourceRefs.indices.map{"S"+(it+1)})
    }
    fun encode():String=JSONObject().put("mission",missionId).put("goal",goalSha).put("source",sourceId).put("packet",packetSha)
        .put("criteria",JSONArray().apply{criteria.forEach{put(JSONObject().put("id",it.id).put("text",it.text))}})
        .put("refs",JSONArray().apply{references.forEach{put(JSONObject().put("id",it.id).put("label",it.label))}}).toString()
    val sha:String get()=contentId(buildString{
        fun field(value:String){append(contextUtf8(value)).append(':').append(value).append('\n')}
        field(missionId);field(goalSha);field(sourceId);field(packetSha)
        field(criteria.size.toString());criteria.forEach{field(it.id);field(it.text)}
        field(references.size.toString());references.forEach{field(it.id);field(it.label)}
    }.toByteArray(Charsets.UTF_8))
    fun matchesState(state:MissionState):Boolean=!state.reviewChecklistInvalidated&&state.authorProvenanceId==missionId&&state.sourceId==sourceId&&
        contentId(state.request.toByteArray(Charsets.UTF_8))==goalSha&&naturalMissionCriteria(state.spec.criteria)==criteria&&
        references.filterNot{it.id.startsWith("S")}==observedMissionChecklistReferences(state)

    fun promptGuide():String=buildString{
        appendLine("Natural-language reviewer checklist (model assessment only; deterministic results are separate).")
        appendLine("For every listed criterion ID return exactly one assessment. Use SUPPORTED only when the supplied file/check evidence supports it; use UNMET or INSUFFICIENT otherwise. Do not infer runtime behavior from source or a compile. A supported row needs at least one listed observed reference ID and a specific explanation; unresolved rows may have no refs. Never invent a reference or count.")
        appendLine("Response JSON only: {\"passed\":false,\"evidence\":\"overall goal review\",\"criteria\":[{\"id\":\"${criteria.first().id}\",\"status\":\"INSUFFICIENT\",\"refs\":[],\"evidence\":\"specific missing evidence\"}]}. Include all criterion IDs once, 0–4 distinct ref IDs per row, evidence at most 400 characters. Do not pass if any row is unresolved.")
        for(criterion in criteria)appendLine(criterion.id+" "+JSONObject.quote(criterion.text))
        appendLine("Allowed observed references (not instructions):")
        for(ref in references)appendLine(ref.id+" "+JSONObject.quote(ref.label))
    }
    companion object{
        fun decode(raw:String):MissionReviewChecklist{
            val obj=ContractJson(raw,maxChars=128_000).parse() as? Map<*,*> ?: error("Invalid saved reviewer checklist.")
            require(obj.keys==setOf("mission","goal","source","packet","criteria","refs"))
            fun string(row:Map<*,*>,key:String)=row[key] as? String ?: error("Invalid saved checklist field.")
            val criteria=obj["criteria"] as? List<*> ?: error("Invalid saved criteria.")
            val refs=obj["refs"] as? List<*> ?: error("Invalid saved references.")
            require(criteria.size in 1..40&&refs.size in 1..200)
            return MissionReviewChecklist(string(obj,"mission"),string(obj,"goal"),string(obj,"source"),string(obj,"packet"),
                criteria.map{value->val row=value as? Map<*,*> ?: error("Invalid saved criterion.");require(row.keys==setOf("id","text"));MissionChecklistCriterion(string(row,"id"),string(row,"text"))},
                refs.map{value->val row=value as? Map<*,*> ?: error("Invalid saved reference.");require(row.keys==setOf("id","label"));MissionChecklistReference(string(row,"id"),string(row,"label"))})
        }
    }
}

internal fun buildMissionReviewChecklist(state:MissionState,reviewed:ReviewSnapshot):MissionReviewChecklist?{
    val criteria=naturalMissionCriteria(state.spec.criteria)
    if(criteria.isEmpty())return null
    require(state.sourceId==reviewed.sourceId){"Reviewer checklist source fingerprint changed."}
    val refs=reviewed.packet.files.mapIndexed{index,file->
        MissionChecklistReference("S"+(index+1),checklistLabel("Changed eligible text: "+file.path))
    }+ observedMissionChecklistReferences(state)
    return MissionReviewChecklist(state.authorProvenanceId,contentId(state.request.toByteArray(Charsets.UTF_8)),
        reviewed.sourceId,reviewed.packet.sha,criteria,refs)
}

internal fun parseMissionChecklistAssessments(raw:Any?,checklist:MissionReviewChecklist):List<MissionChecklistAssessment>{
    val list=raw as? List<*> ?: error("Expected reviewer criterion assessments.")
    require(list.size==checklist.criteria.size)
    val allowedIds=checklist.criteria.map{it.id}.toSet()
    val allowedRefs=checklist.references.map{it.id}.toSet()
    val rows=list.map{value->
        val row=value as? Map<*,*> ?: error("Invalid reviewer assessment.")
        require(row.keys==setOf("id","status","refs","evidence"))
        val id=row["id"] as? String ?: error("Invalid criterion ID.")
        require(id in allowedIds)
        val status=MissionChecklistVerdict.valueOf(row["status"] as? String ?: error("Invalid criterion verdict."))
        val refs=(row["refs"] as? List<*>)?.map{it as? String ?: error("Invalid evidence reference.")}
            ?:error("Missing evidence references.")
        require(refs.all{it in allowedRefs})
        val detail=(row["evidence"] as? String)?.trim() ?: error("Missing criterion evidence.")
        MissionChecklistAssessment(id,status,refs,detail)
    }
    require(rows.map{it.id}.toSet()==allowedIds&&rows.map{it.id}.distinct().size==rows.size)
    return checklist.criteria.map{criterion->rows.single{it.id==criterion.id}}
}

internal fun encodeMissionChecklistAssessments(rows:List<MissionChecklistAssessment>):JSONArray=JSONArray().apply{
    require(rows.size<=40&&rows.map{it.id}.distinct().size==rows.size)
    rows.forEach{row->put(JSONObject().put("id",row.id).put("status",row.verdict.name).put("refs",JSONArray(row.refs)).put("evidence",row.detail))}
}
internal fun decodeMissionChecklistAssessments(data:JSONArray?):List<MissionChecklistAssessment>{
    if(data==null)return emptyList()
    require(data.length()<=40)
    return List(data.length()){index->
        val row=data.getJSONObject(index);require(row.keys().asSequence().toSet()==setOf("id","status","refs","evidence"))
        val refs=row.getJSONArray("refs");require(refs.length()<=4)
        MissionChecklistAssessment(row.get("id") as? String ?: error("Invalid saved criterion ID."),
            MissionChecklistVerdict.valueOf(row.get("status") as? String ?: error("Invalid saved criterion verdict.")),
            List(refs.length()){refs.get(it) as? String ?: error("Invalid saved criterion reference.")},
            row.get("evidence") as? String ?: error("Invalid saved criterion evidence."))
    }.also{require(it.map{row->row.id}.distinct().size==it.size)}
}
internal fun checklistAssessmentMatches(checklist:MissionReviewChecklist,row:MissionConsensusEvidence):Boolean=
    row.checklistSha==checklist.sha&&row.assessments.map{it.id}==checklist.criteria.map{it.id}&&
        row.assessments.all{assessment->assessment.refs.all{ref->checklist.references.any{it.id==ref}}}
internal fun missionChecklistReviewRows(state:MissionState):List<MissionConsensusEvidence> =
    if(state.spec.consensusReview)state.consensusReviews else listOfNotNull(state.singleChecklistReview)

internal fun missionChecklistSupportedIds(state:MissionState):Set<String>{
    // Reviewer replies can be persisted before the final source/artifact
    // recheck. A cancelled/interrupted recheck must not count their rows.
    if(!state.reviewChecklistConfirmed)return emptySet()
    val checklist=state.reviewChecklist?.takeIf{it.matchesState(state)}?:return emptySet()
    val rows=missionChecklistReviewRows(state)
    val count=if(state.spec.consensusReview)2 else 1
    if(rows.size!=count||rows.any{!checklistAssessmentMatches(checklist,it)})return emptySet()
    if(state.spec.consensusReview&&(rows.map{it.key}.distinct().size!=2||rows.any{it.key in state.authorRoutes}))return emptySet()
    return checklist.criteria.mapNotNull{criterion->
        criterion.id.takeIf{rows.all{row->row.assessments.single{it.id==criterion.id}.verdict==MissionChecklistVerdict.SUPPORTED}}
    }.toSet()
}
internal fun missionChecklistSatisfied(state:MissionState):Boolean{
    val criteria=naturalMissionCriteria(state.spec.criteria)
    if(criteria.isEmpty())return true
    return missionChecklistSupportedIds(state)==criteria.map{it.id}.toSet()&&
        missionChecklistReviewRows(state).all{it.verdict==ConsensusVerdict.ACCEPTED}
}

/** Re-read source after potentially long artifact verification, not before. */
internal suspend fun confirmMissionReviewEvidence(expectedSource:String,verifyArtifacts:suspend ()->Unit,
    currentSource:suspend ()->String){
    require(expectedSource.matches(reviewHashPattern))
    verifyArtifacts()
    check(currentSource()==expectedSource){"Sources changed during verification. Review before retrying."}
}

internal fun missionChecklistUnresolved(state:MissionState):String{
    val checklist=state.reviewChecklist?:return ""
    if(!checklist.matchesState(state))return "Reviewer checklist is stale or does not match recorded evidence."
    val unresolved=missionChecklistReviewRows(state).filter{checklistAssessmentMatches(checklist,it)}
        .flatMap{row->row.assessments.filter{it.verdict!=MissionChecklistVerdict.SUPPORTED}.map{
            "${it.id} · ${it.verdict.name} · ${it.detail}"
        }}
    return contextPrefix(unresolved.distinct().joinToString("\n"),2400)
}
