package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import org.json.JSONArray
import org.json.JSONObject

internal enum class RequirementResult { PASSED, FAILED, UNVERIFIED, REVIEW_ONLY }
internal data class MissionRequirementEvidence(val criterion: String, val result: RequirementResult, val detail: String,
    val criterionId:String?=null){
    init{require(criterionId==null||criterionId.matches(Regex("R[1-9][0-9]?:[a-f0-9]{64}")))}
}
private fun missionCriterionLines(criteria:String)=criteria.lines().map(String::trim).filter(String::isNotEmpty)
private fun missionCriterionIdentity(index:Int,line:String)=
    "R"+(index+1)+":"+contentId(cleaned(line).toByteArray(Charsets.UTF_8))

internal fun evaluateMissionRequirements(
    criteria: String,
    sources: Map<String,String>,
    checks: MissionCheckEvidence,
    spec: MissionSpec
): List<MissionRequirementEvidence> {
    val lines = missionCriterionLines(criteria)
    if (lines.size > 40) return listOf(MissionRequirementEvidence("Acceptance criteria",RequirementResult.FAILED,
        "Use no more than 40 lines; no criteria were silently dropped."))
    return lines.mapIndexed { index,line ->
        fun evidence(result: RequirementResult, detail: String) =
            MissionRequirementEvidence(cleaned(line).take(300),result,detail,
                if(line.startsWith("@"))missionCriterionIdentity(index,line)else null)
        fun predicate(ok: Boolean, success: String, failure: String) =
            evidence(if (ok) RequirementResult.PASSED else RequirementResult.FAILED,if (ok) success else failure)
        fun validPath(path: String): Boolean = path.isNotBlank() && path == cleaned(path) &&
            runCatching { WorkspaceSafety.validatePath(path) }.isSuccess
        when {
            line == "@build" -> predicate(checks.buildExited,"Build command exited successfully.","Build success not recorded.")
            line == "@test-exit" -> predicate(checks.testsExited,"Test command exited successfully (test count not implied).","Test command success not recorded.")
            line.startsWith("@tests ") -> {
                val count = line.removePrefix("@tests ").trim().toIntOrNull()
                if (count == null || count !in 1..100000) evidence(RequirementResult.FAILED,"Use @tests followed by a positive test count.")
                else if (checks.unitCount == null) evidence(RequirementResult.UNVERIFIED,"No fresh counted unit-test report was recorded.")
                else predicate(checks.unitCount >= count && checks.testsExited,
                    "${checks.unitCount} passing tests in fresh reports.","Fewer than $count verified passing tests.")
            }
            line.startsWith("@file ") -> {
                val path = line.removePrefix("@file ").trim()
                if (!validPath(path)) evidence(RequirementResult.FAILED,"Use a safe exact workspace-relative source path.")
                else if (path !in sources) evidence(RequirementResult.UNVERIFIED,"File is missing or outside the verified eligible source scan.")
                else evidence(RequirementResult.PASSED,"Exact saved eligible source was present; behavior is not established.")
            }
            line.startsWith("@contains ") -> {
                val value = line.removePrefix("@contains ")
                val path = value.substringBefore('|').trim()
                val marker = value.substringAfter('|',"").trim()
                if (!validPath(path) || marker.isBlank() || marker.length > 200 || cleaned(marker) != marker)
                    evidence(RequirementResult.FAILED,"Use @contains path | non-secret literal marker (up to 200 characters).")
                else if (path !in sources) evidence(RequirementResult.UNVERIFIED,"File is missing or outside the verified eligible source scan.")
                else predicate(marker in sources.getValue(path),"Literal marker found in exact saved source; behavior is not established.","Literal marker not found in saved source.")
            }
            line == "@visual" -> if(spec.visualBaselineSha.isBlank())evidence(RequirementResult.UNVERIFIED,"Pin and explicitly enable a matching visual baseline in Mission first.") else predicate(missionVisualSatisfied(spec,checks),"Pinned device sampled visual regression comparison passed.","No passing exact pinned visual comparison.")
            line == "@device-launch" -> predicate(checks.device in setOf(MissionDeviceEvidence.SignedLaunch,MissionDeviceEvidence.SignedJourney),
                "Matching APK launched on authorized test device.","No successful matching-APK device check.")
            line.startsWith("@journey ") -> {
                val expected = line.removePrefix("@journey ").trim()
                if (!expected.startsWith("Expect ") || expected.length > 107) evidence(RequirementResult.FAILED,"Use @journey Expect followed by the exact reviewed device label.")
                else if (spec.suggestChecks || expected !in spec.journey.lines().map(String::trim))
                    evidence(RequirementResult.UNVERIFIED,"Exact expectation was not in the explicit user-reviewed journey.")
                else predicate(checks.device == MissionDeviceEvidence.SignedJourney,
                    "Matching APK passed the reviewed journey containing this expectation.","No passing matching-APK journey result.")
            }
            line.startsWith("@") -> evidence(RequirementResult.FAILED,"Unsupported deterministic check; use the listed syntax.")
            else -> evidence(RequirementResult.REVIEW_ONLY,"Natural-language requirement needs reviewer assessment; not independently proven.")
        }
    }
}

internal fun encodeMissionRequirements(rows: List<MissionRequirementEvidence>): String =
    JSONArray().apply { rows.take(40).forEach { row ->
        val encoded=JSONObject().put("criterion",row.criterion).put("result",row.result.name).put("detail",row.detail)
        row.criterionId?.let{encoded.put("id",it)}
        put(encoded)
    } }.toString()

internal fun decodeMissionRequirements(raw: String?): List<MissionRequirementEvidence> {
    if (raw.isNullOrBlank()) return emptyList()
    val entries=JSONArray(raw)
    require(entries.length() <= 40)
    return List(entries.length()) { i ->
        val row=entries.getJSONObject(i)
        MissionRequirementEvidence(cleaned(row.getString("criterion")).take(300),
            RequirementResult.valueOf(row.getString("result")),cleaned(row.getString("detail")).take(500),
            row.optString("id").takeIf(String::isNotBlank))
    }
}

internal fun unmetExplicitRequirements(rows: List<MissionRequirementEvidence>): List<MissionRequirementEvidence> =
    rows.filter { it.result in setOf(RequirementResult.FAILED,RequirementResult.UNVERIFIED) }

/** A historical successful exit is not evidence for a missing explicit predicate.
 * New rows bind full criterion text and ordinal; legacy short rows can be
 * matched exactly in order but truncated legacy display text cannot prove identity.
 * Natural-language assessments remain the separate reviewer checklist. */
internal fun explicitMissionRequirementCoverageSatisfied(criteria:String,rows:List<MissionRequirementEvidence>):Boolean{
    val lines=missionCriterionLines(criteria)
    if(lines.size>40)return false
    val expected=lines.mapIndexedNotNull{index,line->
        if(!line.startsWith("@"))null else cleaned(line) to missionCriterionIdentity(index,line)
    }
    val actual=rows.filter{it.criterion.startsWith("@")||it.criterionId!=null}
    if(actual.size!=expected.size)return false
    return actual.zip(expected).all{(row,entry)->
        val (full,id)=entry
        row.result==RequirementResult.PASSED&&row.detail.isNotBlank()&&row.criterion==full.take(300)&&
            (row.criterionId==id||row.criterionId==null&&full.length<=300)
    }
}
