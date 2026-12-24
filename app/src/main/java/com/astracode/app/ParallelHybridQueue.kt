package com.astracode.app

import com.astracode.connectors.AstraOfflineNetwork
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

/** Distinct configured host matching, not physical host attestation. Try all small combinations, not greedy first-choice. */
internal fun parallelQueueAssignment(options:Map<String,List<BuildWorkerDestination>>,prior:List<String>):Map<String,BuildWorkerDestination>?{
    require(options.size in 2..3&&options.keys.all{it.matches(Regex("[a-f0-9]{12}"))})
    require(options.values.all{it.size<=6&&it.distinct()==it})
    val ordered=options.keys.sortedWith(compareBy<String>{options.getValue(it).size}.thenBy{it})
    val chosen=linkedMapOf<String,BuildWorkerDestination>();val used=mutableSetOf<String>()
    fun match(index:Int):Boolean{
        if(index==ordered.size)return true
        val id=ordered[index]
        for(worker in orderedBuildWorkers(options.getValue(id),prior)){
            val key=workerExclusiveKey(worker);if(!used.add(key))continue
            chosen[id]=worker
            if(match(index+1))return true
            chosen.remove(id);used.remove(key)
        }
        return false
    }
    return if(match(0)) options.keys.associateWith{chosen.getValue(it)} else null
}
internal fun parallelQueueSlug(id:String):String{
    require(id.matches(Regex("[a-f0-9]{12}")))
    return "queue-"+id
}
private fun parallelReceiptSlot(id:String):String{
    require(id.matches(Regex("[a-f0-9]{12}")));return "parallel-worker-"+id
}
private data class ParallelQueuedPlan(val task:HybridBuildTask,val worker:BuildWorkerDestination,val receipt:String,val output:String,val script:String){
    val expected get()="build/astracode/worker-"+receipt+"-"+output.substringAfterLast('/')
}
internal suspend fun DevelopmentRun.parallelWorkerReceipt(id:String):Map<String,String> =
    withContext(Dispatchers.IO){records.read(parallelReceiptSlot(id))}

