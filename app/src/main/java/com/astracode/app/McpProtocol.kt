package com.astracode.app

import java.util.UUID
import java.util.Base64
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray

internal enum class McpProtocol(val version:String) { MODERN("2026-07-28"), LEGACY("2025-11-25") }
private const val MCP_MAX_BYTES=524288

internal fun mcpEndpoint(raw:String):HttpUrl {
    require(raw.length<=1200 && raw==cleaned(raw))
    val endpoint=raw.toHttpUrl()
    require(endpoint.isHttps && endpoint.port==443 && endpoint.username.isEmpty() && endpoint.password.isEmpty() &&
        endpoint.query==null && endpoint.fragment==null) { "Use a public HTTPS MCP endpoint without URL credentials, query or fragment." }
    if(':' in endpoint.host || endpoint.host.all{it.isDigit() || it=='.'})
        require(publicAddress(java.net.InetAddress.getByName(endpoint.host))) { "Private MCP addresses are not enabled for this transport." }
    return endpoint
}
internal fun mcpHeaderValue(value:String):String {
    require(value.length<=4096)
    val sentinel=value.startsWith("=?base64?") && value.endsWith("?=")
    if(!sentinel && value==value.trim() && value.all{it in ' '..'~' || it=='\t'})return value
    return "=?base64?"+Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))+"?="
}
internal class McpWireRequest(val endpoint:HttpUrl,val headers:Map<String,String>,val payload:String?,val id:String?,val method:String="POST")
internal class McpWireResponse(val status:Int,val sessionId:String?,val message:JSONObject?)
internal fun interface McpWireTransport { suspend fun send(request:McpWireRequest):McpWireResponse }

private fun strictMcpObject(raw:String):JSONObject {
    require(raw.length<=MCP_MAX_BYTES && ContractJson(raw).parse() is Map<*,*>) { "Malformed MCP JSON message." }
    return JSONObject(raw)
}
internal fun mcpSseResult(lines:Sequence<String>,id:String):JSONObject {
    var bytes=0L;var events=0
    val data=mutableListOf<String>()
    for(line in lines) {
        bytes+=line.toByteArray().size+1L;require(bytes<=MCP_MAX_BYTES)
        if(line.isEmpty()) {
            if(data.isEmpty())continue
            require(++events<=128)
            val obj=strictMcpObject(data.joinToString("\n"));data.clear()
            require(obj.optString("jsonrpc")=="2.0")
            if(obj.has("method")) {
                require(!obj.has("id")) { "Server requests for additional client capabilities are not enabled." }
                continue // no server instructions executed
            }
            require(obj.optString("id")==id) { "MCP response ID mismatch." }
            return obj
        }
        if(line.startsWith("data:"))data+=line.removePrefix("data:").removePrefix(" ")
    }
    error("MCP stream ended before a matching result.")
}
private fun decodeMcpUtf8(bytes:ByteArray)=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()

internal val httpsMcpTransport=McpWireTransport { wire ->
    val builder=Request.Builder().url(wire.endpoint)
    wire.headers.forEach{(key,value)->builder.header(key,value)}
    if(wire.method=="DELETE")builder.delete()
    else builder.post(requireNotNull(wire.payload).toRequestBody("application/json".toMediaType()))
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(45,TimeUnit.SECONDS).build().newCall(builder.build())
    cancellableProviderRequest(call::cancel) {
        call.execute().use { response ->
            val session=response.header("Mcp-Session-Id")
            if(!response.isSuccessful || wire.id==null)McpWireResponse(response.code,session,null)
            else {
                val body=requireNotNull(response.body)
                val type=body.contentType()
                val source=body.source()
                val message=when {
                    type!=null && type.type=="application" && type.subtype=="json" -> {
                        require(!source.request(MCP_MAX_BYTES.toLong()+1)) { "MCP response exceeds the local limit." }
                        strictMcpObject(decodeMcpUtf8(source.readByteArray()))
                    }
                    type!=null && type.type=="text" && type.subtype=="event-stream" -> mcpSseResult(sequence {
                        while(!source.exhausted()) {
                            val end=source.indexOf('\n'.code.toByte(),0,65537)
                            require(end>=0) { "Oversized or incomplete MCP stream line." }
                            val line=decodeMcpUtf8(source.readByteArray(end)).trimEnd('\r')
                            source.skip(1);yield(line)
                        }
                    },requireNotNull(wire.id))
                    else->error("Unsupported MCP response media type.")
                }
                McpWireResponse(response.code,session,message)
            }
        }
    }
}

