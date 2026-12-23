package com.astracode.app

import org.json.JSONArray
import java.util.concurrent.TimeUnit

internal data class AdvisoryCoordinate(val artifact: String,val version: String) {
    fun validate() {
        require(artifact.matches(Regex("[A-Za-z0-9_.-]{1,100}:[A-Za-z0-9_.-]{1,100}")) &&
            version.matches(Regex("[0-9][A-Za-z0-9_.-]{0,99}")) && !version.endsWith("SNAPSHOT",true)) {
            "Dependency watch accepts fixed Maven versions only."
        }
    }
}
internal fun fixedAdvisoryCoordinates(uses: List<LibraryUse>): List<AdvisoryCoordinate> =
    uses.map { AdvisoryCoordinate(it.artifact,it.version) }.distinct()
        .filter { runCatching { it.validate() }.isSuccess }.sortedWith(compareBy({it.artifact},{it.version}))

internal fun advisoryCoordinates(uses: List<LibraryUse>): List<AdvisoryCoordinate> =
    fixedAdvisoryCoordinates(uses).also { require(it.size<=100) { "More than 100 fixed direct Maven coordinates; use manual review instead." } }
internal data class ResolvedAdvisoryPin(val module:String,val configuration:String,val sourceHash:String,val reportSha:String,val observedAt:Long){
    init{require(module.matches(Regex("[A-Za-z0-9_-]{1,60}"))&&configuration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}"))&&sourceHash.matches(Regex("[a-f0-9]{64}"))&&reportSha.matches(Regex("[a-f0-9]{64}"))&&observedAt>0)}
}
internal fun resolvedAdvisoryCoordinates(inventory:GradleResolvedInventory):List<AdvisoryCoordinate>{
    val fixed=inventory.components.mapNotNull{component->
        val group=component.group ?:return@mapNotNull null;val version=component.version ?:return@mapNotNull null
        AdvisoryCoordinate(group+":"+component.name,version).takeIf{runCatching{it.validate()}.isSuccess}
    }.distinct().sortedWith(compareBy({it.artifact},{it.version}))
    require(fixed.size in 1..250){"Select a configuration with 1–250 eligible fixed resolved Maven coordinates."}
    return fixed
}
internal data class AdvisoryWatch(
    val approved: List<AdvisoryCoordinate>,
    val lastAttempt: Long = 0,
    val lastSuccess: Long = 0,
    val status: String = "Awaiting first check",
    val report: String = "",
    val paused: Boolean = false,
    val resolution:ResolvedAdvisoryPin?=null
) {
    fun validate() {
        require(approved.size in 1..(if(resolution==null)100 else 250) && approved==approved.distinct().sortedWith(compareBy({it.artifact},{it.version})))
        approved.forEach(AdvisoryCoordinate::validate)
        require(lastAttempt>=0 && lastSuccess in 0..lastAttempt && status.length<=200 && report.length<=24000)
    }
    fun due(now: Long): Boolean = !paused && (lastAttempt==0L || now>=lastAttempt && now-lastAttempt>=TimeUnit.HOURS.toMillis(24))
    fun encode(): Map<String,String> {
        validate()
        return mapOf("approved" to JSONArray().apply { approved.forEach { put(it.artifact+"|"+it.version) } }.toString(),
            "lastAttempt" to lastAttempt.toString(),"lastSuccess" to lastSuccess.toString(),
            "status" to status,"report" to report,"paused" to paused.toString())+(resolution?.let{mapOf("module" to it.module,"configuration" to it.configuration,"sourceHash" to it.sourceHash,"reportSha" to it.reportSha,"observedAt" to it.observedAt.toString())}?:emptyMap())
    }
    companion object {
        fun decode(data: Map<String,String>): AdvisoryWatch? {
            if(data.isEmpty())return null
            val rows=JSONArray(data.getValue("approved"))
            val pin=data["module"]?.let{ResolvedAdvisoryPin(it,data.getValue("configuration"),data.getValue("sourceHash"),data.getValue("reportSha"),data.getValue("observedAt").toLong())}
            require(rows.length() in 1..(if(pin==null)100 else 250))
            val items=List(rows.length()) { i ->
                val row=rows.getString(i).split('|')
                require(row.size==2)
                AdvisoryCoordinate(row[0],row[1])
            }
            return AdvisoryWatch(items,data.getValue("lastAttempt").toLong(),data.getValue("lastSuccess").toLong(),
                data.getValue("status"),data.getValue("report"),data.getValue("paused").toBooleanStrict(),pin).also { it.validate() }
        }
    }
}

/** Never query newly discovered dependencies under a previously approved scope. */
internal suspend fun checkAdvisoryScope(watch: AdvisoryWatch, current: List<AdvisoryCoordinate>, now: Long,
                                        send: suspend (List<LibraryUse>)->String): AdvisoryWatch {
    watch.validate()
    if(watch.paused || !watch.due(now)) return watch
    if(current!=watch.approved) return watch.copy(paused=true,status="Dependency scope changed. Renew approval; nothing sent.")
    val output=send(current.map { LibraryUse("",it.artifact,it.version) }).take(24000)
    val status=when {
        watch.lastSuccess==0L -> "First check completed"
        output==watch.report -> "Results unchanged"
        else -> "Advisory results changed; review"
    }
    return watch.copy(lastAttempt=now,lastSuccess=now,status=status,report=output)
}

internal suspend fun checkResolvedAdvisoryScope(watch:AdvisoryWatch,currentSource:String,now:Long,send:suspend (List<LibraryUse>)->String):AdvisoryWatch{
    val pin=requireNotNull(watch.resolution)
    if(watch.paused || !watch.due(now))return watch
    if(pin.sourceHash!=currentSource)return watch.copy(paused=true,status="Resolved inventory source changed. Re-resolve and renew; nothing sent.")
    return checkAdvisoryScope(watch,watch.approved,now,send)
}
