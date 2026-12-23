package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal data class UnifiedProjectHealth(
    val at:Long,val source:String,val files:Int,val debt:Int,val conflicts:Int,val securityHigh:Int,val securityReview:Int,
    val securityTruncated:Boolean,val checksSeen:Int,val currentChecks:Map<HealthCheckKind,Boolean>,
    val buildPassed:Int,val buildRuns:Int,val testPassed:Int,val testRuns:Int
){
    init{
        require(at>0 && source.matches(Regex("[a-f0-9]{64}")))
        require(listOf(files,debt,conflicts,securityHigh,securityReview,checksSeen,buildPassed,buildRuns,testPassed,testRuns).all{it>=0})
        require(buildPassed<=buildRuns && testPassed<=testRuns && checksSeen<=12)
    }
    fun report()=buildString{
        appendLine("Eligible source "+source.take(12)+" · "+files+" files")
        appendLine("Technical debt markers "+debt+" · merge conflicts "+conflicts)
        appendLine("Static security: "+securityHigh+" high-priority, "+securityReview+" review findings"+if(securityTruncated)" (coverage limited)" else "")
        appendLine("Latest matching stable-source checks: "+currentChecks.entries.joinToString(" · "){it.key.name+" "+if(it.value)"passed" else "failed"}.ifEmpty{"none verified for these source/check inputs"})
        appendLine("Recent comparable check reliability: build "+buildPassed+"/"+buildRuns+", tests "+testPassed+"/"+testRuns)
        append("Source/security findings are heuristic. Build/test rates use only recorded matching-command stable-source results, not background runs.")
    }
}
internal fun healthContract(files:Map<String,String>,build:String,tests:String):String{
    val checks=linkedMapOf(HealthCheckKind.Build to build,HealthCheckKind.Tests to tests)
    if(files.values.any{"com.android.application" in it})checks[HealthCheckKind.Lint]="sh gradlew --max-workers=2 lintDebug"
    return contentId(checks.entries.joinToString("\n"){(label,script)->label.name+"\u0000"+script}.toByteArray())
}
internal fun unifiedHealth(files:Map<String,String>,history:List<HealthSample>,contract:String,at:Long):UnifiedProjectHealth{
    val source=sourceFingerprint(files)
    val tech=healthOf(files)
    val security=scanStaticSecurity(files)
    val comparable=history.filter{it.stableSource && it.checkFingerprint==contract}.sortedByDescending{it.at}.take(12)
    val current=comparable.firstOrNull{it.projectFingerprint==source}
    fun passed(kind:HealthCheckKind)=comparable.count{it.results[kind]==true}
    fun observed(kind:HealthCheckKind)=comparable.count{kind in it.results}
    return UnifiedProjectHealth(at,source,files.size,tech.notes,tech.conflicts.size,
        security.findings.count{it.risk==SecurityRisk.HIGH_PRIORITY},security.findings.count{it.risk==SecurityRisk.REVIEW},
        security.truncated,comparable.size,current?.results.orEmpty(),passed(HealthCheckKind.Build),observed(HealthCheckKind.Build),
        passed(HealthCheckKind.Tests),observed(HealthCheckKind.Tests))
}
internal fun readUnifiedHealth(raw:String?):List<UnifiedProjectHealth> = runCatching{
    val values=JSONArray(raw ?: "[]")
    (0 until minOf(values.length(),20)).mapNotNull{i->runCatching{
        val v=values.getJSONObject(i);val results=v.getJSONObject("checks")
        val checks=HealthCheckKind.entries.filter{results.has(it.name)}.associateWith{results.get(it.name) as? Boolean ?:error("Invalid check")}
        UnifiedProjectHealth(v.getLong("at"),v.getString("source"),v.getInt("files"),v.getInt("debt"),v.getInt("conflicts"),
            v.getInt("securityHigh"),v.getInt("securityReview"),v.getBoolean("truncated"),v.getInt("seen"),checks,
            v.getInt("buildPassed"),v.getInt("buildRuns"),v.getInt("testPassed"),v.getInt("testRuns"))
    }.getOrNull()}.sortedByDescending{it.at}
}.getOrDefault(emptyList())
internal fun appendUnifiedHealth(raw:String?,mark:UnifiedProjectHealth):String=JSONArray(
    (listOf(mark)+readUnifiedHealth(raw)).sortedByDescending{it.at}.take(20).map{v->
        JSONObject().put("at",v.at).put("source",v.source).put("files",v.files).put("debt",v.debt).put("conflicts",v.conflicts)
            .put("securityHigh",v.securityHigh).put("securityReview",v.securityReview).put("truncated",v.securityTruncated).put("seen",v.checksSeen)
            .put("checks",JSONObject(v.currentChecks.mapKeys{it.key.name})).put("buildPassed",v.buildPassed).put("buildRuns",v.buildRuns)
            .put("testPassed",v.testPassed).put("testRuns",v.testRuns)
    }).toString()
