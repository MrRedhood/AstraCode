package com.astracode.app
import com.astracode.connectors.ProviderCooldownStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class AutonomousQueuePhase{QUEUED,RUNNING,PAUSED,VERIFIED,BLOCKED}
internal data class AutonomousGoal(val id:String,val request:String,val spec:MissionSpec,val build:String,val tests:String,val notes:String,
    val source:String,val identity:String,val phase:AutonomousQueuePhase=AutonomousQueuePhase.QUEUED,val detail:String=""){
    init{
        require(id.matches(Regex("[a-f0-9]{16}"))&&source.matches(Regex("[a-f0-9]{64}"))&&identity.matches(Regex("[a-f0-9]{64}")))
        require(request.length in 1..6000&&build.length in 1..1800&&tests.length in 1..1800&&notes.length<=5000&&detail.length<=500)
        require(listOf(request,build,tests,notes,detail).all{cleaned(it)==it}&&spec.consensusReview&&spec.adaptiveBudget&&spec.capabilityRouter)
        spec.validate()
    }
    fun encode()=JSONObject().put("id",id).put("request",request).put("spec",autonomousSpecJson(spec)).put("build",build).put("tests",tests).put("notes",notes)
        .put("source",source).put("identity",identity).put("phase",phase.name).put("detail",detail)
    companion object{fun decode(o:JSONObject)=AutonomousGoal(o.getString("id"),o.getString("request"),autonomousSpecDecode(o.getJSONObject("spec")),
        o.getString("build"),o.getString("tests"),o.getString("notes"),o.getString("source"),o.getString("identity"),AutonomousQueuePhase.valueOf(o.getString("phase")),o.getString("detail"))}
}
private fun autonomousSpecJson(spec:MissionSpec)=JSONObject().put("target",spec.target.name).put("setup",spec.setup).put("resume",spec.resume).put("device",spec.device)
    .put("journey",spec.journey).put("module",spec.module).put("criteria",spec.criteria).put("suggest",spec.suggestChecks).put("adaptive",spec.adaptiveBudget)
    .put("consensus",spec.consensusReview).put("failover",spec.allowFailover).put("router",spec.capabilityRouter).put("worker",spec.remoteWorker).apply{if(spec.visualBaselineSha.isNotBlank()){put("visualBaseline",spec.visualBaselineSha);put("visualTolerance",spec.visualChannelTolerance);put("visualAllowed",spec.visualChangedBps)}}
private fun autonomousSpecDecode(o:JSONObject)=MissionSpec(GoalTarget.valueOf(o.getString("target")),o.getBoolean("setup"),o.getBoolean("resume"),
    o.getBoolean("device"),o.getString("journey"),o.getString("module"),o.getString("criteria"),o.getBoolean("suggest"),o.getBoolean("adaptive"),o.getBoolean("consensus"),o.getBoolean("failover"),o.getBoolean("router"),o.optString("worker",""),o.optString("visualBaseline",""),o.optInt("visualTolerance",12),o.optInt("visualAllowed",200))
internal fun autonomousGoalKey(request:String,spec:MissionSpec,build:String,tests:String,notes:String,source:String,identity:String)=
    contentId(listOf(request.trim(),autonomousSpecJson(spec).toString(),build,tests,notes,source,identity).joinToString("\u0000").toByteArray()).take(16)
