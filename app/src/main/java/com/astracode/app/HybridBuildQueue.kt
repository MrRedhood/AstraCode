package com.astracode.app

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class BuildWorkerDestination(val host:String,val image:String,val engine:String){
    init{
        require(host.isNotBlank()||image.isNotBlank())
        if(host.isNotBlank())RemoteDevTarget(host,"worker")
        require(engine in setOf("docker","podman"))
        require(image.isEmpty()||image.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9./_:@-]{0,240}")))
    }
    val label get()=host.ifBlank{"local container"}+(if(image.isBlank())"" else " · "+image)
    fun command(body:String):String{
        val action=if(image.isBlank())"sh -c "+shellQuote(body) else
            engine+" run --rm -i --cap-drop=ALL --security-opt=no-new-privileges --entrypoint sh "+shellQuote(image)+" -c "+shellQuote(body)
        if(host.isBlank())return action
        return "ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o ClearAllForwardings=yes -o ForwardAgent=no -o ConnectTimeout=15 -o ServerAliveInterval=10 -o ServerAliveCountMax=2 "+shellQuote(host)+" "+shellQuote(action)
    }
    fun encode()=JSONObject().put("host",host).put("image",image).put("engine",engine)
    companion object{
        fun decode(obj:JSONObject)=BuildWorkerDestination(obj.getString("host"),obj.getString("image"),obj.getString("engine"))
    }
}
internal data class WorkerArtifactEvidence(val path:String,val sha256:String,val versions:String)
internal fun parseWorkerResult(output:String):WorkerArtifactEvidence{
    val lines=output.lines()
    val artifact=lines.filter{it.startsWith("ASTRA_WORKER_ARTIFACT ")}.single().removePrefix("ASTRA_WORKER_ARTIFACT ")
    val path=artifact.substringBeforeLast(' ');val sha=artifact.substringAfterLast(' ')
    require(path.startsWith("build/astracode/worker-") && checkedOutput(path)==path && sha.matches(Regex("[a-f0-9]{64}")))
    val encoded=lines.filter{it.startsWith("ASTRA_WORKER_TOOLCHAIN ")}.single().removePrefix("ASTRA_WORKER_TOOLCHAIN ")
    require(encoded.length<=11000)
    val bytes=Base64.getDecoder().decode(encoded);require(bytes.size<=8192)
    val versions=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    return WorkerArtifactEvidence(path,sha,cleaned(versions))
}
internal fun parseBuildWorkerList(raw:String):List<BuildWorkerDestination>{
    require(raw.length<=2000 && cleaned(raw)==raw)
    val rows=raw.lineSequence().filter{it.isNotBlank()}.map{line->
        val parts=line.split('|').map(String::trim);require(parts.size==3)
        BuildWorkerDestination(parts[0],parts[2],parts[1])
    }.toList()
    require(rows.size<=6 && rows.distinct()==rows)
    return rows
}
internal fun workerProbeCompatible(output:String)=output.lines().any{it.trim()=="ASTRA-PROBE-DONE"} &&
    output.lines().none{it.trim().startsWith("MISSING-")}
