package com.astracode.connectors

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** Provider text is inspected only for a bounded, fixed diagnostic category.
 * No response message, endpoint, key, prompt, raw error body or cause escapes. */
internal data class ProviderFailureDiagnostic(
    val message:String,val statusCode:Int?,val retryable:Boolean,val restricted:Boolean,val quota:Boolean
)
internal fun classifyProviderFailure(provider:AiProvider,json:JSONObject?,httpStatus:Int?=null,observedProviderStatus:Int?=null,
    internalMessage:String="",retryableOverride:Boolean?=null):ProviderFailureDiagnostic{
    val error=json?.optJSONObject("error")
    val hints=listOf(error?.optString("type").orEmpty(),error?.optString("code").orEmpty(),
        error?.optJSONObject("metadata")?.optString("error_type").orEmpty(),json?.optString("type").orEmpty(),
        json?.optString("code").orEmpty()).map{it.take(512).lowercase(Locale.ROOT)}
    val messageParts=listOf(error?.optString("message").orEmpty(),json?.optString("message").orEmpty(),
        (json?.opt("error") as? String).orEmpty(),json?.optString("detail").orEmpty(),internalMessage)
    val opaque=messageParts.any{it.length>65536}
    val rawMessage=messageParts.joinToString("\n"){it.take(65536)}
    fun signal(vararg terms:String)=terms.any{term->hints.any{it.contains(term,true)}||rawMessage.contains(term,true)}
    val quota=signal("quota","billing","payment","credit balance","insufficient credit","spend_limit","usage limit")||
        httpStatus==429&&hints.any{it.contains("insufficient")}
    val rate=signal("rate_limit","rate limit","rate-limit")
    val auth=signal("authentication","authorization","forbidden","invalid_api_key","permission_denied","permission_error","unauthorized")
    val policy=signal("policy","safety","content_filter","content filter")
    val restricted=quota||rate||auth||policy||opaque
    val explicit=listOf(error?.opt("status"),error?.opt("status_code"),error?.opt("code"),
        json?.opt("status"),json?.opt("status_code"),json?.opt("code"))
        .mapNotNull{it?.toString()?.toIntOrNull()?.takeIf{code->code in 100..599}}.firstOrNull()
    val status=httpStatus?:observedProviderStatus?:explicit?:when{
        hints.any{it in setOf("authentication_error","invalid_api_key","unauthorized","invalid_authentication")}->401
        hints.any{it in setOf("permission_error","permission_denied","forbidden","content_policy_violation")}->403
        quota||rate->429
        hints.any{it in setOf("invalid_request","invalid_request_error","invalid_prompt")}->400
        hints.any{it in setOf("not_found","not_found_error")}->404
        hints.any{it.contains("overloaded")}->529
        hints.any{it.contains("gateway_timeout")}->504
        hints.any{it.contains("timeout")}->408
        hints.any{it in setOf("server_error","api_error","internal_server_error","internal_error")}->500
        hints.any{it in setOf("service_unavailable","temporarily_unavailable")}->503
        else->null
    }
    val unsupportedTools=!restricted&&status==400&&signal("tool","function")&&
        signal("unsupported","not supported","does not support")
    val summary=when{
        opaque->"reported an oversized opaque error; request not replayed"
        quota->"reported a quota or billing restriction"
        rate||status==429->"reported a rate limit"
        auth||status in setOf(401,403)&&!policy->"rejected authentication or authorization"
        policy->"reported a policy or safety restriction"
        unsupportedTools->"reported that the requested tool or function capability is not supported"
        status==404->"could not find the requested model or resource"
        status in setOf(400,405,413,415,422)->"rejected the request"
        status in setOf(408,504)->"reported a timeout"
        status!=null&&status in 500..599->"reported a service failure"
        signal("returned status incomplete","incomplete response")->"reported an incomplete response"
        signal("returned status cancelled","cancelled response")->"reported a cancelled response"
        else->"reported a request failure"
    }
    val retryable=retryableOverride?:(!quota&&(status in setOf(408,409,425,429)||status!=null&&status in 500..599))
    val statusText=if(httpStatus!=null)" (HTTP $httpStatus)" else if(status!=null)" (provider code $status)" else ""
    return ProviderFailureDiagnostic(provider.displayName+" "+summary+statusText+".",status,retryable,
        restricted||status in setOf(401,403,429),quota)
}

/** Defense in depth: even fixed diagnostic phrases must not reproduce an exact
 * unusually formatted credential or proprietary endpoint chosen by a user. */
internal fun redactRequestDiagnostic(message:String,apiKey:String,url:String):String{
    val identifiers=linkedSetOf(apiKey,url)
    runCatching{URI(url)}.getOrNull()?.let{endpoint->
        endpoint.rawAuthority?.let{identifiers+=it}
        endpoint.host?.let{identifiers+=it}
        endpoint.rawPath?.takeIf{it.length>=4}?.let{identifiers+=it}
        endpoint.rawQuery?.takeIf{it.length>=4}?.let{identifiers+=it}
    }
    var result=message
    for(value in identifiers.filter{it.isNotBlank()}.sortedByDescending{it.length}){
        result=result.replace(value,"[REDACTED]")
    }
    result=AiSecretRedactor.redact(result).content.take(500)
    // A chosen key might literally equal a redaction placeholder. Remove exact
    // remnants rather than allowing the placeholder to accidentally reproduce it.
    for(value in identifiers.filter{it.isNotBlank()}.sortedByDescending{it.length}){
        while(value in result)result=result.replace(value,"")
    }
    return result
}