internal suspend fun DevelopmentRun.executeParallelHybridQueue(tasks:List<HybridBuildTask>,ids:List<String>,update:(List<HybridBuildTask>)->Unit):List<HybridBuildTask>{
    require(ids.size in 2..3&&ids.distinct()==ids)
    require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    AstraOfflineNetwork.requireOnline()
    check(!dirty()&&!pending)
    val root=projectRoot()
    val source=hybridSourceId()
    val jobs=ids.map{id->tasks.single{it.id==id}.also{
        require(it.phase==HybridBuildPhase.QUEUED&&it.remoteOnly&&it.source==source){"Only unchanged queued remote-only requests may dispatch in parallel."}
        it.validate()
    }}
    require(jobs.all{it.workers.isNotEmpty()})
    val prior=tasks.filter{it.phase==HybridBuildPhase.COMPLETED}.map{it.route}
    check(gate.review("Probe distinct compatible workers for selected queued jobs?",
        jobs.joinToString("\n\n"){job->job.id+" · "+job.profile.title+"\nCandidates: "+job.workers.joinToString{it.label}}+
            "\nProbes send only tool capability checks. No project files transferred until a later separate review. Requires distinct configured hosts; one local container route at most. No local fallback.","Review worker probes"))
    val ordered=jobs.associate{it.id to orderedBuildWorkers(it.workers,prior)}
    val compatible=jobs.associate{it.id to mutableListOf<BuildWorkerDestination>()}
    val tested=mutableMapOf<Pair<DevProfile,BuildWorkerDestination>,Boolean>()
    var actualProbes=0
    val probeLimit=(commandLimit-1).coerceAtLeast(0) // leave one command for the reviewed batch dispatch
    var assignment:Map<String,BuildWorkerDestination>?=null
    probeRounds@ for(rank in 0 until 6){
        for(job in jobs){
            currentCoroutineContext().ensureActive()
            require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
            val worker=ordered.getValue(job.id).getOrNull(rank)?:continue
            val key=job.profile to worker
            val recorded=tested[key]
            val ok=if(recorded!=null)recorded else{
                if(actualProbes>=probeLimit)break@probeRounds
                check(gate.review("Probe this exact candidate?",job.profile.title+" · "+worker.label+"\nObserve required tool presence only; no project source.","Probe candidate"))
                actualProbes++
                val probe=commandOnline(worker.command(probeScript(job.profile)),privateOutput=true)
                (probe.ok&&workerProbeCompatible(probe.text)).also{tested[key]=it}
            }
            if(ok)compatible.getValue(job.id).add(worker)
            assignment=parallelQueueAssignment(compatible,prior)
            if(assignment!=null)break@probeRounds
        }
    }
    val workers=requireNotNull(assignment){"No distinct compatible assignment in reviewed probe budget. No source dispatched; inspect configured workers or command allowance."}
    var allocated:File?=null
    var all=tasks
    var dispatchRecorded=false
    suspend fun persist(next:List<HybridBuildTask>){
        saveHybridQueue(next);all=next;update(all)
    }
    try{
        withContext(Dispatchers.IO){allocated=Files.createTempDirectory(app.cacheDir.toPath(),"astra-parallel-queue-").toFile().canonicalFile}
        val scratch=requireNotNull(allocated)
        val stage=File(scratch,"source").apply{require(mkdir())}
        val input=withContext(Dispatchers.IO){workerSnapshotManifest(root,stage)}
        require(input.fingerprint==source){"Project changed since queuing/probing."}
        val plans=jobs.map{job->
            val receipt=java.util.UUID.randomUUID().toString().replace("-","").take(12)
            ParallelQueuedPlan(job,workers.getValue(job.id),receipt,checkedOutput(job.config.getValue("output")),job.config.getValue("compile")+"\n"+job.config.getValue("verify"))
        }
        require(plans.map{it.receipt}.distinct().size==plans.size)
        val scripts=plans.map{plan->
            val slug=parallelQueueSlug(plan.task.id)
            DistributedProductScript(slug,workerScript(plan.worker.host,plan.worker.image,plan.worker.engine,input.digests.keys.toList(),
                plan.script,plan.output,plan.receipt,stage.absolutePath),File(scratch,slug+".log"))
        }
        check(gate.review("Dispatch selected independent remote builds concurrently?",
            plans.joinToString("\n\n"){plan->plan.task.id+" → "+plan.worker.label+"\n"+plan.script+"\nExpected output: "+plan.output+"\nFresh local receipt "+plan.expected}+
                "\n\nExact eligible snapshot "+input.fingerprint+" · "+input.digests.size+" files:\n"+
                input.digests.entries.joinToString("\n"){it.key+" · "+it.value+(if(it.key in input.executable) " · executable" else "")}+
                "\nEach remote worker gets independent disposable source and output. Binary contents are not text-redacted; unsupported inputs excluded. Local environment paths and secret references are not forwarded. Scripts may access trusted worker/network. Distinct configured host identities do not attest distinct physical machines. Cancel may leave remote work; never automatically retry.","Dispatch concurrent builds"))
        require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
        AstraOfflineNetwork.requireOnline()
        check(!dirty()&&!pending)
        withContext(Dispatchers.IO){
            require(workerSnapshotManifest(stage)==input&&workerSnapshotManifest(root)==input){"Reviewed source snapshot changed; no dispatch."}
            plans.forEach{plan->
                val artifact=File(root,plan.expected)
                require(artifact.canonicalFile==artifact.absoluteFile&&!artifact.exists()){"Output destination already exists."}
            }
        }
        val current=hybridQueue()
        require(jobs.all{job->current.singleOrNull{it.id==job.id}==job}){"Queue records changed during review."}
        val running=current.map{job->
            val plan=plans.firstOrNull{it.task.id==job.id}
            if(plan==null)job else job.copy(phase=HybridBuildPhase.RUNNING,route=plan.worker.label,
                result="Parallel dispatch recorded; expected local result "+plan.expected+". Inspect remote before any retry.")
        }
        // Persist all assigned destinations before launching a single local command.
        persist(running);dispatchRecorded=true
        val result=dispatchReviewedWorkerScript(root,scratch,parallelWorkerBatchScript(scripts))
        for(plan in plans){
            currentCoroutineContext().ensureActive()
            val parsed=runCatching{parseDistributedProduct(result.text,parallelQueueSlug(plan.task.id))}.getOrNull()
            val exact=parsed?.evidence
            val verified=if(parsed?.exit==0&&exact!=null){
                try{
                require(ChatTool.READ in enabled()){"Read scope changed; local evidence not inspected."}
                withContext(Dispatchers.IO){
                    require(exact.path==plan.expected)
                    val artifact=freshFile(root,exact.path,0)
                    require(artifact.length() in 1..134217728L&&artifact.inputStream().use{digestStream(it)}==exact.sha256)
                    require(workerSnapshotManifest(root)==input){"Current input set changed; returned artifact is historical, not verified for current project."}
                    records.save(parallelReceiptSlot(plan.task.id),mapOf(
                        "format" to "astra-parallel-worker-1","job" to plan.task.id,"at" to System.currentTimeMillis().toString(),
                        "input" to input.fingerprint,"worker" to plan.worker.label,"commands" to plan.script,
                        "artifact" to exact.path,"sha256" to exact.sha256,"observedTools" to exact.versions,
                        "scope" to "Observed exact reviewed supported snapshot transfer, worker exit success and local artifact digest. Complete supported path set/bytes/executable flags rechecked after return. No remote source mutation attestation.",
                        "manifest" to ("Bounded manifest excerpt; complete input fingerprint "+input.fingerprint+"\n"+input.digests.toSortedMap().entries.joinToString("\n"){it.key+" · "+it.value+(if(it.key in input.executable) " · executable" else "")}.take(90000))))
                    true
                }
            }catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){false}
            }else false
            val previous=all.single{it.id==plan.task.id}
            val next=if(verified&&exact!=null)previous.copy(phase=HybridBuildPhase.COMPLETED,
                result="Parallel worker artifact "+exact.path+" · SHA-256 "+exact.sha256)
            else previous.copy(phase=HybridBuildPhase.BLOCKED,
                result="Parallel result not verified for current inputs. Expected "+plan.expected+". Inspect worker and any local historical artifact before retry.")
            persist(all.map{if(it.id==next.id)next else it})
        }
    }catch(cancelled:CancellationException){
        if(dispatchRecorded)withContext(NonCancellable){
            persist(all.map{job->if(job.id in ids&&job.phase==HybridBuildPhase.RUNNING)job.copy(phase=HybridBuildPhase.INTERRUPTED,
                result="Parallel dispatch interrupted; remote execution may continue. Inspect reviewed worker. No auto retry.")else job})
        }
        throw cancelled
    }catch(error:Exception){
        if(!dispatchRecorded)throw error
        persist(all.map{job->if(job.id in ids&&job.phase==HybridBuildPhase.RUNNING)job.copy(phase=HybridBuildPhase.BLOCKED,
            result="Parallel dispatch/evidence uncertain: "+cleaned(error.message.orEmpty()).take(900)+". Inspect worker before retry.")else job})
    }finally{withContext(NonCancellable+Dispatchers.IO){allocated?.let{eraseCanvasPreview(it)}}}
    return all
}
