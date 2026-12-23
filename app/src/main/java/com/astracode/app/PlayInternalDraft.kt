package com.astracode.app

import java.io.File
import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject

private fun playMap(raw:String):Map<*,*> = ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid Play API response.")
internal fun playCanonical(value:Any?):String=when(value) {
    null->"null"
    is String->JSONObject.quote(value)
    is BigDecimal->value.stripTrailingZeros().toPlainString()
    is Boolean->value.toString()
    is Map<*,*>->value.entries.map{(k,v)->(k as? String ?:error("Invalid key")) to v}.sortedBy{it.first}
        .joinToString(",",prefix="{",postfix="}"){(k,v)->JSONObject.quote(k)+":"+playCanonical(v)}
    is List<*>->value.joinToString(",",prefix="[",postfix="]"){playCanonical(it)}
    else->error("Unsupported JSON value.")
}
private fun playEditId(id:String)=id.also{require(it.matches(Regex("[A-Za-z0-9_-]{1,128}")))}
private fun playPackage(name:String)=name.also{checkedPackage(it);require(it.length<=150)}
internal data class PlayEdit(val id:String,val expiry:String) {
    init {playEditId(id);require(expiry.matches(Regex("[0-9]{1,20}")))}
}
internal fun parsePlayEdit(raw:String):PlayEdit {
    val m=playMap(raw)
    return PlayEdit(m["id"] as? String ?:error("Edit ID missing."),m["expiryTimeSeconds"] as? String ?:error("Edit expiry missing."))
}
internal data class PlayBundle(val version:Long,val sha256:String) {
    init {require(version in 1..2100000000L && sha256.matches(Regex("[a-f0-9]{64}")))}
}
internal fun parsePlayBundle(raw:String):PlayBundle {
    val map=playMap(raw)
    val version=(map["versionCode"] as? BigDecimal)?.longValueExact() ?:error("Bundle version missing.")
    return PlayBundle(version,(map["sha256"] as? String ?:error("Bundle checksum missing.")).lowercase(java.util.Locale.ROOT))
}
internal data class PlayTrack(val releases:List<Map<*,*>>) {
    fun canonical()=playCanonical(mapOf("track" to "internal","releases" to releases))
    fun draft(version:Long,name:String):String {
        require(version in 1..2100000000L && name.length in 1..50 && cleaned(name)==name && name.none(Char::isISOControl))
        require(releases.all{it["status"]=="completed"}) {"Internal track already has a draft, staged or halted release. Review in Play Console; no track overwritten."}
        require(releases.none { (it["versionCodes"] as? List<*>)?.contains(version.toString())==true })
        return playCanonical(mapOf("track" to "internal","releases" to releases+mapOf("versionCodes" to listOf(version.toString()),"status" to "draft","name" to name))).also{require(it.length<=12000)}
    }
    fun containsExactDraft(prior:PlayTrack,version:Long):Boolean {
        val draft=releases.filter{it["status"]=="draft"}
        return draft.size==1 && draft.single()["versionCodes"]==listOf(version.toString()) &&
            releases.filter{it["status"]!="draft"}.map(::playCanonical).sorted()==prior.releases.map(::playCanonical).sorted()
    }
}
internal fun parsePlayTrack(raw:String):PlayTrack {
    require(raw.length<=20000)
    val map=playMap(raw)
    require(map["track"]=="internal" && map.keys.all{it=="track" || it=="releases"})
    val rows=if(map.containsKey("releases"))map["releases"] as? List<*> ?:error("Malformed release list.") else emptyList<Any?>()
    require(rows.size<=10)
    return PlayTrack(rows.map { value ->
        val release=value as? Map<*,*> ?:error("Invalid track release.")
        require(release["status"] in setOf("draft","completed","inProgress","halted"))
        val versions=release["versionCodes"] as? List<*> ?:error("Missing track version codes.")
        require(versions.size in 1..100 && versions.all{it is String && it.matches(Regex("[0-9]{1,10}"))})
        release
    }).also{require(it.canonical().length<=12000) { "Track review exceeds local bound." }}
}
internal class PlayRequest(val method:String,val url:HttpUrl,val json:String?=null,val artifact:File?=null)
internal fun interface PlayTransport { suspend fun request(call:PlayRequest,token:String):String }
internal val playHttpsTransport=PlayTransport { call,token->
    require(call.url.host=="androidpublisher.googleapis.com" && call.url.isHttps && token.length in 1..4096 && token.all{it in '!'..'~'})
    val body=if(call.artifact!=null)call.artifact.asRequestBody("application/octet-stream".toMediaType())
        else if(call.method in setOf("POST","PUT"))(call.json ?: "").toRequestBody("application/json".toMediaType()) else null
    val request=Request.Builder().url(call.url).header("Authorization","Bearer $token").header("Accept","application/json").method(call.method,body).build()
    val operation=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .readTimeout(180,TimeUnit.SECONDS).writeTimeout(180,TimeUnit.SECONDS).callTimeout(200,TimeUnit.SECONDS).build().newCall(request)
    cancellableProviderRequest(operation::cancel) {
        operation.execute().use{response->
            require(response.isSuccessful) {"Play API HTTP "+response.code+". No automatic retry; verify edit state in Play Console if uncertain."}
            val source=response.body?.source()
            if(source==null)"" else {require(!source.request(524289L));source.readUtf8()}
        }
    }
}
internal class PlayInternalDraftApi(private val packageName:String,private val token:String,private val transport:PlayTransport=playHttpsTransport) {
    init {playPackage(packageName);require(token.isNotBlank())}
    private val root="https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$packageName/edits"
    private fun edit(id:String)=root+"/"+playEditId(id)
    suspend fun create():PlayEdit=parsePlayEdit(transport.request(PlayRequest("POST",root.toHttpUrl(),"{}"),token))
    suspend fun track(id:String):PlayTrack=parsePlayTrack(transport.request(PlayRequest("GET",(edit(id)+"/tracks/internal").toHttpUrl()),token))
    suspend fun upload(id:String,file:File):PlayBundle {
        require(file.extension=="aab" && file.isFile && file.length() in 1..(150L*1024*1024))
        val url=("https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$packageName/edits/"+playEditId(id)+"/bundles").toHttpUrl()
            .newBuilder().addQueryParameter("uploadType","media").build()
        return parsePlayBundle(transport.request(PlayRequest("POST",url,artifact=file),token))
    }
    suspend fun stage(id:String,prior:PlayTrack,version:Long,name:String):PlayTrack {
        val exact=prior.draft(version,name)
        require(track(id).canonical()==prior.canonical()) {"Track changed. No update sent."}
        val updated=parsePlayTrack(transport.request(PlayRequest("PUT",(edit(id)+"/tracks/internal").toHttpUrl(),exact),token))
        require(updated.containsExactDraft(prior,version) && updated.releases.single{it["status"]=="draft"}["name"]==name) {"Play returned unexpected draft state. Do not commit."}
        return updated
    }
    suspend fun validate(id:String) {
        require(playMap(transport.request(PlayRequest("POST",(edit(id)+":validate").toHttpUrl()),token))["id"]==id)
    }
    suspend fun commitDraft(id:String,expected:PlayTrack,version:Long):String {
        require(expected.releases.count{it["status"]=="draft" && it["versionCodes"]==listOf(version.toString())}==1 &&
            expected.releases.all{it["status"] in setOf("completed","draft")} && expected.releases.count{it["status"]=="draft"}==1)
        require(track(id).canonical()==expected.canonical()) {"Draft track changed; no commit."}
        validate(id)
        val url=(edit(id)+":commit").toHttpUrl().newBuilder().addQueryParameter("changesNotSentForReview","true")
            .addQueryParameter("changesInReviewBehavior","ERROR_IF_IN_REVIEW").build()
        val response=playMap(transport.request(PlayRequest("POST",url),token))
        require(response["id"]==id)
        return id
    }
    suspend fun abandon(id:String) { transport.request(PlayRequest("DELETE",edit(id).toHttpUrl()),token) }
}
