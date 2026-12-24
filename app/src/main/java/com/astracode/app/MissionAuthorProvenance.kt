package com.astracode.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.util.UUID

private val authorHashPattern=Regex("[a-f0-9]{64}")
private val authorMissionIdPattern=Regex("[a-f0-9]{32}")
internal fun validMissionAuthorProvenanceId(value:String)=authorMissionIdPattern.matches(value)
internal fun missionAuthorProvenanceSlot(id:String):String{
    require(validMissionAuthorProvenanceId(id)){"Invalid mission author provenance ID."}
    return "mission-authors-v1-$id"
}

/** Only hashed provider/model identities, never credentials, endpoint URLs or prompt material. */
internal data class MissionAuthorProvenance(val id:String,val routes:Set<String>){
    init{
        require(validMissionAuthorProvenanceId(id)){"Invalid mission author provenance ID."}
        require(routes.size in 1..24&&routes.all(authorHashPattern::matches)){"Invalid mission author provenance."}
    }
    fun reserve(key:String):MissionAuthorProvenance=copy(routes=routes+key)
    fun encode():Map<String,String> = mapOf("version" to "1","mission" to id,"routes" to routes.sorted().joinToString(","))
    companion object{
        fun fresh(routes:Set<String>)=MissionAuthorProvenance(UUID.randomUUID().toString().replace("-",""),routes)
        fun decode(record:Map<String,String>):MissionAuthorProvenance{
            require(record.keys==setOf("version","mission","routes")&&record["version"]=="1"){
                "Mission author provenance missing or invalid; start a new reviewed mission."
            }
            val keys=record.getValue("routes").split(",")
            require(keys.distinct().size==keys.size){"Mission author provenance contains duplicate identities."}
            return MissionAuthorProvenance(record.getValue("mission"),keys.toSet())
        }
    }
}

internal fun verifyMissionAuthorProof(state:MissionState,record:Map<String,String>,known:Set<String> = emptySet()):MissionAuthorProvenance{
    require(validMissionAuthorProvenanceId(state.authorProvenanceId)){
        "Mission author provenance is not available. Start a new reviewed mission."
    }
    val proof=MissionAuthorProvenance.decode(record)
    require(proof.id==state.authorProvenanceId&&proof.routes.containsAll(state.authorRoutes)&&proof.routes.containsAll(known)){
        "Mission author provenance changed or is incomplete. Start a new reviewed mission."
    }
    return proof
}

internal fun prepareMissionAuthorProof(prior:MissionState?,primary:String,record:Map<String,String> = emptyMap()):MissionAuthorProvenance{
    if(prior!=null&&prior.authorProvenanceId.isNotBlank()){
        val proof=verifyMissionAuthorProof(prior,record)
        require(primary in proof.routes){"Mission author provenance does not match the selected route."}
        return proof
    }
    // Old checkpoints persisted author identity only at later progress saves. A
    // crash could have lost an actual pre-restart author; a strict resumed
    // consensus mission cannot assert independent review of those changes.
    require(prior?.spec?.consensusReview!=true){
        "This older strict mission has no durable author provenance. Start a new reviewed mission."
    }
    return MissionAuthorProvenance.fresh(prior?.authorRoutes.orEmpty()+primary)
}

internal suspend fun DevelopmentRun.prepareDurableMissionAuthors(prior:MissionState?):MissionAuthorProvenance{
    val existingId=prior?.authorProvenanceId.orEmpty()
    val saved=if(existingId.isNotBlank())withContext(Dispatchers.IO){
        records.read(missionAuthorProvenanceSlot(existingId))
    }else emptyMap()
    return prepareMissionAuthorProof(prior,reviewerRouteKey(route.id,route.model),saved)
}

internal suspend fun DevelopmentRun.readDurableMissionAuthors():Set<String> = missionAuthorLock.withLock{
    val state=requireNotNull(mission){"No current mission author provenance."}
    val known=missionAuthorRoutes.toSet()
    val proof=withContext(Dispatchers.IO){
        verifyMissionAuthorProof(state,records.read(missionAuthorProvenanceSlot(state.authorProvenanceId)),known)
    }
    missionAuthorRoutes.clear();missionAuthorRoutes+=proof.routes
    proof.routes
}

/** Reserve BEFORE dispatch, including attempts that fail or are cancelled. */
internal suspend fun DevelopmentRun.reserveDurableMissionAuthor(key:String)=missionAuthorLock.withLock{
    val state=requireNotNull(mission){"No current mission author provenance."}
    val known=missionAuthorRoutes.toSet()
    val next=withContext(Dispatchers.IO){
        val slot=missionAuthorProvenanceSlot(state.authorProvenanceId)
        val proof=verifyMissionAuthorProof(state,records.read(slot),known)
        val reserved=proof.reserve(key)
        if(reserved!=proof)records.save(slot,reserved.encode())
        reserved
    }
    // If cancellation occurs after the durable save, the still-reserved route
    // is conservatively restored on resume before any independent reviewer.
    missionAuthorRoutes.clear();missionAuthorRoutes+=next.routes
}
