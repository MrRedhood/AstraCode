package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import org.json.JSONObject

internal data class DevelopmentHandoff(
    val sourceId:String,val sourceCount:Int,val goal:String,val build:String,val tests:String,val notes:String,val phase:String,val priorStatus:String,val checkpoint:String="",val slots:Int=0
){
    fun validate(){
        require(sourceId.matches(Regex("[a-f0-9]{64}")) && sourceCount in 1..12000)
        require(goal.isNotBlank() && goal.length<=6000 && build.length in 1..1800 && tests.length in 1..1800 && notes.length<=5000 && phase.length<=100 && priorStatus.length<=500)
        require(listOf(goal,build,tests,notes,phase,priorStatus).all{cleaned(it)==it && ExternalInstructionGuard.detect(it).isEmpty()})
        if(checkpoint.isNotBlank())requireNotNull(portableMission()).also{require(it.sourceId==sourceId && slots in 1..3)} else require(slots==0)
    }
    fun encode():ByteArray{validate();return JSONObject().put("format",if(checkpoint.isBlank())"astra-handoff-1" else "astra-handoff-2").put("sourceId",sourceId).put("sourceCount",sourceCount)
        .put("goal",goal).put("build",build).put("tests",tests).put("notes",notes).put("phase",phase).put("priorStatus",priorStatus).apply{if(checkpoint.isNotBlank()){put("checkpoint",checkpoint);put("slots",slots)}}.toString().toByteArray().also{require(it.size<=200000)}}
    fun portableMission():MissionState?{
        if(checkpoint.isBlank())return null
        require(checkpoint.toByteArray().size<=150000 && slots in 1..3)
        val json=ContractJson(checkpoint).parse() as? Map<*,*> ?:error("Invalid checkpoint")
        val fields=json.entries.associate{(key,value)->(key as? String ?:error("Invalid field")) to (value as? String ?:error("Invalid value"))}
        val state=requireNotNull(MissionState.restore(fields))
        require(fields.keys==state.snapshot().keys && state.snapshot()==fields)
        require(state.identity=="portable" && !state.running && state.phase in setOf(MissionPhase.PLAN,MissionPhase.IMPLEMENT))
        require(state.pass==0 && state.failure.isEmpty() && !state.recovery && state.artifacts.isEmpty() && state.checks==MissionCheckEvidence() && state.requirements.isEmpty() && state.consensusReviews.isEmpty() && state.failovers==0 && state.evidence.isEmpty())
        require(!state.spec.setup && !state.spec.resume && !state.spec.device && !state.spec.suggestChecks && !state.spec.allowFailover && state.spec.journey.isEmpty() && !state.spec.remoteBuild)
        require(state.calls in 0..24 && state.commands in 0..48 && state.tokens in 0..480000)
        require(listOf(state.request,state.plan,state.build,state.tests,state.spec.criteria).all{cleaned(it)==it && ExternalInstructionGuard.detect(it).isEmpty()})
        require(state.staged.values.all{cleaned(it)==it && ExternalInstructionGuard.detect(it).isEmpty()})
        if(state.plan.isBlank())require(state.phase==MissionPhase.PLAN && state.staged.isEmpty() && state.validatedWorkers.isEmpty() && state.wave==0 && state.assignmentGraph.isEmpty())
        else{
            val parts=assignments(JSONObject(state.plan))
            val waves=assignmentWaves(parts,slots)
            val validated=validateMissionWorkerCheckpoint(parts,waves,state.wave,state.validatedWorkers)
            require(state.assignmentGraph==missionAssignmentGraph(parts,waves) && validated==state.validatedWorkers)
            require(state.staged.keys.all{path->validated.any{path in parts[it].paths}})
        }
        return state
    }
    fun validateProposals(files:Map<String,String>){
        val state=portableMission()?:return
        require(matches(files))
        if(state.plan.isBlank())return
        val parts=assignments(JSONObject(state.plan))
        val staged=state.staged.entries.map{Revision(it.key,files[it.key],it.value)}
        val receipts=state.validatedWorkers.flatMap{i->missionBusDelivery(parts,parts[i],staged,state.validatedWorkers).receipts}
        require(receipts.toSet()==state.handoffReceipts.toSet()){"Proposal dependency receipts do not match."}
        for(i in state.validatedWorkers){
            val part=parts[i]
            val proposed=state.staged.filterKeys{it in part.paths}
            val checked=stageAssignment(part,files,JSONObject(proposed))
            require(checked.associate{it.path to requireNotNull(it.after)}==proposed)
        }
    }
    fun matches(files:Map<String,String>)=sourceCount==files.size && sourceId==sourceFingerprint(files)
    companion object{
        fun decode(bytes:ByteArray):DevelopmentHandoff{
            require(bytes.size in 1..200000)
            val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            val map=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid handoff")
            val standard=setOf("format","sourceId","sourceCount","goal","build","tests","notes","phase","priorStatus")
            require((map.keys==standard && map["format"]=="astra-handoff-1") || (map.keys==standard+setOf("checkpoint","slots") && map["format"]=="astra-handoff-2"))
            fun text(key:String)=map[key] as? String ?:error("Missing handoff field")
            val count=(map["sourceCount"] as? java.math.BigDecimal)?.intValueExact() ?:error("Invalid source count")
            return DevelopmentHandoff(text("sourceId"),count,text("goal"),text("build"),text("tests"),text("notes"),text("phase"),text("priorStatus"),map["checkpoint"] as? String ?: "",(map["slots"] as? java.math.BigDecimal)?.intValueExact() ?:0).also{it.validate()}
        }
    }
}
internal fun handoffInvite(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-handoff-1:")
internal fun parseHandoffInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite{
    require(raw.startsWith("astra-handoff-1:"))
    return ProjectTransferInvite.parse(raw.replaceFirst("astra-handoff-1:","astra-p2p-1:"),allowLoopback)
}
internal fun sealDevelopmentHandoff(invite:ProjectTransferInvite,handoff:DevelopmentHandoff):ByteArray{
    val nonce=ByteArray(32).also(SecureRandom()::nextBytes)
    val bytes=handoff.encode()
    return try{nonce+sealPeerMessage(invite,nonce,"development-handoff",bytes)}finally{bytes.fill(0)}
}
internal fun openDevelopmentHandoff(invite:ProjectTransferInvite,bytes:ByteArray):DevelopmentHandoff{
    require(bytes.size in 61..200060)
    val nonce=bytes.copyOfRange(0,32)
    val plain=openPeerMessage(invite,nonce,"development-handoff",bytes.copyOfRange(32,bytes.size))
    return try{DevelopmentHandoff.decode(plain)}finally{plain.fill(0)}
}

internal fun portableMissionCheckpoint(state:MissionState,slots:Int):String{
    // Only pre-commit first-pass plans/proposals. No verification, remote worker, grants, active processes or prior execution claims.
    require(state.phase in setOf(MissionPhase.PLAN,MissionPhase.IMPLEMENT) && state.pass==0 && state.failovers==0 && !state.recovery && !state.spec.allowFailover && !state.spec.remoteBuild && !state.spec.device)
    val portable=state.copy(identity="portable",running=false,spec=state.spec.copy(setup=false,resume=false,device=false,suggestChecks=false,journey="",remoteWorker="",allowFailover=false),failure="",evidence=emptyList(),artifacts=emptyMap(),checks=MissionCheckEvidence(),requirements=emptyList(),consensusReviews=emptyList())
    require(slots in 1..3)
    return JSONObject(portable.snapshot()).toString()
}
