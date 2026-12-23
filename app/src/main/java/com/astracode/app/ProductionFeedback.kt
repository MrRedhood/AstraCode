package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal enum class ProductionIssueCategory(val wire:String) { CRASH("error"),FEEDBACK("feedback") }
internal data class ProductionScope(val host:String,val organization:String,val project:String,val environment:String) {
    init {
        require(host in setOf("sentry.io","us.sentry.io","de.sentry.io"))
        require(organization.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,99}")))
        require(project.matches(Regex("[0-9]{1,20}")) && project.any{it!='0'})
        require(environment.matches(Regex("[A-Za-z0-9_.-]{1,80}")))
    }
    val label get()="$host / $organization / project $project / $environment"
    fun issues(category:ProductionIssueCategory):HttpUrl =
        "https://$host/api/0/organizations/$organization/issues/".toHttpUrl().newBuilder()
            .addQueryParameter("project",project).addQueryParameter("environment",environment)
            .addQueryParameter("statsPeriod","14d").addQueryParameter("query","is:unresolved issue.category:"+category.wire)
            .addQueryParameter("sort","date").addQueryParameter("limit","20").build()
    fun event(id:String):HttpUrl {
        require(id.matches(Regex("[0-9]{1,20}")))
        return "https://$host/api/0/organizations/$organization/issues/$id/events/latest/".toHttpUrl().newBuilder()
            .addQueryParameter("environment",environment).addQueryParameter("statsPeriod","14d")
            .addQueryParameter("collapse","adjacentEvents").build()
    }
}
internal data class ProductionIssue(val id:String,val shortId:String,val category:ProductionIssueCategory,val count:String,
                                    val lastSeen:String,val exceptionType:String) {
    fun summary()=shortId+" · "+(if(category==ProductionIssueCategory.CRASH)exceptionType.ifBlank{"Production error"} else "Production feedback")+
        " · reported count "+count+" · last seen "+lastSeen
    fun externalKey(scope:ProductionScope)=contentId((scope.host+"\u0000"+scope.organization+"\u0000"+scope.project+"\u0000"+id).toByteArray())
}
internal data class ProductionFrame(val file:String,val function:String,val line:Int?)
internal data class ProductionCrash(val issueId:String,val eventId:String,val exceptionTypes:List<String>,val frames:List<ProductionFrame>) {
    fun summary()=buildString{
        appendLine("Event "+eventId+" · exception types: "+exceptionTypes.joinToString().ifBlank{"not reported"})
        frames.forEach{appendLine(it.file+(it.line?.let{n->":$n"}?:"")+" · "+it.function)}
        if(frames.isEmpty())appendLine("No safe in-app frame identifiers returned.")
        appendLine("Observed production crash evidence. Root cause and repair are not verified.")
    }
}
private fun productionId(value:Any?):String {
    val text=when(value){is String->value;is BigDecimal->value.toPlainString();else->""}
    require(text.matches(Regex("[0-9]{1,20}")) && text.any{it!='0'})
    return text
}
private fun productionSymbol(value:Any?,max:Int=120):String {
    val text=(value as? String).orEmpty()
    return text.takeIf{it.length in 1..max && it.matches(Regex("[A-Za-z0-9_.$<>:-]+")) &&
        cleaned(it)==it && ExternalInstructionGuard.detect(it).isEmpty()} ?: ""
}
internal fun parseProductionIssues(scope:ProductionScope,category:ProductionIssueCategory,raw:String):List<ProductionIssue> {
    val rows=ContractJson(raw).parse() as? List<*> ?:error("Invalid Sentry issue list.")
    require(rows.size<=20)
    val seen=mutableSetOf<String>()
    return rows.mapNotNull{row->
        val issue=row as? Map<*,*> ?:error("Invalid issue entry.")
        val project=issue["project"] as? Map<*,*> ?:error("Issue project missing.")
        require(productionId(project["id"])==scope.project) {"Response contained a different project."}
        if(issue["issueCategory"]!=category.wire || issue["status"]!="unresolved")return@mapNotNull null
        val id=productionId(issue["id"]);require(seen.add(id))
        val short=productionSymbol(issue["shortId"],80).ifBlank{"Issue-$id"}
        val count=(issue["count"] as? String)?.takeIf{it.matches(Regex("[0-9]{1,18}"))} ?: "unknown"
        val last=(issue["lastSeen"] as? String)?.takeIf{it.matches(Regex("[0-9T:.+Z-]{10,40}"))} ?: "unknown"
        val metadata=issue["metadata"] as? Map<*,*>
        ProductionIssue(id,short,category,count,last,if(category==ProductionIssueCategory.CRASH)productionSymbol(metadata?.get("type")) else "")
    }
}
internal fun parseProductionCrash(scope:ProductionScope,issue:ProductionIssue,raw:String):ProductionCrash {
    require(issue.category==ProductionIssueCategory.CRASH)
    val event=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid Sentry event.")
    require(productionId(event["projectID"])==scope.project && productionId(event["groupID"])==issue.id && event["type"]=="error")
    val id=event["eventID"] as? String ?:error("Event ID missing.")
    require(id.matches(Regex("[a-f0-9]{32}")))
    val tags=event["tags"] as? List<*> ?:emptyList<Any?>()
    val environments=tags.mapNotNull{entry->(entry as? Map<*,*>)?.takeIf{it["key"]=="environment"}?.get("value")}
    require(environments.size==1 && environments.single()==scope.environment) {"Event environment could not be verified."}
    val types=mutableSetOf<String>();val frames=mutableListOf<ProductionFrame>()
    val entries=event["entries"] as? List<*> ?:emptyList<Any?>()
    entries.forEach entryLoop@ { item->
        val entry=item as? Map<*,*> ?:return@entryLoop
        if(entry["type"]!="exception")return@entryLoop
        val data=entry["data"] as? Map<*,*> ?:return@entryLoop
        val values=data["values"] as? List<*> ?:emptyList<Any?>()
        values.take(10).forEach exceptionLoop@ { value->
            val exception=value as? Map<*,*> ?:return@exceptionLoop
            productionSymbol(exception["type"]).takeIf{it.isNotBlank()}?.let(types::add)
            val stack=exception["stacktrace"] as? Map<*,*>
            val rows=stack?.get("frames") as? List<*> ?:emptyList<Any?>()
            rows.takeLast(100).asReversed().forEach frameLoop@ { frame->
                val f=frame as? Map<*,*> ?:return@frameLoop
                if(f["inApp"]==true && frames.size<25) {
                    val file=productionSymbol((f["filename"] as? String).orEmpty().substringAfterLast('/').substringAfterLast('\\'))
                    val function=productionSymbol(f["function"])
                    val line=((f["lineNo"] ?: f["lineno"]) as? BigDecimal)?.let{runCatching{it.intValueExact()}.getOrNull()}?.takeIf{it in 1..10000000}
                    if(file.isNotBlank() && function.isNotBlank())frames+=ProductionFrame(file,function,line)
                }
            }
        }
    }
    return ProductionCrash(issue.id,id,types.toList(),frames.distinct())
}
internal fun interface ProductionTransport { suspend fun get(url:HttpUrl,token:String):String }
internal val productionHttpsTransport=ProductionTransport{url,token->
    require(url.host in setOf("sentry.io","us.sentry.io","de.sentry.io") && token.length in 1..4096 && token.all{it in '!'..'~'})
    val request=Request.Builder().url(url).get().header("Accept","application/json").header("Authorization","Bearer $token").build()
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).callTimeout(40,TimeUnit.SECONDS)
        .build().newCall(request)
    cancellableProviderRequest(call::cancel) {
        call.execute().use{response->
            require(response.isSuccessful) {"Sentry HTTP "+response.code+". Check scope/region; no automatic retries."}
            val source=requireNotNull(response.body).source()
            require(!source.request(524289L)) {"Production response exceeds 512 KiB bound; no data retained."}
            source.readUtf8()
        }
    }
}
internal class ProductionReader(private val scope:ProductionScope,private val token:String,private val transport:ProductionTransport=productionHttpsTransport) {
    suspend fun issues(category:ProductionIssueCategory)=parseProductionIssues(scope,category,transport.get(scope.issues(category),token))
    suspend fun crash(issue:ProductionIssue)=parseProductionCrash(scope,issue,transport.get(scope.event(issue.id),token))
}
internal fun productionTaskBody(scope:ProductionScope,issue:ProductionIssue,crash:ProductionCrash?,note:String):String {
    require(crash==null || issue.category==ProductionIssueCategory.CRASH && crash.issueId==issue.id)
    require(note.length<=1000 && cleaned(note)==note && ExternalInstructionGuard.detect(note).isEmpty())
    return "Production follow-up · "+scope.label+"\nIssue "+issue.id+" · "+issue.summary()+"\n"+
        (crash?.summary()?.plus("\n") ?: "")+
        (if(note.isNotBlank())"Developer note: "+note+"\n" else "")+
        "Inspect the authorized issue in Sentry for details. Reproduce on local source, add regression coverage and verify a fix; this is not yet a verified repair."
}