internal class McpConnection private constructor(
    val endpoint:HttpUrl,val protocol:McpProtocol,private val bearer:String,private val transport:McpWireTransport,private val localLabel:String?=null
) {
    private val lock=Mutex()
    private val roundIdentity=UUID.randomUUID().toString()
    private var activeRound:McpRoundRequest?=null
    private var negotiated=protocol.version
    private var sessionId:String?=null
    var capabilities:Set<String> = emptySet()
        private set
    val version get()=negotiated
    val hasBearer get()=bearer.isNotBlank()
    val local get()=localLabel!=null
    val destinationLabel get()=localLabel ?:endpoint.toString()

    private fun headers(method:String,params:JSONObject,custom:Map<String,String>):Map<String,String> = buildMap {
        put("Accept","application/json, text/event-stream")
        put("MCP-Protocol-Version",negotiated)
        if(bearer.isNotBlank())put("Authorization","Bearer $bearer")
        if(protocol==McpProtocol.MODERN) {
            put("Mcp-Method",method)
            if(method in setOf("tools/call","prompts/get","resources/read"))
                put("Mcp-Name",mcpHeaderValue(params.getString(if(method=="resources/read")"uri" else "name")))
            require(custom.keys.all { it.startsWith("Mcp-Param-") })
            putAll(custom)
        } else sessionId?.let{put("Mcp-Session-Id",it)}
    }
    private fun payload(method:String,params:JSONObject,id:String?):String {
        val values=JSONObject(params.toString())
        if(protocol==McpProtocol.MODERN)values.put("_meta",JSONObject()
            .put("io.modelcontextprotocol/protocolVersion",negotiated)
            .put("io.modelcontextprotocol/clientInfo",JSONObject().put("name","AstraCode").put("version","1.0"))
            .put("io.modelcontextprotocol/clientCapabilities",JSONObject().put("elicitation",JSONObject().put("form",JSONObject()))))
        return JSONObject().put("jsonrpc","2.0").put("method",method).put("params",values)
            .apply{id?.let{put("id",it)}}.toString()
    }
    private suspend fun rpc(method:String,params:JSONObject=JSONObject(),custom:Map<String,String> = emptyMap(),originalParams:String=params.toString(),roundNumber:Int=1):JSONObject=lock.withLock {
        val id=UUID.randomUUID().toString()
        val response=transport.send(McpWireRequest(endpoint,headers(method,params,custom),payload(method,params,id),id))
        require(response.status in 200..299) { "MCP request failed with HTTP ${response.status}; no automatic retry." }
        if(method=="initialize" && protocol==McpProtocol.LEGACY)response.sessionId?.let{
            require(it.length in 1..256 && it.all{ch->ch in '!'..'~'})
            sessionId=it
        }
        val message=requireNotNull(response.message) { "MCP returned no response." }
        require(message.optString("jsonrpc")=="2.0" && message.optString("id")==id && !message.has("method"))
        require(message.has("result") xor message.has("error"))
        if(message.has("error"))error("MCP server returned JSON-RPC error "+message.getJSONObject("error").optInt("code"))
        val result=message.getJSONObject("result")
        val resultType=result.optString("resultType",if(protocol==McpProtocol.LEGACY)"complete" else "")
        if(resultType=="input_required" && protocol==McpProtocol.MODERN){
            val pending=parseMcpRound(roundIdentity,method,originalParams,custom,result,roundNumber)
            synchronized(this){activeRound=pending}
            throw McpInputRequired(pending)
        }
        require(resultType=="complete") { "MCP result incomplete or unsupported; no automatic fulfillment." }
        result
    }
    private suspend fun initialize() {
        val result=if(protocol==McpProtocol.MODERN) {
            rpc("server/discover").also {
                val versions=it.getJSONArray("supportedVersions")
                require((0 until versions.length()).any{index->versions.getString(index)==protocol.version}) { "Selected MCP revision is not supported." }
            }
        } else {
            rpc("initialize",JSONObject().put("protocolVersion",negotiated)
                .put("clientInfo",JSONObject().put("name","AstraCode").put("version","1.0")).put("capabilities",JSONObject()))
                .also {
                    negotiated=it.getString("protocolVersion")
                    require(negotiated in setOf("2025-11-25","2025-06-18","2025-03-26")) { "Unsupported MCP handshake revision." }
                    val params=JSONObject()
                    val notification=transport.send(McpWireRequest(endpoint,headers("notifications/initialized",params,emptyMap()),
                        payload("notifications/initialized",params,null),null))
                    require(notification.status==202) { "MCP initialization not acknowledged." }
                }
        }
        val caps=result.getJSONObject("capabilities")
        capabilities=setOf("tools","resources","prompts","completions").filter{caps.optJSONObject(it)!=null}.toSet()
    }
    suspend fun list(method:String,key:String):List<JSONObject> {
        require(method in setOf("tools/list","resources/list","resources/templates/list","prompts/list"))
        require(method.substringBefore('/') in capabilities)
        val found=mutableListOf<JSONObject>()
        var cursor:String?=null
        val seen=hashSetOf<String>()
        repeat(4) {
            val params=JSONObject().apply{cursor?.let{put("cursor",it)}}
            val result=rpc(method,params)
            val rows=result.getJSONArray(key)
            require(found.size+rows.length()<=100) { "MCP listing exceeds the local enumeration limit." }
            for(i in 0 until rows.length())found+=rows.getJSONObject(i)
            cursor=if(result.has("nextCursor"))(result.get("nextCursor") as? String ?:error("Invalid MCP page cursor.")) else null
            if(cursor==null)return found
            require(cursor!!.length<=512 && cursor!!.none(Char::isISOControl) && seen.add(cursor!!)) { "Invalid or repeated MCP page cursor." }
        }
        error("MCP listing exceeds the bounded page limit. No complete discovery claimed.")
    }
    suspend fun callTool(tool:McpToolDefinition,args:String):McpTextResult {
        val compiled=tool.compile(args,protocol==McpProtocol.MODERN)
        val result=rpc("tools/call",JSONObject().put("name",tool.name).put("arguments",JSONObject(args)),compiled)
        return mcpToolTextResult(tool,result)
    }
    suspend fun readResource(uri:String):String {
        require("resources" in capabilities && uri.length in 1..1200 && uri.none(Char::isISOControl) && cleaned(uri)==uri)
        val result=rpc("resources/read",JSONObject().put("uri",uri))
        return mcpReferenceText(result.getJSONArray("contents"))
    }
    suspend fun getPrompt(name:String,args:String):String {
        require("prompts" in capabilities && name.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
        require(args.length<=6000 && cleaned(args)==args)
        val parsed=ContractJson(args).parse() as? Map<*,*> ?:error("Prompt arguments require a JSON object.")
        require(parsed.values.all{it is String})
        val result=rpc("prompts/get",JSONObject().put("name",name).put("arguments",JSONObject(args)))
        val messages=result.getJSONArray("messages");require(messages.length()<=100)
        val content=JSONArray()
        for(i in 0 until messages.length())content.put(messages.getJSONObject(i).getJSONObject("content"))
        return mcpReferenceText(content)
    }
    suspend fun listen(filter:McpNoticeFilter,subscriptionTransport:McpSubscriptionTransport=httpsMcpSubscriptionTransport):McpSubscriptionReceipt=lock.withLock{
        require(protocol==McpProtocol.MODERN && filter.any)
        val id=UUID.randomUUID().toString()
        val method="subscriptions/listen"
        val params=JSONObject().put("notifications",filter.encode())
        val wire=McpWireRequest(endpoint,headers(method,params,emptyMap()),payload(method,params,id),id)
        if(transport is LocalMcpStdioTransport)transport.listen(wire,filter) else subscriptionTransport.listen(wire,filter)
    }
    suspend fun complete(refType:String,refValue:String,argument:String,prefix:String,context:Map<String,String>):McpCompletionResult{
        require("completions" in capabilities && refType in setOf("ref/prompt","ref/resource") && refValue.length in 1..1200 && cleaned(refValue)==refValue)
        val key=Regex("[A-Za-z_][A-Za-z0-9_.-]{0,63}")
        require(argument.matches(key) && prefix.length<=500 && cleaned(prefix)==prefix && prefix.none(Char::isISOControl))
        require(context.size<=20 && context.all{(k,v)->k.matches(key)&&v.length<=500&&cleaned(v)==v&&v.none(Char::isISOControl)})
        val params=JSONObject().put("ref",JSONObject().put("type",refType).put(if(refType=="ref/prompt")"name" else "uri",refValue))
            .put("argument",JSONObject().put("name",argument).put("value",prefix))
        if(context.isNotEmpty())params.put("context",JSONObject().put("arguments",JSONObject(context)))
        return parseMcpCompletion(rpc("completion/complete",params))
    }
    suspend fun continueRound(round:McpRoundRequest,answers:Map<String,Pair<String,String>>):JSONObject{
        require(protocol==McpProtocol.MODERN && round.connectionId==roundIdentity && round.number in 1..3)
        val responses=round.responses(answers)
        synchronized(this){require(activeRound===round){"MCP input continuation no longer current."};activeRound=null}
        val params=JSONObject(round.originalParams)
        if(round.forms.isNotEmpty())params.put("inputResponses",responses)
        round.requestState?.let{params.put("requestState",it)}
        return rpc(round.method,params,round.custom,round.originalParams,round.number+1)
    }
    fun discardRound(round:McpRoundRequest){synchronized(this){if(activeRound===round)activeRound=null}}
    suspend fun closeSession():Unit=lock.withLock {
        synchronized(this){activeRound=null}
        if(transport is java.io.Closeable){transport.close();return@withLock}
        if(protocol==McpProtocol.LEGACY && sessionId!=null){
            try{transport.send(McpWireRequest(endpoint,headers("disconnect",JSONObject(),emptyMap()),null,null,"DELETE"))}
            finally{sessionId=null}
        }
        Unit
    }
    companion object {
        suspend fun connectLocal(label:String,transport:LocalMcpStdioTransport,protocol:McpProtocol=McpProtocol.LEGACY):McpConnection{
            require(label.length in 1..500 && cleaned(label)==label)
            val client=McpConnection("https://astra-local.invalid/mcp".toHttpUrl(),protocol,"",transport,label)
            try{client.initialize();return client}catch(error:Throwable){transport.close();throw error}
        }
        suspend fun connect(raw:String,protocol:McpProtocol,bearer:String="",transport:McpWireTransport=httpsMcpTransport):McpConnection {
            require(bearer.length<=4096 && bearer.all{it in '!'..'~'}) { "Use explicit session-only bearer text." }
            val connection=McpConnection(mcpEndpoint(raw),protocol,bearer,transport)
            connection.initialize()
            return connection
        }
    }
}
