package com.astracode.app

import com.astracode.connectors.AiWorker
import org.json.JSONObject

internal fun dynamicWorkerKey(worker:AiWorker)=contentId(listOf(worker.provider.id,worker.model,worker.baseUrl,worker.role).joinToString("\u0000").toByteArray())
internal data class DynamicMissionTeam(val goalHash:String,val sourceHash:String,val roster:Map<ProjectSpecialty,String>){
    init{
        require(listOf(goalHash,sourceHash).all{it.matches(Regex("[a-f0-9]{64}"))} && roster.isNotEmpty() && roster.size<=ProjectSpecialty.entries.size)
        require(roster.keys.containsAll(setOf(ProjectSpecialty.General,ProjectSpecialty.Tests)))
        require(roster.values.all{it=="primary" || it.matches(Regex("[a-f0-9]{64}"))})
    }
    fun encode()=JSONObject().put("goal",goalHash).put("source",sourceHash)
        .put("roles",JSONObject(roster.mapKeys{it.key.name})).toString()
    fun selectedWorkers(configured:List<AiWorker>):List<AiWorker>{
        val keys=roster.values.filter{it!="primary"}.toSet()
        return keys.map{key->configured.singleOrNull{dynamicWorkerKey(it)==key} ?:error("An approved team route changed; assemble team again.")}
    }
    companion object{
        fun decode(raw:String):DynamicMissionTeam{
            val o=JSONObject(raw);val roles=o.getJSONObject("roles")
            return DynamicMissionTeam(o.getString("goal"),o.getString("source"),roles.keys().asSequence().associate{k->ProjectSpecialty.valueOf(k) to roles.getString(k)})
        }
    }
}
internal fun assembleMissionTeam(goal:String,files:Map<String,String>,workers:List<AiWorker>):DynamicMissionTeam{
    require(goal.isNotBlank() && goal.length<=6000 && cleaned(goal)==goal)
    val roles=linkedSetOf(ProjectSpecialty.General,ProjectSpecialty.Tests)
    val observed=files.keys.map{assignmentSpecialty(listOf(it))}.toSet()
    val lower=goal.lowercase()
    if(ProjectSpecialty.Ui in observed || Regex("screen|layout|ui|interface|design|compose|flutter").containsMatchIn(lower))roles+=ProjectSpecialty.Ui
    if(ProjectSpecialty.Build in observed || Regex("build|gradle|sdk|release|dependency|package").containsMatchIn(lower))roles+=ProjectSpecialty.Build
    if(Regex("documentation|readme|guide|changelog").containsMatchIn(lower))roles+=ProjectSpecialty.Docs
    val candidates=workers.filterNot{fallbackRole(it) || dedicatedReviewRole(it)}.distinctBy(::dynamicWorkerKey)
    val roster=roles.associateWith{role->
        candidates.filter{role.approvedWorkerRole.containsMatchIn(it.role)}
            .sortedWith(compareBy<AiWorker>{it.role.length}.thenBy{it.provider.id}.thenBy{it.model}).firstOrNull()?.let(::dynamicWorkerKey) ?: "primary"
    }
    return DynamicMissionTeam(contentId(goal.trim().toByteArray()),sourceFingerprint(files),roster)
}
internal fun dynamicTeamForSettings(settings:Map<String,String>):DynamicMissionTeam?=
    if(settings["dynamicTeamEnabled"]=="on")DynamicMissionTeam.decode(requireNotNull(settings["dynamicTeam"])) else null
