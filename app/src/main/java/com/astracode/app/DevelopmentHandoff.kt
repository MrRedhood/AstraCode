package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import org.json.JSONObject

internal data class DevelopmentHandoff(
    val sourceId:String,val sourceCount:Int,val goal:String,val build:String,val tests:String,val notes:String,val phase:String,val priorStatus:String
){
    fun validate(){
        require(sourceId.matches(Regex("[a-f0-9]{64}")) && sourceCount in 1..12000)
        require(goal.isNotBlank() && goal.length<=6000 && build.length in 1..1800 && tests.length in 1..1800 && notes.length<=5000 && phase.length<=100 && priorStatus.length<=500)
        require(listOf(goal,build,tests,notes,phase,priorStatus).all{cleaned(it)==it && ExternalInstructionGuard.detect(it).isEmpty()})
    }
    fun encode():ByteArray{validate();return JSONObject().put("format","astra-handoff-1").put("sourceId",sourceId).put("sourceCount",sourceCount)
        .put("goal",goal).put("build",build).put("tests",tests).put("notes",notes).put("phase",phase).put("priorStatus",priorStatus).toString().toByteArray()}
    fun matches(files:Map<String,String>)=sourceCount==files.size && sourceId==sourceFingerprint(files)
    companion object{
        fun decode(bytes:ByteArray):DevelopmentHandoff{
            require(bytes.size in 1..80000)
            val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            val map=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid handoff")
            require(map.keys==setOf("format","sourceId","sourceCount","goal","build","tests","notes","phase","priorStatus") && map["format"]=="astra-handoff-1")
            fun text(key:String)=map[key] as? String ?:error("Missing handoff field")
            val count=(map["sourceCount"] as? java.math.BigDecimal)?.intValueExact() ?:error("Invalid source count")
            return DevelopmentHandoff(text("sourceId"),count,text("goal"),text("build"),text("tests"),text("notes"),text("phase"),text("priorStatus")).also{it.validate()}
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
    require(bytes.size in 61..80060)
    val nonce=bytes.copyOfRange(0,32)
    val plain=openPeerMessage(invite,nonce,"development-handoff",bytes.copyOfRange(32,bytes.size))
    return try{DevelopmentHandoff.decode(plain)}finally{plain.fill(0)}
}
