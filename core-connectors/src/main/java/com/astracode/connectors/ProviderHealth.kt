package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CancellationException

/** A diagnostic sends one fixed, tiny, isolated request. It never includes a user's task or workspace. */
const val AI_PROVIDER_HEALTH_PROMPT="Reply only OK."
const val AI_PROVIDER_HEALTH_OUTPUT_CAP=64
enum class AiProviderHealthOutcome(val description:String){
    COMPLETED("Text stream completed"),
    AUTHORIZATION("Credential or account permissions rejected"),
    RATE_OR_QUOTA("Provider rate limit, quota or cooldown"),
    REQUEST_REJECTED("Model or bounded diagnostic request rejected"),
    PROVIDER_UNAVAILABLE("Provider reported unavailable"),
    NETWORK("Network transport did not complete"),
    PROTOCOL("No verified completed text stream"),
    OFFLINE("AstraOffline blocked this request"),
    CANCELLED("Diagnostic cancelled"),
    CONFIGURATION("Route or credential configuration unavailable")
}
data class AiProviderHealthObservation(
    val provider:AiProvider,val modelId:String,val observedAtEpochMillis:Long,val outcome:AiProviderHealthOutcome,
    val elapsedMillis:Long,val firstTextMillis:Long?,val usage:AiTokenUsage?,val statusCode:Int?=null
){
    init{
        require(safeProviderModelId(modelId)&&observedAtEpochMillis>0&&elapsedMillis>=0)
        require(firstTextMillis==null||firstTextMillis in 0..elapsedMillis)
        require(statusCode==null||statusCode in 100..599)
    }
    val succeeded get()=outcome==AiProviderHealthOutcome.COMPLETED
}
internal fun providerHealthProbeRequest(provider:AiProvider,model:String):JSONObject{
    require(safeProviderModelId(model))
    val body=JSONObject().put("model",model)
    val messages=JSONArray().put(JSONObject().put("role","user").put("content",AI_PROVIDER_HEALTH_PROMPT))
    return when(provider){
        AiProvider.OPENAI -> body.put("input",messages).put("store",false).put("max_output_tokens",AI_PROVIDER_HEALTH_OUTPUT_CAP)
        AiProvider.GOOGLE_GEMINI -> body.put("input",AI_PROVIDER_HEALTH_PROMPT).put("store",false)
            .put("generation_config",JSONObject().put("max_output_tokens",AI_PROVIDER_HEALTH_OUTPUT_CAP))
        AiProvider.ANTHROPIC -> body.put("messages",messages).put("max_tokens",AI_PROVIDER_HEALTH_OUTPUT_CAP)
        AiProvider.OPENROUTER -> body.put("messages",messages).put("max_tokens",AI_PROVIDER_HEALTH_OUTPUT_CAP)
            .put("provider",JSONObject().put("allow_fallbacks",false)).put("stream_options",JSONObject().put("include_usage",true))
        else -> body.put("messages",messages).put(provider.chatTokenLimitField,AI_PROVIDER_HEALTH_OUTPUT_CAP)
    }
}
private fun tidyHealthUsage(usage:AiTokenUsage?):AiTokenUsage?{
    if(usage==null)return null
    fun token(value:Long?)=value?.takeIf{it in 0..1_000_000_000L}
    val input=token(usage.inputTokens)
    val cached=token(usage.cachedInputTokens)?.takeIf{input==null||it<=input}
    val safe=AiTokenUsage(input,token(usage.outputTokens),token(usage.totalTokens),cached,
        usage.estimatedCostUsd?.takeIf{input!=null&&token(usage.outputTokens)!=null&&cached!=null&&it.isFinite()&&it in 0.0..1e9})
    return safe.takeIf{it.inputTokens!=null||it.outputTokens!=null||it.totalTokens!=null||it.cachedInputTokens!=null}
}
private fun healthFailure(error:Exception):Pair<AiProviderHealthOutcome,Int?>{
    if(error is AstraOfflineException)return AiProviderHealthOutcome.OFFLINE to null
    if(error is AiRequestCancelledException)return AiProviderHealthOutcome.CANCELLED to null
    if(error is AiProviderProtocolException)return AiProviderHealthOutcome.PROTOCOL to null
    if(error is AiProviderRequestException){
        val code=error.statusCode?.takeIf{it in 100..599}
        val kind=when(code){
            401,403->AiProviderHealthOutcome.AUTHORIZATION
            429->AiProviderHealthOutcome.RATE_OR_QUOTA
            400,404,405,413,415,422->AiProviderHealthOutcome.REQUEST_REJECTED
            408,500,501,502,503,504,529->AiProviderHealthOutcome.PROVIDER_UNAVAILABLE
            else->if(error.retryable)AiProviderHealthOutcome.NETWORK else AiProviderHealthOutcome.PROTOCOL
        }
        return kind to code
    }
    return AiProviderHealthOutcome.CONFIGURATION to null
}
/** Injectable execution and clock make completion, first real delta, and failures testable without paid provider traffic. */
internal fun observeProviderHealth(
    provider:AiProvider,model:String,wallTime:Long=System.currentTimeMillis(),nanoTime:()->Long=System::nanoTime,
    execute:(JSONObject,(AiStreamEvent)->Unit)->AiStreamResult
):AiProviderHealthObservation{
    require(safeProviderModelId(model))
    val start=nanoTime()
    fun elapsed()=((nanoTime()-start)/1_000_000).coerceAtLeast(0L)
    var timeToText:Long?=null
    var metered:AiTokenUsage?=null
    var status:Int?=null
    val outcome=try{
        val result=execute(providerHealthProbeRequest(provider,model)){event->
            when(event){
                is AiStreamEvent.TextDelta->if(event.text.isNotBlank()&&timeToText==null)timeToText=elapsed()
                is AiStreamEvent.Usage->metered=tidyHealthUsage(event.usage)
                else->Unit
            }
        }
        metered=tidyHealthUsage(result.usage)?:metered
        if(result.finalPayload==null||result.text.isBlank()||result.toolCalls.isNotEmpty()||
            result.finalPayload.optString("status") in setOf("failed","cancelled","incomplete","requires_action"))AiProviderHealthOutcome.PROTOCOL
        else AiProviderHealthOutcome.COMPLETED
    }catch(cancel:CancellationException){throw cancel}
    catch(error:Exception){val failure=healthFailure(error);status=failure.second;failure.first}
    val duration=elapsed()
    return AiProviderHealthObservation(provider,model,wallTime,outcome,duration,timeToText?.coerceAtMost(duration),metered,status)
}
internal fun encodeProviderHealth(value:AiProviderHealthObservation):JSONObject=JSONObject()
    .put("model",value.modelId).put("at",value.observedAtEpochMillis).put("outcome",value.outcome.name)
    .put("elapsed",value.elapsedMillis).put("first",value.firstTextMillis?:JSONObject.NULL).put("status",value.statusCode?:JSONObject.NULL).apply{
        tidyHealthUsage(value.usage)?.let{put("usage",JSONObject().put("input",it.inputTokens?:JSONObject.NULL)
            .put("output",it.outputTokens?:JSONObject.NULL).put("total",it.totalTokens?:JSONObject.NULL)
            .put("cached",it.cachedInputTokens?:JSONObject.NULL).put("estimate",it.estimatedCostUsd?:JSONObject.NULL))}
    }
internal fun decodeProviderHealth(provider:AiProvider,value:JSONObject):AiProviderHealthObservation{
    fun JSONObject.number(name:String):Long?=if(has(name)&&!isNull(name))getLong(name)else null
    val usage=value.optJSONObject("usage")?.let{row->tidyHealthUsage(AiTokenUsage(row.number("input"),row.number("output"),row.number("total"),
        row.number("cached"),if(row.has("estimate")&&!row.isNull("estimate"))row.getDouble("estimate")else null))}
    return AiProviderHealthObservation(provider,value.getString("model"),value.getLong("at"),AiProviderHealthOutcome.valueOf(value.getString("outcome")),
        value.getLong("elapsed"),value.number("first"),usage,value.number("status")?.toInt())
}
