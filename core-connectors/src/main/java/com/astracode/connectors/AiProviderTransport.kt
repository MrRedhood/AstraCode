package com.astracode.connectors

import org.json.JSONObject
import java.io.IOException
import java.io.Closeable
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

class AiProviderRequestException(
    message: String,
    val statusCode: Int?,
    val retryable: Boolean,
    cause: Throwable? = null,
    val initialHttpFailure:Boolean=false,
    val retryAfterAt:Long?=null,
    val restrictedFailure:Boolean=false,
) : IOException(message, cause)

class AiProviderProtocolException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** Verified public conversational output that must bypass textual tool/proposal parsing. */
class AiPublicRefusalReply(val publicText:String):IOException("The provider declined the request.")

class AiRequestCancelledException(
    message: String = "The AI request was cancelled.",
    cause: Throwable? = null,
) : IOException(message, cause)

/** Small HTTP transport shared by all provider adapters. */
internal class AiProviderTransport(private val cooldowns:ProviderCooldownStore?=null) {
    private val cancellationRequested = AtomicBoolean(false)
    private val cancellationEpoch=AtomicLong()
    private class ActiveRequest(val call:Call,val lease:Closeable,val epoch:Long){
        val userCancelled=AtomicBoolean(false)
        fun cancel(){userCancelled.set(true);call.cancel()}
    }
    private val activeRequests=ConcurrentHashMap.newKeySet<ActiveRequest>()

    /** Starts a new top-level user operation. */
    fun beginOperation() {
        cancellationRequested.set(false)
    }

    /** Call.cancel closes active sockets, including a reader blocked on peer-held SSE.
     * The worker still owns its response and lease until actual cleanup completes. */
    fun cancelActiveRequests() {
        cancellationRequested.set(true)
        cancellationEpoch.incrementAndGet()
        activeRequests.toList().forEach { request -> runCatching{request.cancel()} }
    }

    fun isCancellationRequested(): Boolean = cancellationRequested.get()

    private fun checkCancelled(request:ActiveRequest?=null){
        if(cancellationRequested.get()||Thread.currentThread().isInterrupted||
            request?.userCancelled?.get()==true||request!=null&&request.epoch!=cancellationEpoch.get())throw AiRequestCancelledException()
    }
    private fun safeRequestError(error:AiProviderRequestException,provider:AiProvider,url:String,key:String):AiProviderRequestException{
        checkCancelled()
        val diagnostic=classifyProviderFailure(provider,null,
            httpStatus=error.statusCode.takeIf{error.initialHttpFailure},
            observedProviderStatus=error.statusCode.takeUnless{error.initialHttpFailure},
            internalMessage=error.message.orEmpty(),retryableOverride=error.retryable)
        return AiProviderRequestException(redactRequestDiagnostic(diagnostic.message,key,url),
            error.statusCode,error.retryable,initialHttpFailure=error.initialHttpFailure,retryAfterAt=error.retryAfterAt,
            restrictedFailure=error.restrictedFailure||diagnostic.restricted)
    }
    private fun diagnosticError(provider:AiProvider,url:String,key:String,message:String,retryable:Boolean=false)=
        AiProviderRequestException(redactRequestDiagnostic(provider.displayName+" "+message,key,url),null,retryable)
    private fun checkAvailable(provider:AiProvider,url:String,key:String){
        checkCancelled()
        try{cooldowns?.requireAvailable(provider)}
        catch(error:AiProviderRequestException){throw safeRequestError(error,provider,url,key)}
    }

    fun getJson(
        url:String,
        apiKey:String,
        provider:AiProvider,
    ):JSONObject{
        checkAvailable(provider,url,apiKey)
        val request=openRequest(url,apiKey,provider,null)
        try{
            return request.call.execute().use{response->
                checkCancelled(request)
                val status=response.code
                if(status !in 200..299)throw initialHttpError(request,response,provider,status)
                val result=parseJson(readResponse(request,response),provider)
                checkCancelled(request)
                result
            }
        }catch(_:AiRequestCancelledException){
            throw AiRequestCancelledException()
        }catch(_:CancellationException){
            checkCancelled(request)
            throw CancellationException("The AI request was cancelled.")
        }catch(error:AiProviderRequestException){
            checkCancelled(request)
            throw safeRequestError(error,provider,url,apiKey)
        }catch(_:AiProviderProtocolException){
            checkCancelled(request)
            throw diagnosticError(provider,url,apiKey,"returned an invalid model catalogue.")
        }catch(_:Exception){
            checkCancelled(request)
            throw diagnosticError(provider,url,apiKey,"network request failed.",true)
        }finally{
            releaseRequest(request)
        }
    }