private const val autonomousQueueSlot="autonomous-goal-queue"
private const val autonomousActiveSlot="autonomous-goal-active"
internal fun encodeAutonomousQueue(goals:List<AutonomousGoal>):String{
    require(goals.size<=20&&goals.map{it.id}.distinct().size==goals.size)
    return JSONArray(goals.map{it.encode()}).toString()
}
internal fun decodeAutonomousQueue(raw:String):List<AutonomousGoal>{
    if(raw.isBlank())return emptyList()
    require(raw.length<=400000&&ContractJson(raw).parse() is List<*>)
    val a=JSONArray(raw);require(a.length()<=20)
    return (0 until a.length()).map{AutonomousGoal.decode(a.getJSONObject(it))}.also{require(it.map{g->g.id}.distinct().size==it.size)}
}
internal fun goalMatchesMission(goal:AutonomousGoal,state:MissionState?)=state!=null&&state.request==goal.request&&state.identity==goal.identity&&state.spec==goal.spec
internal fun autonomousPhaseFor(goal:AutonomousGoal,state:MissionState?,active:Boolean):AutonomousQueuePhase{
    if(goal.phase !in setOf(AutonomousQueuePhase.RUNNING,AutonomousQueuePhase.PAUSED))return goal.phase
    if(!goalMatchesMission(goal,state))return if(active)goal.phase else AutonomousQueuePhase.BLOCKED
    if(missionCompletionVerified(requireNotNull(state)))return AutonomousQueuePhase.VERIFIED
    if(state.phase==MissionPhase.DONE)return AutonomousQueuePhase.BLOCKED
    return if(active&&state.running)AutonomousQueuePhase.RUNNING else AutonomousQueuePhase.PAUSED
}
private fun directAutonomousQueue(records:ProjectRecords)=decodeAutonomousQueue(records.read(autonomousQueueSlot)["goals"].orEmpty())
private fun saveAutonomousQueue(records:ProjectRecords,goals:List<AutonomousGoal>)=records.save(autonomousQueueSlot,mapOf("goals" to encodeAutonomousQueue(goals)))
internal suspend fun DevelopmentRun.readAutonomousQueue():List<AutonomousGoal> = withContext(Dispatchers.IO){
    val activeId=records.read(autonomousActiveSlot)["id"]
    directAutonomousQueue(records).map{goal->
        if(goal.id==activeId)goal.copy(phase=autonomousPhaseFor(goal,mission,missionRunning)) else if(goal.phase==AutonomousQueuePhase.RUNNING)goal.copy(phase=AutonomousQueuePhase.BLOCKED,detail="Dispatch binding missing; no automatic replay.") else goal
    }
}
internal suspend fun DevelopmentRun.enqueueAutonomousGoal():AutonomousGoal{
    require(route.cli==null&&route.web==null){"Autonomous queue requires an authorized API model and two independent reviewers."}
    check(!dirty()&&!pending)
    val spec=missionSpec.copy(consensusReview=true,adaptiveBudget=true,capabilityRouter=true)
    spec.validate()
    val source=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
    val identity=missionIdentity(spec.consensusReview,spec.allowFailover,spec.capabilityRouter,spec.remoteWorker)
    val request=goal.trim()
    val id=autonomousGoalKey(request,spec,build,tests,notes,source,identity)
    val queued=AutonomousGoal(id,request,spec,build,tests,notes,source,identity)
    check(gate.review("Queue autonomous development goal?",request+"\nCriteria: "+spec.criteria+"\nSource "+source+
        "\nExact route and current permissions/reviewer/budget identity pinned. Independent paired review, adaptive budget and capability routing enabled; configured failover only if already selected. No model calls or source changes until dispatch.","Queue goal"))
    withContext(Dispatchers.IO){
        val existing=directAutonomousQueue(records)
        require(existing.size<20 && existing.none{it.id==id}){"Matching goal/source/route is already queued or recorded."}
        saveAutonomousQueue(records,existing+queued)
    }
    return queued
}
internal suspend fun DevelopmentRun.syncAutonomousMissionReceipt(state:MissionState){
    if(state.running&&state.phase!=MissionPhase.DONE)return
    withContext(Dispatchers.IO){
        val id=records.read(autonomousActiveSlot)["id"]?:return@withContext
        val goals=directAutonomousQueue(records);val goal=goals.singleOrNull{it.id==id}?:return@withContext
        if(!goalMatchesMission(goal,state))return@withContext
        val phase=autonomousPhaseFor(goal,state,false)
        val detail=when(phase){AutonomousQueuePhase.VERIFIED->"Mission verified against recorded acceptance checks."
            AutonomousQueuePhase.PAUSED->"Persisted mission paused at "+state.phase.title+"; resume existing mission only."
            AutonomousQueuePhase.BLOCKED->"Mission not verified; inspect acceptance evidence."
            else->"Recorded mission state "+state.phase.title}
        saveAutonomousQueue(records,goals.map{if(it.id==id)it.copy(phase=phase,detail=detail) else it})
    }
}
internal suspend fun DevelopmentRun.dispatchAutonomousGoal(id:String):String{
    require(route.cli==null&&route.web==null);check(!dirty()&&!pending)
    val queue=readAutonomousQueue();val job=queue.single{it.id==id}
    require(job.phase==AutonomousQueuePhase.QUEUED||job.phase==AutonomousQueuePhase.PAUSED)
    val resume=job.phase==AutonomousQueuePhase.PAUSED
    if(resume)require(goalMatchesMission(job,mission)&&mission?.phase!=MissionPhase.DONE)
    else{
        require(mission==null||missionCompletionVerified(requireNotNull(mission))){"Finish or explicitly discard another mission before dispatch."}
        require(job.source==withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}){"Queued source changed. Queue a new reviewed goal."}
    }
    require(job.identity==missionIdentity(true,job.spec.allowFailover,true,job.spec.remoteWorker)){"Provider, reviewer, permission, environment or budget identity changed. Review and queue a fresh goal."}
    ProviderCooldownStore(app).requireAvailable(route.provider)
    check(gate.review(if(resume)"Resume existing queued autonomous mission?" else "Dispatch queued autonomous mission?",job.request+"\nCriteria: "+job.spec.criteria+
        "\nPinned source/route identity and existing exact mission recovery, independent review, normal budgets and per-tool permission checks. External effect uncertainty always requires review. No automatic quota retries.","Start mission"))
    withContext(Dispatchers.IO){
        saveAutonomousQueue(records,directAutonomousQueue(records).map{if(it.id==id)it.copy(phase=AutonomousQueuePhase.RUNNING,detail="Mission dispatched") else it})
        records.save(autonomousActiveSlot,mapOf("id" to id))
    }
    try{
        if(!resume){goal=job.request;build=job.build;tests=job.tests;notes=job.notes;missionSpec=job.spec}
        startMission(resume)
    }finally{
        withContext(NonCancellable+Dispatchers.IO){
            val rows=directAutonomousQueue(records)
            val current=rows.single{it.id==id}
            if(current.phase==AutonomousQueuePhase.RUNNING){
                val phase=autonomousPhaseFor(current,mission,false)
                saveAutonomousQueue(records,rows.map{if(it.id==id)it.copy(phase=phase,detail="Inspect current mission and exact evidence; no duplicate dispatch.") else it})
            }
        }
    }
    val finished=readAutonomousQueue().single{it.id==id}
    return finished.phase.name+" · "+finished.detail
}
internal suspend fun DevelopmentRun.removeAutonomousGoal(id:String){
    val queued=readAutonomousQueue().single{it.id==id};require(queued.phase!=AutonomousQueuePhase.RUNNING)
    check(gate.review("Remove local queued goal?",queued.request.take(400)+"\nOnly queue record removed; existing mission, files and remote effects unchanged.","Remove queue entry"))
    withContext(Dispatchers.IO){
        saveAutonomousQueue(records,directAutonomousQueue(records).filterNot{it.id==id})
        if(records.read(autonomousActiveSlot)["id"]==id)records.save(autonomousActiveSlot,emptyMap())
    }
}
