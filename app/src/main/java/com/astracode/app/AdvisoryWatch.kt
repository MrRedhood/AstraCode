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
internal data class AdvisoryWatch(
    val approved: List<AdvisoryCoordinate>,
    val lastAttempt: Long = 0,
    val lastSuccess: Long = 0,
    val status: String = "Awaiting first check",
    val report: String = "",
    val paused: Boolean = false
) {
    fun validate() {
        require(approved.size in 1..100 && approved==approved.distinct().sortedWith(compareBy({it.artifact},{it.version})))
        approved.forEach(AdvisoryCoordinate::validate)
        require(lastAttempt>=0 && lastSuccess in 0..lastAttempt && status.length<=200 && report.length<=24000)
    }
    fun due(now: Long): Boolean = !paused && (lastAttempt==0L || now>=lastAttempt && now-lastAttempt>=TimeUnit.HOURS.toMillis(24))
    fun encode(): Map<String,String> {
        validate()
        return mapOf("approved" to JSONArray().apply { approved.forEach { put(it.artifact+"|"+it.version) } }.toString(),
            "lastAttempt" to lastAttempt.toString(),"lastSuccess" to lastSuccess.toString(),
            "status" to status,"report" to report,"paused" to paused.toString())
    }
    companion object {
        fun decode(data: Map<String,String>): AdvisoryWatch? {
            if(data.isEmpty())return null
            val rows=JSONArray(data.getValue("approved"))
            require(rows.length() in 1..100)
            val items=List(rows.length()) { i ->
                val row=rows.getString(i).split('|')
                require(row.size==2)
                AdvisoryCoordinate(row[0],row[1])
            }
            return AdvisoryWatch(items,data.getValue("lastAttempt").toLong(),data.getValue("lastSuccess").toLong(),
                data.getValue("status"),data.getValue("report"),data.getValue("paused").toBooleanStrict()).also { it.validate() }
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