    fun stream(
        url: String,
        apiKey: String,
        provider: AiProvider,
        body: JSONObject,
        onEvent: (AiStreamEvent) -> Unit,
        pricing: AiModelPricing? = null,
        allowRefusalText:Boolean=false,
    ): AiStreamResult {
        checkAvailable(provider,url,apiKey)
        body.put("stream",true)
        val payload=body.toString().toByteArray(StandardCharsets.UTF_8)
        val request=openRequest(url,apiKey,provider,OneShotJsonBody(payload))
        try{
            return request.call.execute().use{response->
                checkCancelled(request)
                val status=response.code
                if(status !in 200..299)throw initialHttpError(request,response,provider,status)
                // Refusals can be ordinary chat output only, never a tool or
                // JSON-schema plan. Restrict the caller flag to this actual envelope.
                val accumulator=AiStreamAccumulator(provider,retainToolContinuation=body.has("tools"),
                    allowRefusalText=allowRefusalText&&provider==AiProvider.OPENAI&&!body.has("tools")&&!body.has("text"))
                val input=response.body?.byteStream()?.bufferedReader(StandardCharsets.UTF_8)
                    ?:throw AiProviderProtocolException("The AI response had no stream body")
                var readSucceeded=false
                try{
                    try{
                        AiSseReader.read(input,accumulator){event->checkCancelled(request);onEvent(event)}
                        readSucceeded=true
                    }finally{
                        // A verified terminal event is sufficient even if the peer holds its
                        // HTTP body open. Cancel only the call, not the user operation, before
                        // closing the reader. A malformed/aborted stream is discarded too.
                        if(accumulator.terminalFrameReceived||!readSucceeded)request.call.cancel()
                        runCatching{input.close()}
                    }
                }catch(failure:Exception){
                    if(failure is IOException||failure is CancellationException)runCatching{
                        accumulator.observedUsage()?.withPricing(pricing)?.let{onEvent(AiStreamEvent.Usage(it))}
                    }
                    throw failure
                }
                val metered=accumulator.observedUsage()?.withPricing(pricing)
                metered?.let{onEvent(AiStreamEvent.Usage(it))}
                checkCancelled(request)
                val completed=accumulator.completedResult().copy(usage=metered)
                if(completed.toolCalls.isNotEmpty()){
                    val declarations=body.optJSONArray("tools")
                    val allowed=if(declarations==null)emptySet()else (0 until declarations.length()).mapNotNull{index->
                        val item=declarations.optJSONObject(index)?:return@mapNotNull null
                        when(provider){
                            AiProvider.OPENAI,AiProvider.GOOGLE_GEMINI,AiProvider.ANTHROPIC->item.opt("name") as? String
                            else->item.optJSONObject("function")?.opt("name") as? String
                        }
                    }.toSet()
                    if(completed.toolCalls.any{it.name !in allowed})
                        throw AiProviderProtocolException("The provider requested a tool that was not declared for this request")
                }
                checkCancelled(request)
                completed
            }
        }catch(_:AiRequestCancelledException){
            throw AiRequestCancelledException()
        }catch(_:CancellationException){
            checkCancelled(request)
            throw CancellationException("The AI request was cancelled.")
        }catch(error:AiProviderRequestException){
            checkCancelled(request)
            throw safeRequestError(error,provider,url,apiKey)
        }catch(_:AiProviderProtocolException){
            checkCancelled(request)
            throw diagnosticError(provider,url,apiKey,"returned invalid or incomplete streaming data.")
        }catch(_:IOException){
            checkCancelled(request)
            throw diagnosticError(provider,url,apiKey,"streaming request failed.",true)
        }catch(_:Exception){
            checkCancelled(request)
            throw diagnosticError(provider,url,apiKey,"could not process the streaming response.")
        }finally{
            releaseRequest(request)
        }
    }


    /** Preserve explicit endpoint policy before building a request carrying a key.
     * Production adapters use HTTPS. Numeric loopback HTTP is usable only by
     * internal local fixtures; never accept credentials in the URL itself. */
    private fun checkedUrl(url:String):HttpUrl{
        val uri=runCatching{URI(url)}.getOrNull()?:throw AiProviderProtocolException("Invalid provider endpoint")
        val secure=uri.scheme.equals("https",true)
        val localFixture=uri.scheme.equals("http",true)&&AstraOfflineNetwork.literalLoopback(uri.host)
        if((!secure&&!localFixture)||uri.host.isNullOrBlank()||uri.rawUserInfo!=null||uri.rawFragment!=null)
            throw AiProviderProtocolException("Invalid provider endpoint")
        return url.toHttpUrlOrNull()?:throw AiProviderProtocolException("Invalid provider endpoint")
    }

