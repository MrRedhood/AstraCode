package com.astracode.app

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class AstraSystem(val title:String,val pose:Expression,val scopes:Set<ChatTool>){
    CORE("AstraCore",Expression.Reading,setOf(ChatTool.READ,ChatTool.WRITE,ChatTool.TERMINAL)),
    BOT("AstraBot",Expression.Blink,setOf(ChatTool.READ,ChatTool.AGENT)),
    MIND("AstraMind",Expression.Thinking,setOf(ChatTool.READ,ChatTool.FIND,ChatTool.RECALL)),
    SWARM("AstraSwarm",Expression.Team,setOf(ChatTool.AGENT,ChatTool.DELEGATE,ChatTool.SKILL)),
    FORGE("AstraForge",Expression.Team,setOf(ChatTool.READ,ChatTool.CREATE,ChatTool.WRITE,ChatTool.TERMINAL)),
    LAB("AstraLab",Expression.Scanning,setOf(ChatTool.READ,ChatTool.BUILD,ChatTool.TERMINAL)),
    BRIDGE("AstraBridge",Expression.Skill,setOf(ChatTool.AGENT,ChatTool.WEB,ChatTool.SANDBOX)),
    RUNTIME("AstraRuntime",Expression.Terminal,setOf(ChatTool.TERMINAL,ChatTool.INSTALL)),
    CANVAS("AstraCanvas",Expression.Coding,setOf(ChatTool.READ,ChatTool.CREATE,ChatTool.WRITE)),
    CLOUD("AstraCloud",Expression.Scanning,setOf(ChatTool.READ,ChatTool.WEB,ChatTool.TERMINAL)),
    SHIELD("AstraShield",Expression.Scanning,setOf(ChatTool.READ,ChatTool.FIND,ChatTool.TERMINAL)),
    DEPLOY("AstraDeploy",Expression.Terminal,setOf(ChatTool.TERMINAL,ChatTool.WEB,ChatTool.BUILD));
}
internal fun astraWorkbenchSystem(page:String)=when(page){
    "Project"->AstraSystem.MIND;"Builds"->AstraSystem.RUNTIME;"Agents"->AstraSystem.SWARM;"Devices"->AstraSystem.LAB
    "Services"->AstraSystem.DEPLOY;"Quality","Maintenance"->AstraSystem.SHIELD;else->AstraSystem.CORE
}
internal enum class AstraOperationPhase{STARTED,COMPLETED,FAILED,DECLINED,BLOCKED,QUARANTINED,INTERRUPTED}
internal data class AstraOperation(
    val id:String,val system:AstraSystem,val kind:String,val label:String,val phase:AstraOperationPhase,val at:Long,val elapsed:Long?=null
){
    init{require(id.length in 1..64 && kind in setOf("TASK","TOOL") && label.length in 1..140 && cleaned(label)==label && at>0 && (elapsed==null||elapsed>=0))}
    fun encode()=JSONObject().put("id",id).put("system",system.name).put("kind",kind).put("label",label)
        .put("phase",phase.name).put("at",at).put("elapsed",elapsed?:JSONObject.NULL).toString()
    companion object{fun decode(raw:String):AstraOperation{
        val o=JSONObject(raw);return AstraOperation(o.getString("id"),AstraSystem.valueOf(o.getString("system")),o.getString("kind"),o.getString("label"),
            AstraOperationPhase.valueOf(o.getString("phase")),o.getLong("at"),if(o.isNull("elapsed"))null else o.getLong("elapsed"))
    }}
}
internal fun auditRecoveredOperation(row:AstraOperation,alive:Set<String>)=
    if(row.phase==AstraOperationPhase.STARTED&&row.id !in alive)row.copy(phase=AstraOperationPhase.INTERRUPTED) else row
internal fun auditToolPhase(enabled:Boolean,outcome:ToolOutcome?)=when{
    !enabled->AstraOperationPhase.BLOCKED
    outcome==null->AstraOperationPhase.DECLINED
    outcome.quarantined->AstraOperationPhase.QUARANTINED
    outcome.ok->AstraOperationPhase.COMPLETED
    else->AstraOperationPhase.FAILED
}
internal class AstraOperationLedger(private val records:ProjectRecords){
    private companion object{
        val live=ConcurrentHashMap.newKeySet<String>()
        val lock=Any()
        const val slot="astra-operation-ledger-v1"
    }
    private fun rows()=records.read(slot).values.map{AstraOperation.decode(it)}.sortedBy{it.at}.map{auditRecoveredOperation(it,live)}
    suspend fun read():List<AstraOperation> = withContext(Dispatchers.IO){synchronized(lock){rows().asReversed()}}
    suspend fun begin(system:AstraSystem,kind:String,label:String):String?=withContext(NonCancellable+Dispatchers.IO){
        val id=UUID.randomUUID().toString();live+=id
        try{
            synchronized(lock){
                val operation=AstraOperation(id,system,kind,cleaned(label).filterNot(Char::isISOControl).take(140).ifBlank{"Operation"},AstraOperationPhase.STARTED,System.currentTimeMillis())
                val prior=rows().takeLast(199)+operation
                records.save(slot,prior.associate{it.id to it.encode()})
            }
            id
        }catch(_:Exception){live-=id;null}
    }
    suspend fun finish(id:String?,phase:AstraOperationPhase)=withContext(NonCancellable+Dispatchers.IO){
        if(id==null)return@withContext
        try{
            synchronized(lock){
                val prior=rows()
                val next=prior.map{row->if(row.id==id&&row.phase==AstraOperationPhase.STARTED)
                    row.copy(phase=phase,elapsed=(System.currentTimeMillis()-row.at).coerceAtLeast(0)) else row}
                records.save(slot,next.associate{it.id to it.encode()})
            }
        }catch(_:Exception){}finally{live-=id}
    }
}