internal fun orderedBuildWorkers(workers:List<BuildWorkerDestination>,priorRoutes:List<String>):List<BuildWorkerDestination>{
    val counts=priorRoutes.groupingBy{it}.eachCount()
    return workers.sortedWith(compareBy<BuildWorkerDestination>{counts[it.label]?:0}.thenBy{workers.indexOf(it)})
}
internal enum class HybridBuildPhase{QUEUED,RUNNING,COMPLETED,BLOCKED,INTERRUPTED}
internal data class HybridBuildTask(
    val id:String,val profile:DevProfile,val config:Map<String,String>,val workers:List<BuildWorkerDestination>,
    val source:String,val remoteOnly:Boolean,val phase:HybridBuildPhase=HybridBuildPhase.QUEUED,val route:String="",val result:String=""
){
    fun validate(){
        require(id.matches(Regex("[a-f0-9]{12}")) && source.matches(Regex("[a-f0-9]{64}")))
        require(config.keys.containsAll(setOf("compile","verify","output")) && config.keys.all{it in hybridConfigKeys})
        require(config.all{(k,v)->v.length<=(if(k in setOf(ENV_PROFILE_KEY,ENV_ACTIVE_KEY))8000 else 1800) && cleaned(v)==v} && config.getValue("compile").isNotBlank() && config.getValue("verify").isNotBlank())
        checkedOutput(config.getValue("output"))
        require(workers.size<=6 && workers.distinct()==workers && (!remoteOnly||workers.isNotEmpty()))
        require(route.length<=420 && result.length<=3000 && cleaned(route)==route && cleaned(result)==result)
    }
    fun encode():JSONObject{validate();return JSONObject().put("id",id).put("profile",profile.name).put("config",JSONObject(config))
        .put("workers",JSONArray(workers.map{it.encode()})).put("source",source).put("remoteOnly",remoteOnly).put("phase",phase.name).put("route",route).put("result",result)}
    companion object{
        fun decode(obj:JSONObject):HybridBuildTask{
            val config=obj.getJSONObject("config");val workers=obj.getJSONArray("workers")
            require(workers.length()<=6)
            return HybridBuildTask(obj.getString("id"),DevProfile.valueOf(obj.getString("profile")),config.keys().asSequence().associateWith(config::getString),
                (0 until workers.length()).map{BuildWorkerDestination.decode(workers.getJSONObject(it))},obj.getString("source"),obj.getBoolean("remoteOnly"),
                HybridBuildPhase.valueOf(obj.getString("phase")),obj.getString("route"),obj.getString("result")).also{it.validate()}
        }
    }
}
internal val hybridConfigKeys=setOf("jdk","sdk","gradle","node","python","compile","verify","output",ENV_PROFILE_KEY,ENV_ACTIVE_KEY)
private const val hybridSlot="hybrid-build-queue"
internal fun encodeHybridQueue(tasks:List<HybridBuildTask>):String{
    require(tasks.size<=12 && tasks.map{it.id}.distinct().size==tasks.size)
    return JSONArray(tasks.map{it.encode()}).toString()
}
internal fun decodeHybridQueue(raw:String):List<HybridBuildTask>{
    if(raw.isBlank())return emptyList()
    require(raw.length<=180000 && ContractJson(raw).parse() is List<*>)
    val array=JSONArray(raw);require(array.length()<=12)
    return (0 until array.length()).map{HybridBuildTask.decode(array.getJSONObject(it))}.also{require(it.map{task->task.id}.distinct().size==it.size)}
}
internal fun recoverHybridQueue(tasks:List<HybridBuildTask>)=tasks.map{if(it.phase==HybridBuildPhase.RUNNING)it.copy(phase=HybridBuildPhase.INTERRUPTED,result="Interrupted; remote work may have continued. Review before any new dispatch.") else it}
internal suspend fun DevelopmentRun.hybridQueue():List<HybridBuildTask> = withContext(Dispatchers.IO){recoverHybridQueue(decodeHybridQueue(records.read(hybridSlot)["queue"].orEmpty()))}
internal suspend fun DevelopmentRun.saveHybridQueue(tasks:List<HybridBuildTask>)=withContext(Dispatchers.IO){records.save(hybridSlot,mapOf("queue" to encodeHybridQueue(tasks)))}
internal suspend fun DevelopmentRun.hybridSourceId():String=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage).filterKeys{it !in setOf("astra-build-receipt.json","astra-build-provenance.dsse.json")})}
internal suspend fun DevelopmentRun.executeHybridQueueTask(tasks:List<HybridBuildTask>,id:String,update:(List<HybridBuildTask>)->Unit):List<HybridBuildTask>{
    require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
    projectRoot()
    var all=tasks
    val original=all.single{it.id==id}
    require(original.phase==HybridBuildPhase.QUEUED && original.source==hybridSourceId()){"Source changed since queueing. Create a new reviewed request."}
    check(gate.review("Run queued hybrid build?",original.profile.title+" · source "+original.source+"\n"+original.config.getValue("compile")+"\n"+original.config.getValue("verify")+
        "\nCandidates: "+original.workers.joinToString{it.label}+"\n"+(if(original.remoteOnly)"Remote only; no local build." else "Prefer verified compatible local runtime.")+
        "\nCapability probes only before selecting worker. Exact source transfer independently reviewed. No automatic retry.","Run queued build"))
    var state=original.copy(phase=HybridBuildPhase.RUNNING)
    suspend fun persist(next:HybridBuildTask){
        state=next;all=all.map{if(it.id==id)next else it}
        saveHybridQueue(all);update(all)
    }
    persist(state)
    try{
        var local=false
        if(!original.remoteOnly){
            val probe=command(envScript(original.config)+probeScript(original.profile),privateOutput=true)
            require(probe.ok && "ASTRA-PROBE-DONE" in probe.text){"Local runtime probe failed; route not guessed."}
            local=workerProbeCompatible(probe.text)
        }
        val result=if(local){
            persist(state.copy(route="Local runtime"))
            require(original.source==hybridSourceId()){"Source changed during probe."}
            recordedBuild(original.config,false)
        }else{
            val prior=all.filter{it.phase==HybridBuildPhase.COMPLETED}.map{it.route}
            var selected:BuildWorkerDestination?=null
            for(worker in orderedBuildWorkers(original.workers,prior)){
                check(gate.review("Probe compatible build worker?",worker.label+"\nTool requirement probe only; no project source transferred.","Probe"))
                val probe=commandOnline(worker.command(probeScript(original.profile)),privateOutput=true)
                if(probe.ok&&workerProbeCompatible(probe.text)){selected=worker;break}
            }
            val worker=requireNotNull(selected){"No authorized compatible worker verified."}
            persist(state.copy(route=worker.label))
            require(original.source==hybridSourceId()){"Source changed during probes."}
            runWorker(original.config+mapOf("host" to worker.host,"image" to worker.image,"engine" to worker.engine))
        }
        persist(state.copy(phase=HybridBuildPhase.COMPLETED,result=cleaned(result).take(3000)))
    }catch(cancelled:CancellationException){
        withContext(NonCancellable){persist(state.copy(phase=HybridBuildPhase.INTERRUPTED,result="Interrupted; inspect execution destination. No automatic retry."))}
        throw cancelled
    }catch(error:Exception){
        persist(state.copy(phase=HybridBuildPhase.BLOCKED,result=cleaned(error.message.orEmpty()).take(1200)+"\nReview exact destination before a new dispatch."))
    }
    return all
}
