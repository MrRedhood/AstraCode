package com.astracode.app

/** Local budget estimates are UTF-8 bytes / 4, not provider-billed tokens.
 * Journal entries contain counters and bounded provisional output allowances
 * only. No request text or executable operation can be replayed from them. */
internal fun missionTextEstimate(text:String):Long=(text.toByteArray(Charsets.UTF_8).size+3L)/4
internal fun missionUsageSlot(id:String):String{
    require(validMissionAuthorProvenanceId(id))
    return "mission-usage-v1-"+id
}
internal data class MissionUsageJournal(
    val id:String,val calls:Int=0,val commands:Int=0,val tokens:Long=0,
    val pending:Map<Int,Int> = emptyMap(),
){
    init{
        require(validMissionAuthorProvenanceId(id)&&calls in 0..24&&commands in 0..48&&tokens in 0..100_000_000)
        require(pending.size<=24&&pending.all{(key,amount)->key in 1..calls&&amount in 1..12_000})
    }
    val provisionalTokens:Long get()=pending.values.sumOf{it.toLong()}
    fun covers(state:MissionState):Boolean =
        state.usageJournalRequired&&id==state.authorProvenanceId&&state.calls in 0..calls&&state.commands in 0..commands&&state.tokens in 0..tokens

    /** Input is charged now. Even if the process stops during a response, the
     * attempt and its unresolved output allowance are retained across restart. */
    fun reserveRequest(input:Long,output:Int,callLimit:Int,tokenLimit:Int,strictOutput:Boolean=false):MissionUsageJournal{
        require(input>=0&&output in 1..12_000&&callLimit in 1..24&&tokenLimit>0)
        check(calls<callLimit){"Reached the request budget"}
        val available=tokenLimit.toLong()-tokens-provisionalTokens-input
        check(available>0&&(!strictOutput||available>=output)){"Not enough remaining estimated text-token envelope for this request."}
        return copy(calls=calls+1,tokens=tokens+input,pending=pending+(calls+1 to minOf(available,output.toLong()).toInt()))
    }
    /** A complete response replaces only its own provisional allowance.
     * An interrupted/unknown response conservatively consumes that allowance. */
    fun settleRequest(ticket:Int,actual:Long?):MissionUsageJournal{
        val provisional=checkNotNull(pending[ticket]){"Request reservation missing or already settled."}
        require(actual==null||actual>=0)
        return copy(tokens=tokens+(actual?:provisional.toLong()),pending=pending-ticket)
    }
    fun reserveCommand(limit:Int):MissionUsageJournal{
        require(limit in 1..48)
        check(commands<limit){"Command budget exhausted"}
        return copy(commands=commands+1)
    }
    fun reconcileInterrupted():MissionUsageJournal =
        if(pending.isEmpty())this else copy(tokens=tokens+provisionalTokens,pending=emptyMap())
    fun encode():Map<String,String> = mapOf(
        "version" to "1","mission" to id,"calls" to calls.toString(),"commands" to commands.toString(),
        "tokens" to tokens.toString(),"pending" to pending.toSortedMap().entries.joinToString(","){(key,value)->"$key:$value"})
    companion object{
        fun decode(record:Map<String,String>):MissionUsageJournal{
            require(record.keys==setOf("version","mission","calls","commands","tokens","pending")&&record["version"]=="1"){
                "Mission budget journal missing or invalid. Start a new reviewed mission."
            }
            val entries=record.getValue("pending").split(',').filter(String::isNotEmpty).map{entry->
                val fields=entry.split(':')
                require(fields.size==2)
                fields[0].toInt() to fields[1].toInt()
            }
            require(entries.size==entries.map{it.first}.distinct().size)
            return MissionUsageJournal(record.getValue("mission"),record.getValue("calls").toInt(),
                record.getValue("commands").toInt(),record.getValue("tokens").toLong(),entries.toMap()).also{
                require(it.encode()==record){"Mission budget journal has noncanonical or malformed counters."}
            }
        }
    }
}
internal fun restoreMissionUsage(state:MissionState,record:Map<String,String>):MissionUsageJournal{
    require(state.usageJournalRequired){"This older interrupted mission has no durable budget journal. Start a new reviewed mission."}
    val journal=MissionUsageJournal.decode(record)
    require(journal.covers(state)){"Mission budget journal is stale or belongs to another mission. Start a new reviewed mission."}
    return journal.reconcileInterrupted()
}
