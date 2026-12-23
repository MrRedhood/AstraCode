package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.dynamicTeamPage(){
    var goalDraft by remember(run.workspace){mutableStateOf(run.goal)}
    var plan by remember(run.workspace){mutableStateOf<DynamicMissionTeam?>(null)}
    var memberNames by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    val teamEnabled=cfg["dynamicTeamEnabled"]=="on"
    SectionHeading("Dynamic development team")
    Note("Assemble a temporary mission roster from actual saved project structure, requested goal and connected configured model roles. Developer and test specialist always included; build/UI/documentation added when relevant. Missing matching worker roles use the selected primary model with specialized prompts. Exact chosen worker routes are pinned; no accounts, providers or permissions created. Existing independent reviewers and failover roles remain separately authorized.")
    Note(if(teamEnabled)"A saved team is enabled for new Missions." else "No selected team override.")
    OutlinedTextField(goalDraft,{goalDraft=it.take(6000);plan=null},label={Text("Development goal")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    task("Assemble temporary team",goalDraft.isNotBlank()){
        require(ChatTool.READ in enabled())
        val workers=withContext(Dispatchers.IO){configuredWorkers(prefs).filter{runCatching{ai.isConfigured(it.provider)}.getOrDefault(false)}}
        val sources=readSources()
        val exact=assembleMissionTeam(goalDraft,sources,workers)
        memberNames=workers.associate{dynamicWorkerKey(it) to it.provider.displayName+" / "+it.model+" · "+it.role+" "+it.baseUrl}
        plan=exact
        "Assembled "+exact.roster.size+" specialist roles. Review before using in a Mission."
    }
    plan?.let{exact->
        Note("Eligible source "+exact.sourceHash.take(16)+" · goal "+exact.goalHash.take(16))
        exact.roster.entries.forEach{(role,key)->Note(role.label+" → "+(if(key=="primary")"Selected primary model" else memberNames[key] ?: "Route no longer observed"))}
        task("Review and stage exact dynamic team"){
            check(mission==null || mission?.phase==MissionPhase.DONE){"Complete or discard paused Mission first."}
            val current=withContext(Dispatchers.IO){projectSources(storage)}
            require(sourceFingerprint(current)==exact.sourceHash && contentId(goalDraft.trim().toByteArray())==exact.goalHash){"Goal or sources changed; reassemble."}
            val selected=exact.selectedWorkers(configuredWorkers(prefs))
            check(gate.review("Stage temporary Mission team?",
                "Goal:\n"+goalDraft+"\n"+exact.roster.entries.joinToString("\n"){it.key.label+" · "+(if(it.value=="primary")"Selected primary model" else memberNames[it.value].orEmpty())}+
                    "\nOnly these author routes can be selected by role; each actual model run and any independent reviewer/fallback requires usual scope approval. No request sent now.","Stage team"))
            require(withContext(Dispatchers.IO){selected.all{worker->runCatching{ai.isConfigured(worker.provider)}.getOrDefault(false)}})
            configureBench(mapOf("dynamicTeamEnabled" to "on","dynamicTeam" to exact.encode()))
            goal=goalDraft.trim();autoRoute=true
            "Staged goal and exact temporary team for next Mission."
        }
    }
    if(teamEnabled)task("Remove team override for new Missions"){
        check(mission==null || mission?.phase==MissionPhase.DONE){"Paused Mission identity must not change."}
        configureBench(mapOf("dynamicTeamEnabled" to "off","dynamicTeam" to ""))
        "Removed temporary team override."
    }
}
