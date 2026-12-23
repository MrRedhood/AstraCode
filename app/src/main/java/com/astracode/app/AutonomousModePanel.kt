package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.astracode.connectors.ProviderCooldown
import com.astracode.connectors.ProviderCooldownStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun AutonomousModePanel(run:DevelopmentRun,owner:CoroutineScope){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    val bench=remember(run,owner){Bench(run,owner,AstraSystem.FORGE)}
    var jobs by remember(run.workspace){mutableStateOf<List<AutonomousGoal>>(emptyList())}
    LaunchedEffect(open,run.active,run.mission?.phase,run.mission?.running){
        if(open)runCatching{run.readAutonomousQueue()}.onSuccess{jobs=it}.onFailure{bench.report="Autonomous queue unavailable; no new request dispatched."}
    }
    OutlinedButton({open=!open},enabled=!run.active){Text(if(open)"Hide Autonomous Mode" else "Astra Autonomous Mode")}
    if(!open)return
    Note("Persist an entire goal and criteria, current source and exact authorized route/budget identity. Dispatch actual Mission with adaptive capability routing and two independent reviewer routes. Existing dependency waves, guarded patches, actual build/test/repair, intervention and recovery apply. A paused goal resumes its existing mission only; verified means recorded acceptance checks. No background provider calls outside existing safe reviewed mission resumption.")
    if(bench.report.isNotBlank())Note(bench.report)
    bench.operatingTask(AstraSystem.FORGE,"Queue current autonomous goal",run.goal.isNotBlank()&&jobs.size<20){
        val item=enqueueAutonomousGoal();jobs=readAutonomousQueue()
        "Queued "+item.id+" · no model request yet."
    }
    jobs.forEach{job->
        key(job.id){
            Text(job.request.take(160),style=MaterialTheme.typography.titleSmall)
            Note(job.phase.name+" · "+job.id+" · "+job.detail)
            if(job.phase==AutonomousQueuePhase.QUEUED||job.phase==AutonomousQueuePhase.PAUSED)
                bench.operatingTask(AstraSystem.FORGE,(if(job.phase==AutonomousQueuePhase.PAUSED)"Resume " else "Dispatch ")+job.id){
                    val result=dispatchAutonomousGoal(job.id);jobs=readAutonomousQueue();result
                }
            if(job.phase!=AutonomousQueuePhase.RUNNING)bench.operatingTask(AstraSystem.FORGE,"Remove queue record "+job.id){
                removeAutonomousGoal(job.id);jobs=readAutonomousQueue();"Local queue entry removed."
            }
        }
    }
}
@Composable
internal fun Bench.unlimitedWorkflowPage(){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var blocked by remember(run.workspace){mutableStateOf<List<ProviderCooldown>>(emptyList())}
    var unavailable by remember{mutableStateOf(false)}
    val store=remember(run.app){ProviderCooldownStore(run.app)}
    LaunchedEffect(open){
        while(open){
            runCatching{withContext(Dispatchers.IO){store.active()}}.onSuccess{blocked=it;unavailable=false}.onFailure{unavailable=true}
            delay(1000)
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide Unlimited Workflow" else "Astra Unlimited Workflow")}
    if(!open)return
    Note("Unlimited continuity, not unlimited provider quota. Actual API transport respects explicit HTTP 429 Retry-After across workspaces, with indefinite manual pause for quota or missing schedule. No automatic retry or fallback on 429; separately approved outage-only alternatives remain bounded. Autonomous goals and hybrid build requests persist/deduplicate; existing local tools, context compression, adaptive routing and token/cost dashboard remain available.")
    if(unavailable)Note("Provider cooldown state unavailable; inspect provider before retrying.")
    if(blocked.isEmpty()&&!unavailable)Note("No active locally recorded provider cooldown.")
    blocked.forEach{row->
        Note(row.providerId+" · "+if(row.manual)"manual provider check required" else "wait until "+java.util.Date(requireNotNull(row.resumeAt)))
        if(row.manual)operatingTask(AstraSystem.CORE,"Confirm resolved provider pause "+row.providerId){
            check(gate.review("Clear indefinite provider pause?",row.providerId+" returned a rate/quota response without an approved retry time. Only clear after the provider account confirms availability. No retry or new account created.","Confirm resolved"))
            check(withContext(Dispatchers.IO){store.clearManual(row.providerId)})
            blocked=withContext(Dispatchers.IO){store.active()}
            "Manual pause cleared; future explicit requests still subject to provider limits."
        }
    }
    val cache=cfg["providerCacheShare"]=="on"
    FilterChip(cache,{
        actionFor(AstraSystem.MIND,if(cache)"Disable provider prompt cache hint" else "Review prompt cache routing hint"){
            if(!cache)check(gate.review("Enable supported provider prompt-cache routing hint?",
                "Official compatible OpenAI models may receive a stable opaque installation/workspace/model cache key with long normal requests; no raw workspace ID, no prewarm or extra request. Provider caching remains optional and actual cached tokens/charges depend on provider. Other providers use their normal caching behavior.","Enable cache hint"))
            configureBench(mapOf("providerCacheShare" to if(cache)"off" else "on"))
            if(cache)"Cache routing hint disabled." else "Supported official OpenAI requests may carry an opaque routing hint. No cache hit or savings guaranteed."
        }
    },{Text("Provider-supported prompt cache hint")},enabled=idle)
}
