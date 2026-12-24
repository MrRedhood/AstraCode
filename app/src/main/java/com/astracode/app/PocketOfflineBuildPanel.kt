package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.pocketOfflineBuildPanel(settings:Map<String,String>){
    var opened by rememberSaveable(run.workspace){mutableStateOf(false)}
    var target by rememberSaveable(run.workspace){mutableStateOf(PocketTarget.ANDROID.name)}
    var destination by rememberSaveable(run.workspace){mutableStateOf(PocketTarget.ANDROID.output)}
    var items by remember(run.workspace){mutableStateOf<List<PocketBuildJob>>(emptyList())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    val selected=PocketTarget.valueOf(target)
    val low=pocketLowMemoryEnabled(run.prefs,run.workspace)||experienceProfileLow(rememberAstraExperience().profile)
    OutlinedButton({opened=!opened},enabled=idle){Text(if(opened)"Hide offline build queue" else "Pocket offline build engine & scheduler")}
    if(!opened)return
    LaunchedEffect(run,opened){runCatching{run.pocketQueue()}.onSuccess{items=it;loaded=true}.onFailure{loaded=false;report="Offline build queue unreadable. No task started."}}
    Note("Runs supported trusted Android Gradle, Node npm, Python server or CMake projects using local toolchains only. Gradle runs the pinned already available distribution directly (never the downloading wrapper), npm public-registry cache-only with effective lock validation and Git/install scripts disabled, Python installed environment and CMake disconnected dependencies. Arbitrary project code can still open sockets: turn off device networking for strict airplane mode. Preflight confirms basic tooling, not all dependency resolution. A build/test exit is recorded only after actual execution.")
    choices(PocketTarget.entries.map{it.label},selected.label){label->
        val next=PocketTarget.entries.single{it.label==label}
        target=next.name;destination=next.output
    }
    OutlinedTextField(destination,{destination=it.take(240)},enabled=idle&&selected==PocketTarget.CMAKE,modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(if(selected==PocketTarget.CMAKE)"Selected generated CMake artifact path" else "Expected supported target artifact")})
    Note(if(low)"Low-memory profile enabled." else "Adaptive resource profile enabled.")
    task("Check offline readiness"){
        authorize(ChatTool.READ,"Inspect saved toolchain requirements and lock/manifest paths in this workspace.")
        val req=withContext(Dispatchers.IO){pocketProjectRequirements(selected,pocketBuildInputs(selected,storage,projectRoot()))}
        val allocation=pocketBuildAllocation(pocketResourceSample(app),low)
        check(allocation.blocked==null){allocation.blocked.orEmpty()}
        val script=pocketOfflineScript(selected,req.first,req.second,settings.filterKeys{it in pocketToolKeys},allocation,low,true)
        check(gate.review("Review local tool probe",script+"\nOnly installed tool/version checks. No dependency install or build.","Probe"))
        val observed=command(script)
        require(observed.ok&&observed.text.lines().any{it.trim()=="ASTRA_OFFLINE_PREFLIGHT_OK"}){"Local tool/manifest checks failed."}
        "Basic local tool and manifest checks passed. Dependency closure, compiler and tests still require an actual offline run.\n"+observed.text.takeLast(3000)
    }
    Note("Actual dependency readiness requests readable Gradle artifact files for the three standard debug configurations, checks npm cached install closure without lifecycle scripts, or checks the supported Python/CMake prerequisites. It does not compile or test an application.")
    task("Check actual local dependency readiness"){
        pocketDependencyReadiness(selected,settings,low)
    }
    task("View last local readiness report"){
        val saved=withContext(Dispatchers.IO){records.read("astra-offline-readiness")}
        val now=if(saved.isEmpty())"" else withContext(Dispatchers.IO){artifactInputFingerprint(projectRoot()).digest}
        pocketReadinessStatusText(saved,now)
    }
    task("Queue offline build",loaded&&items.size<12){
        items=queuePocketBuild(selected,settings,destination,low)
        "Queued "+selected.label+" locally; no process run."
    }
    val next=items.firstOrNull{it.phase==PocketBuildPhase.QUEUED}
    task("Review & run next queued local build",loaded&&next!=null){
        val id=requireNotNull(next).id
        items=runPocketBuild(id){items=it}
        val finished=items.single{it.id==id}
        check(finished.phase==PocketBuildPhase.COMPLETE){finished.receipt.ifBlank{"Offline build not completed"}}
        finished.phase.name+" · "+finished.receipt
    }
    items.forEach{job->key(job.id){
        Column(Modifier.fillMaxWidth().glass(radius=16).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(when(job.phase){PocketBuildPhase.COMPLETE->Icons.Outlined.CheckCircle;PocketBuildPhase.RUNNING->Icons.Outlined.Build;PocketBuildPhase.QUEUED->Icons.Outlined.Schedule;else->Icons.Outlined.WarningAmber},null,tint=MaterialTheme.colorScheme.secondary)
            Column(Modifier.weight(1f)){Text(job.target.label,style=MaterialTheme.typography.titleMedium);Note(job.phase.name+" · "+job.id)}
        }
        BlueprintActivityStrip(job.phase==PocketBuildPhase.RUNNING,"Running reviewed local build…")
        Note("Input SHA "+job.source.take(16)+" · "+job.output)
        if(job.receipt.isNotBlank())Note(job.receipt)
        if(job.phase in setOf(PocketBuildPhase.BLOCKED,PocketBuildPhase.INTERRUPTED))task("Review requeue "+job.id){
            check(gate.review("Requeue stopped offline build?",job.target.label+"\nCheck earlier logs/process/output. No automatic execution.","Requeue"))
            require(withContext(Dispatchers.IO){artifactInputFingerprint(projectRoot()).digest}==job.source){"Source changed; queue a new request."}
            val all=pocketQueue()
            val current=all.single{it.id==job.id}
            require(current.phase in setOf(PocketBuildPhase.BLOCKED,PocketBuildPhase.INTERRUPTED))
            items=all.map{if(it.id==job.id)it.copy(phase=PocketBuildPhase.QUEUED,receipt="Explicitly requeued")else it}
            savePocketQueue(items);"Requeued for separate reviewed execution."
        }
        if(job.phase!=PocketBuildPhase.RUNNING)task("Remove local build record "+job.id,loaded){
            check(gate.review("Remove queue record?",job.id+" · "+job.phase.name+"\nOnly this local queue receipt is removed; no source/output deleted.","Remove record"))
            items=pocketQueue().filterNot{it.id==job.id};savePocketQueue(items);"Removed record."
        }
        }
    }}
}
