package com.astracode.app
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun Bench.hybridQueuePage(profile:DevProfile,options:Map<String,String>){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var list by remember(run.workspace){mutableStateOf<List<HybridBuildTask>>(emptyList())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    val selectedParallel=remember(run.workspace){mutableStateListOf<String>()}
    LaunchedEffect(list){selectedParallel.removeAll{ id -> list.none{it.id==id&&it.phase==HybridBuildPhase.QUEUED&&it.remoteOnly} }}
    var remoteOnly by rememberSaveable(run.workspace){mutableStateOf(false)}
    var workers by rememberSaveable(run.workspace){mutableStateOf(cfg["hybrid-worker-list"].orEmpty())}
    LaunchedEffect(run){runCatching{run.hybridQueue()}.onSuccess{list=it;loaded=true}.onFailure{report="Saved hybrid queue unreadable. No task dispatched."}}
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide hybrid queue" else "Distributed build workers & hybrid queue")}
    if(!open)return
    Note("Persistent per-workspace build requests. Prefer compatible local runtime or choose remote-only; probe reviewed configured SSH/container workers without sending project source, rotate among compatible destinations using prior successful assignments, then approve the selected exact source snapshot. Individual dispatch runs serially; selected remote-only requests can run concurrently on isolated distinct worker routes. No automatic retries or background remote work. Queue fingerprint now covers complete supported eligible text/binary inputs and executable flags; older text-only queue records require a new reviewed request.")
    OutlinedTextField(workers,{workers=it.take(2000)},modifier=Modifier.fillMaxWidth().heightIn(min=100.dp,max=220.dp),label={Text("Workers: host | docker/podman | image (one per line)")},enabled=idle)
    Note("Examples: dev@known-host | podman |  or  | docker | trusted-image. Blank image for native SSH; no credentials stored here. Up to six distinct workers.")
    FilterChip(remoteOnly,{remoteOnly=!remoteOnly},{Text("Remote-only queue request")},enabled=idle)
    operatingTask(AstraSystem.CLOUD,"Queue current build and test",loaded && list.size<12){
        val parsed=parseBuildWorkerList(workers)
        val exact=options.filterKeys{it in hybridConfigKeys}+mapOf(ENV_PROFILE_KEY to cfg[ENV_PROFILE_KEY].orEmpty(),ENV_ACTIVE_KEY to cfg[ENV_ACTIVE_KEY].orEmpty())
        val job=HybridBuildTask(java.util.UUID.randomUUID().toString().replace("-","").take(12),profile,exact,parsed,hybridSourceId(),remoteOnly)
        job.validate()
        val current=hybridQueue();require(current.size<12)
        val next=current+job;saveHybridQueue(next);list=next
        configureBench(mapOf("hybrid-worker-list" to workers))
        "Queued "+profile.title+" · "+job.id+". No commands run."
    }
    Note("Parallel remote-only builds: select two or three queued requests. Each receives the same exact reviewed saved snapshot in its own disposable remote work directory and unique local artifact destination. No concurrent local-tree build, no automatic retry.")
    operatingTask(AstraSystem.CLOUD,"Review and run selected parallel remote builds",loaded&&selectedParallel.size in 2..3){
        val ids=selectedParallel.toList()
        val current=hybridQueue()
        list=executeParallelHybridQueue(current,ids){list=it}
        selectedParallel.clear()
        list.filter{it.id in ids}.joinToString("\n"){it.id+" · "+it.phase.name+" · "+it.result}
    }
    list.forEach{job->
        key(job.id){
            Text(job.profile.title+" · "+job.id+" · "+job.phase.name,style=MaterialTheme.typography.titleSmall)
            Note("Source "+job.source.take(12)+" · "+job.route.ifBlank{"Route not selected"})
            if(job.result.isNotBlank())Note(job.result.take(1000))
            if(job.phase==HybridBuildPhase.QUEUED&&job.remoteOnly){
                val selected=job.id in selectedParallel
                FilterChip(selected,{if(selected)selectedParallel.remove(job.id)else if(selectedParallel.size<3)selectedParallel.add(job.id)},
                    {Text("Select parallel "+job.id)},enabled=idle&&(selected||selectedParallel.size<3))
            }
            if(job.phase==HybridBuildPhase.COMPLETED&&job.result.startsWith("Parallel worker artifact"))operatingTask(AstraSystem.CLOUD,"Show parallel evidence "+job.id){
                val receipt=parallelWorkerReceipt(job.id)
                require(receipt.isNotEmpty()){"Parallel receipt unavailable."}
                receipt.entries.joinToString("\n\n"){it.key+": "+it.value}
            }
            if(job.phase==HybridBuildPhase.QUEUED)operatingTask(AstraSystem.CLOUD,"Run queued "+job.id,loaded){
                val current=hybridQueue()
                val next=executeHybridQueueTask(current,job.id){list=it};list=next
                next.single{it.id==job.id}.phase.name+" · "+next.single{it.id==job.id}.result
            }
            if(job.phase in setOf(HybridBuildPhase.INTERRUPTED,HybridBuildPhase.BLOCKED))operatingTask(AstraSystem.CLOUD,"Review requeue "+job.id){
                check(gate.review("Requeue interrupted or blocked build?",job.id+" · "+job.route+"\nPrior work might still exist remotely. Confirm you inspected it. No execution until Run queued is separately selected.","Requeue"))
                val current=hybridQueue();require(job.source==hybridSourceId()){"Source changed; enqueue current build instead."}
                val next=current.map{if(it.id==job.id)it.copy(phase=HybridBuildPhase.QUEUED,route="",result="Explicitly requeued") else it}
                saveHybridQueue(next);list=next;"Requeued; no new execution."
            }
            if(job.phase!=HybridBuildPhase.RUNNING)operatingTask(AstraSystem.CLOUD,"Remove queue record "+job.id){
                check(gate.review("Remove queue record?",job.id+" · "+job.phase.name+"\nOnly the local queue record is removed. Artifacts and remote state remain.","Remove record"))
                val next=hybridQueue().filterNot{it.id==job.id};saveHybridQueue(next);list=next;"Removed record."
            }
        }
    }
}