    private fun openRequest(url:String,apiKey:String,provider:AiProvider,body:RequestBody?):ActiveRequest{
        checkCancelled()
        val epoch=cancellationEpoch.get()
        val lease=try{AstraOfflineNetwork.beginExternal()}
        catch(offline:AstraOfflineException){checkCancelled();throw offline}
        catch(_:Exception){checkCancelled();throw diagnosticError(provider,url,apiKey,"could not open its configured connection.")}
        var active:ActiveRequest?=null
        try{
            val builder=Request.Builder().url(checkedUrl(url))
                .header("Accept",if(body==null)"application/json" else "text/event-stream")
            AiProviderAdapters.forProvider(provider).authenticationHeaders(apiKey)
                .forEach{(name,value)->builder.header(name,value)}
            if(body==null)builder.get()else builder.post(body)
            val entry=ActiveRequest(client.newCall(builder.build()),lease,epoch)
            active=entry
            activeRequests.add(entry)
            checkCancelled(entry)
            return entry
        }catch(_:Exception){
            active?.let{activeRequests.remove(it);runCatching{it.call.cancel()}}
            runCatching{lease.close()}
            checkCancelled(active)
            throw diagnosticError(provider,url,apiKey,"could not configure its connection.")
        }
    }

    private fun releaseRequest(request:ActiveRequest){
        activeRequests.remove(request)
        // Responses are closed by their owning worker. Never release the lease from
        // cancelActiveRequests while a socket/read may still be unwinding.
        runCatching{request.lease.close()}
    }

    private fun readResponse(request:ActiveRequest,response:Response):String{
        return response.body?.byteStream()?.bufferedReader(StandardCharsets.UTF_8)?.use{reader->
            val result=StringBuilder()
            val buffer=CharArray(4096)
            var complete=false
            try{
                while(true){
                    checkCancelled(request)
                    val count=reader.read(buffer)
                    if(count<0){complete=true;break}
                    if(result.length+count>MAX_RESPONSE_CHARS)
                        throw AiProviderProtocolException("AI response exceeded size limit")
                    result.append(buffer,0,count)
                }
                result.toString()
            }finally{
                if(!complete)request.call.cancel()
            }
        }.orEmpty()
    }

    /** Explicitly one-shot POST bodies prevent OkHttp's internal follow-up machinery
     * from resending a paid request (e.g. HTTP 503 with Retry-After: 0). */
    private class OneShotJsonBody(private val bytes:ByteArray):RequestBody(){
        override fun contentType():MediaType=JSON
        override fun contentLength():Long=bytes.size.toLong()
        override fun isOneShot()=true
        override fun writeTo(sink:BufferedSink){sink.write(bytes)}
    }

    private fun parseJson(value:String,provider:AiProvider):JSONObject{
        val result=try{JSONObject(value)}
        catch(_:Exception){throw AiProviderProtocolException(provider.displayName+" returned invalid JSON")}
        if(result.has("error")&&!result.isNull("error")){
            val diagnostic=classifyProviderFailure(provider,result)
            throw AiProviderRequestException(diagnostic.message,diagnostic.statusCode,diagnostic.retryable,
                restrictedFailure=diagnostic.restricted)
        }
        return result
    }

    private fun initialHttpError(request:ActiveRequest,response:Response,provider:AiProvider,status:Int):AiProviderRequestException{
        val rawBody=try{readResponse(request,response)}catch(_:Exception){
            checkCancelled(request)
            if(status==429)runCatching{cooldowns?.record(provider,null)}
            // Actual HTTP status is known, but unreadable error details might hide a
            // restriction. Preserve the status without allowing an ambiguous replay.
            return AiProviderRequestException(provider.displayName+" returned HTTP "+status+
                " with unreadable error details.",status,false,initialHttpFailure=true,restrictedFailure=true)
        }
        checkCancelled(request)
        val json=runCatching{JSONObject(rawBody)}.getOrNull()
        val retryable=status in setOf(408,409,425,429)||status in 500..599
        val diagnostic=classifyProviderFailure(provider,json,httpStatus=status,
            internalMessage=if(json==null)rawBody else "",retryableOverride=retryable)
        val now=System.currentTimeMillis()
        val retryAt=if(status==429&&!diagnostic.quota)retryAfterEpochMillis(response.header("Retry-After"),now)else null
        if(status==429)runCatching{cooldowns?.record(provider,retryAt,now)}
        return AiProviderRequestException(diagnostic.message,status,retryable,initialHttpFailure=true,
            retryAfterAt=retryAt,restrictedFailure=diagnostic.restricted)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS=15_000L
        const val READ_TIMEOUT_MS=120_000L
        const val MAX_RESPONSE_CHARS=2*1024*1024
        val JSON="application/json; charset=utf-8".toMediaType()
        val client=OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_MS,TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS,TimeUnit.MILLISECONDS)
            .writeTimeout(READ_TIMEOUT_MS,TimeUnit.MILLISECONDS)
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            // OkHttp otherwise follows up a 503 with Retry-After: 0 even when
            // retryOnConnectionFailure=false. Suppress that hidden replay for GET
            // catalogue probes too. Only the observed 503 status is classified;
            // Retry-After is meaningful for our 429 cooldown handling, untouched here.
            .addNetworkInterceptor{chain->
                val response=chain.proceed(chain.request())
                val retryAfter=response.header("Retry-After")?.trim()
                if(response.code==503&&retryAfter!=null&&retryAfter.isNotEmpty()&&retryAfter.all{it=='0'})
                    response.newBuilder().removeHeader("Retry-After").build()
                else response
            }
            .build()
    }
}
