package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import kotlinx.coroutines.delay

private val renderServiceId=Regex("srv-[A-Za-z0-9_-]{5,100}")
private val renderDeployId=Regex("dep-[A-Za-z0-9_-]{5,100}")
private val renderSha=Regex("[a-f0-9]{40}")
private val renderStates=setOf("created","queued","build_in_progress","update_in_progress","live","deactivated","build_failed","update_failed","canceled","pre_deploy_in_progress","pre_deploy_failed")
private val renderActive=setOf("created","queued","build_in_progress","update_in_progress","pre_deploy_in_progress")
private fun renderMap(raw:String)=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid Render response.")
private fun renderText(value:Any?,max:Int):String {
    val text=cleaned((value as? String).orEmpty()).filterNot(Char::isISOControl).take(max)
    return text.takeIf{ExternalInstructionGuard.detect(it).isEmpty()} ?: "[External instructions omitted]"
}
internal data class RenderServiceInfo(val id:String,val name:String,val repo:String,val branch:String,val type:String,val autoDeploy:String)
internal data class RenderDeployment(val id:String,val commit:String?,val status:String,val created:String) {
    init {require(id.matches(renderDeployId) && (commit==null || commit.matches(renderSha)) && status in renderStates)}
    val ongoing get()=status in renderActive
}
internal data class RenderSnapshot(val service:RenderServiceInfo,val deployments:List<RenderDeployment>) {
    fun live()=deployments.singleOrNull{it.status=="live"}
    fun requireStartable() {require(deployments.none{it.ongoing} && deployments.count{it.status=="live"}<=1 && (live()!=null || deployments.size<10) && service.repo.isNotBlank()) {"An inactive, overlapping or non-Git-backed service requires manual review."}}
}
internal fun parseRenderService(id:String,raw:String):RenderServiceInfo {
    require(id.matches(renderServiceId))
    val obj=renderMap(raw)
    require(obj["id"]==id)
    val type=(obj["type"] as? String).orEmpty()
    require(type in setOf("web_service","private_service","background_worker")){"Select a supported existing backend service."}
    val rawRepo=(obj["repo"] as? String).orEmpty()
    val repo=rawRepo.takeIf{it.length<=500}?.let{runCatching{it.toHttpUrl()}.getOrNull()}
    require(repo!=null && repo.isHttps && repo.username.isEmpty() && repo.password.isEmpty() && repo.query==null && repo.fragment==null)
    val branch=(obj["branch"] as? String).orEmpty()
    require(branch.matches(Regex("[A-Za-z0-9_./-]{1,160}")) && !branch.contains(".."))
    return RenderServiceInfo(id,renderText(obj["name"],100),repo.toString(),branch,type,
        renderText(obj["autoDeployTrigger"] ?: obj["autoDeploy"],40).ifBlank{"unknown"})
}
private fun parseRenderDeployment(obj:Map<*,*>):RenderDeployment {
    val commit=(obj["commit"] as? Map<*,*>)?.get("id") as? String
    val date=(obj["createdAt"] as? String)?.takeIf{it.matches(Regex("[0-9T:.+Z-]{10,40}"))} ?: "unknown"
    return RenderDeployment(obj["id"] as? String ?:error("Deploy ID missing."),commit,obj["status"] as? String ?:error("Deploy status missing."),date)
}
internal fun parseRenderDeployments(raw:String):List<RenderDeployment> {
    val list=ContractJson(raw).parse() as? List<*> ?:error("Invalid deploy list.")
    require(list.size<=10)
    val results=list.map{entry->val item=entry as? Map<*,*> ?:error("Invalid deploy.");parseRenderDeployment(item["deploy"] as? Map<*,*> ?:error("Deploy missing."))}
    require(results.map{it.id}.distinct().size==results.size)
    return results
}
internal fun requireRenderUnchanged(prior:RenderSnapshot,current:RenderSnapshot,target:RenderDeployment?=null) {
    prior.requireStartable();current.requireStartable()
    require(prior.service==current.service && prior.live()==current.live()){"Backend service or live deploy changed; review again."}
    if(target!=null)require(prior.live()!=null && target.status=="deactivated" && target.commit!=null && current.deployments.any{it==target}) {
        "Prior deployment no longer matches a visible deactivated target."
    }
}
internal class RenderRequest(val method:String,val url:HttpUrl,val body:String?=null)
internal fun interface RenderTransport { suspend fun send(request:RenderRequest,token:String):String }
internal val renderHttpsTransport=RenderTransport { call,token->
    require(call.url.host=="api.render.com" && call.url.isHttps && token.length in 1..4096 && token.all{it in '!'..'~'})
    val body=call.body?.toRequestBody("application/json".toMediaType())
    val request=Request.Builder().url(call.url).header("Authorization","Bearer $token").header("Accept","application/json")
        .method(call.method,body).build()
    val operation=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(45,TimeUnit.SECONDS).build().newCall(request)
    cancellableProviderRequest(operation::cancel) {
        operation.execute().use{response->
            require(response.isSuccessful) {"Render API HTTP "+response.code+". No automatic retry; inspect service if request outcome uncertain."}
            val source=requireNotNull(response.body).source();require(!source.request(524289L));source.readUtf8()
        }
    }
}
internal class RenderBackendApi(val serviceId:String,private val token:String,private val transport:RenderTransport=renderHttpsTransport) {
    init {require(serviceId.matches(renderServiceId) && token.isNotBlank())}
    private val base="https://api.render.com/v1/services/$serviceId"
    suspend fun snapshot():RenderSnapshot {
        val service=parseRenderService(serviceId,transport.send(RenderRequest("GET",base.toHttpUrl()),token))
        val url=(base+"/deploys").toHttpUrl().newBuilder().addQueryParameter("limit","10").build()
        return RenderSnapshot(service,parseRenderDeployments(transport.send(RenderRequest("GET",url),token)))
    }
    suspend fun trigger(prior:RenderSnapshot,commit:String):RenderDeployment {
        require(commit.matches(renderSha))
        requireRenderUnchanged(prior,snapshot())
        val body=JSONObject().put("commitId",commit).toString()
        return parseRenderDeployment(renderMap(transport.send(RenderRequest("POST",(base+"/deploys").toHttpUrl(),body),token)))
            .also{require(it.commit==null || it.commit==commit){"Unexpected deployment commit; inspect provider."}}
    }
    suspend fun rollback(prior:RenderSnapshot,target:RenderDeployment):RenderDeployment {
        requireRenderUnchanged(prior,snapshot(),target)
        return parseRenderDeployment(renderMap(transport.send(RenderRequest("POST",(base+"/rollback").toHttpUrl(),JSONObject().put("deployId",target.id).toString()),token)))
            .also{require(it.commit==null || it.commit==target.commit){"Unexpected rollback commit; inspect provider."}}
    }
    suspend fun status(id:String):RenderDeployment {
        require(id.matches(renderDeployId))
        return parseRenderDeployment(renderMap(transport.send(RenderRequest("GET",(base+"/deploys/"+id).toHttpUrl()),token)))
            .also{require(it.id==id)}
    }
}
internal suspend fun awaitRenderDeployment(api:RenderBackendApi,id:String,expected:String,attempts:Int=12,
                                           pause:suspend()->Unit={delay(10000)},observe:suspend (RenderDeployment)->Unit):RenderDeployment {
    require(expected.matches(renderSha) && attempts in 1..12)
    var last:RenderDeployment?=null
    repeat(attempts){index->
        val current=api.status(id);last=current
        observe(current)
        if(current.status=="live") {
            require(current.commit==expected){"Deploy is live but commit identity did not match. Inspect service."}
            return current
        }
        if(!current.ongoing)return current
        if(index+1<attempts)pause()
    }
    return requireNotNull(last)
}
