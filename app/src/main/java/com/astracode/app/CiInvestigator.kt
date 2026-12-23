package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal data class CiRepository(val owner:String,val repo:String,val branch:String) {
    init {
        require(owner.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")) && repo.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && repo!="." && repo!="..")
        require(branch.length in 1..160 && branch.matches(Regex("[A-Za-z0-9_./-]+")) && !branch.contains("..") && !branch.startsWith('-'))
    }
    val label get()="$owner/$repo · $branch"
    fun url(path:String):HttpUrl {
        require(path.matches(Regex("actions/(?:runs(?:/\\d+/attempts/\\d+/jobs)?|jobs/\\d+/steps/\\d+/logs)")))
        return "https://api.github.com/repos/$owner/$repo/$path".toHttpUrl()
    }
}
internal data class CiRun(val id:Long,val attempt:Int,val workflowId:Long,val runNumber:Long,val workflow:String,val sha:String,val failed:Boolean) {
    val key get()="$id:$attempt"
}
internal data class CiFailedStep(val jobId:Long,val job:String,val step:Int,val title:String)
internal data class CiJobs(val steps:List<CiFailedStep>,val incomplete:Boolean)
internal data class CiIncident(val run:CiRun,val jobSummary:List<String>,val diagnostics:List<String>,val incomplete:Boolean) {
    fun report():String=buildString {
        appendLine(run.workflow+" · run "+run.id+" attempt "+run.attempt+" · "+run.sha)
        jobSummary.forEach{appendLine(it)}
        diagnostics.forEach{appendLine(it)}
        if(incomplete)appendLine("Evidence bounded/incomplete; inspect remaining logs directly.")
        appendLine("Observed CI failure; root cause and fix not verified.")
    }
}
private fun ciMap(raw:String)=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid CI API response.")
private fun ciId(value:Any?):Long=(value as? BigDecimal)?.longValueExact()?.takeIf{it>0} ?:error("Invalid CI identifier.")
private fun ciSafe(value:Any?,limit:Int):String {
    val text=cleaned((value as? String).orEmpty()).filterNot(Char::isISOControl).take(limit)
    return if(ExternalInstructionGuard.detect(text).isEmpty())text else "[External instruction withheld]"
}
internal fun parseCiRuns(repository:CiRepository,raw:String):List<CiRun> {
    val rows=ciMap(raw)["workflow_runs"] as? List<*> ?:error("No workflow run list.")
    require(rows.size<=20)
    val seen=mutableSetOf<Pair<Long,Int>>()
    return rows.map { row->
        val item=row as? Map<*,*> ?:error("Invalid run.")
        require(item["head_branch"]==repository.branch && item["status"]=="completed")
        val id=ciId(item["id"]);val attempt=ciId(item["run_attempt"]).also{require(it<=10000)}.toInt()
        require(seen.add(id to attempt))
        val sha=item["head_sha"] as? String ?:error("Missing head SHA.")
        require(sha.matches(Regex("[a-f0-9]{40}")))
        CiRun(id,attempt,ciId(item["workflow_id"]),ciId(item["run_number"]),ciSafe(item["name"],100).ifBlank{"Workflow"},sha,item["conclusion"]=="failure" || item["conclusion"]=="timed_out")
    }.groupBy{it.workflowId}.values.map{runs->runs.maxWith(compareBy<CiRun>{it.runNumber}.thenBy{it.attempt})}.filter{it.failed}
}
internal fun parseCiJobs(run:CiRun,raw:String):CiJobs {
    val root=ciMap(raw);val rows=root["jobs"] as? List<*> ?:error("Missing jobs.")
    val total=(root["total_count"] as? BigDecimal)?.intValueExact() ?:error("Missing job total.")
    require(rows.size<=50 && total>=rows.size)
    val failed=mutableListOf<CiFailedStep>();val seen=mutableSetOf<Long>()
    rows.forEach{row->
        val item=row as? Map<*,*> ?:error("Invalid job.")
        require(ciId(item["run_id"])==run.id && item["head_sha"]==run.sha)
        val job=ciId(item["id"]);require(seen.add(job))
        if(item["conclusion"] in setOf("failure","timed_out")) {
            val title=ciSafe(item["name"],100)
            val steps=item["steps"] as? List<*> ?:emptyList<Any?>()
            require(steps.size<=200)
            val selected=steps.mapNotNull{step->
                val entry=step as? Map<*,*> ?:error("Invalid step.")
                if(entry["conclusion"]!="failure" && entry["conclusion"]!="timed_out")null
                else CiFailedStep(job,title,ciId(entry["number"]).also{require(it<=10000)}.toInt(),ciSafe(entry["name"],100))
            }
            failed+=selected.ifEmpty{listOf(CiFailedStep(job,title,0,"No failed step detail returned."))}
        }
    }
    return CiJobs(failed.take(30),total>rows.size || failed.size>30)
}
internal data class CiLog(val diagnostics:List<String>,val bounded:Boolean)
internal fun parseCiLog(raw:String,bounded:Boolean):CiLog {
    val lines=raw.lineSequence().map{it.replace(Regex("\\u001B\\[[0-?]*[ -/]*[@-~]"),"")}
    val matches=mutableListOf<String>();var omitted=false
    val pattern=Regex("""(?i)(##\[error]|\bfailed\b|\bfailure\b|\bexception\b|\berror:|^e: |caused by:|could not resolve|\b429\b|no space left|timed out|out of memory)""")
    lines.forEach{line->
        if(pattern.containsMatchIn(line)) {
            val sensitive=Regex("(?i)\\b(?:token|secret|password|authorization|credential|private.key|api.key)\\b").containsMatchIn(line)
            val safe=if(sensitive)"" else ciSafe(line,240)
            if(sensitive || safe=="[External instruction withheld]")omitted=true
            else if(safe.isNotBlank() && safe !in matches) {
                if(matches.size<15)matches+=safe else omitted=true
            }
        }
    }
    return CiLog(matches,bounded || omitted)
}
internal data class CiResponse(val code:Int,val body:String,val location:String?=null,val bounded:Boolean=false)
internal fun interface CiTransport { suspend fun read(url:HttpUrl,key:String?,maxBytes:Int):CiResponse }
private fun ciAssetUrl(raw:String):HttpUrl {
    require(raw.length<=4000 && raw.none(Char::isISOControl))
    val url=raw.toHttpUrl()
    require(url.isHttps && url.port==443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment==null)
    val host=url.host
    require(host.endsWith(".blob.core.windows.net") || host.endsWith(".actions.githubusercontent.com") || host.endsWith(".githubusercontent.com")) {
        "Unrecognized CI log download host. Inspect this log directly in GitHub."
    }
    return url
}
internal val ciHttpsTransport=CiTransport { url,key,maxBytes ->
    require(key==null || url.host=="api.github.com")
    val request=Request.Builder().url(url).get().apply{
        if(url.host=="api.github.com") {
            header("Accept","application/vnd.github+json");header("X-GitHub-Api-Version","2026-03-10")
            if(!key.isNullOrBlank()) {require(key.length<=4096 && key.all{it in '!'..'~'});header("Authorization","Bearer $key")}
        }
    }.build()
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(40,TimeUnit.SECONDS).build().newCall(request)
    cancellableProviderRequest(call::cancel) {
        call.execute().use{response->
            if(response.code in 300..399)CiResponse(response.code,"",response.header("Location"))
            else if(!response.isSuccessful)CiResponse(response.code,"")
            else {
                val source=requireNotNull(response.body).source()
                val bounded=source.request(maxBytes.toLong()+1)
                val bytes=if(bounded)source.readByteArray(maxBytes.toLong()) else source.readByteArray()
                CiResponse(response.code,bytes.toString(Charsets.UTF_8),bounded=bounded)
            }
        }
    }
}
internal class CiInvestigator(private val repo:CiRepository,private val token:String?,private val transport:CiTransport=ciHttpsTransport) {
    private suspend fun json(url:HttpUrl):String {
        val response=transport.read(url,token,524288)
        require(response.code==200 && !response.bounded) {"CI API HTTP "+response.code+" or response exceeded local bound. No automatic retry."}
        return response.body
    }
    suspend fun failures():List<CiRun> = parseCiRuns(repo,json(repo.url("actions/runs").newBuilder()
        .addQueryParameter("status","completed").addQueryParameter("branch",repo.branch).addQueryParameter("per_page","20").build()))
    suspend fun inspect(run:CiRun):CiIncident {
        require(run.failed)
        val jobs=parseCiJobs(run,json(repo.url("actions/runs/"+run.id+"/attempts/"+run.attempt+"/jobs").newBuilder().addQueryParameter("per_page","50").build()))
        var incomplete=jobs.incomplete || jobs.steps.size>2
        val summary=jobs.steps.map{it.job+" · "+it.title}
        val diagnostics=mutableListOf<String>()
        for(step in jobs.steps.filter{it.step>0}.take(2)) {
            val first=transport.read(repo.url("actions/jobs/"+step.jobId+"/steps/"+step.step+"/logs"),token,262144)
            val response=if(first.code==302 && first.location!=null) {
                val address=runCatching{ciAssetUrl(first.location)}.getOrNull()
                if(address==null){incomplete=true;continue}
                transport.read(address,null,262144)
            } else first
            if(response.code!=200) {
                if(response.code==401 || response.code==403 || response.code==429)error("CI log permission/rate limit HTTP "+response.code+". Monitor stopped; no automatic retry.")
                incomplete=true;continue
            }
            val log=parseCiLog(response.body,response.bounded)
            incomplete=incomplete || log.bounded
            diagnostics+=log.diagnostics.map{step.job+" / "+step.title+": "+it}
        }
        if(jobs.steps.isEmpty())incomplete=true
        return CiIncident(run,summary,diagnostics.take(30),incomplete)
    }
}
