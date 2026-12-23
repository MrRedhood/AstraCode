package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray

internal data class McpNoticeFilter(val tools:Boolean=false,val prompts:Boolean=false,val resources:Boolean=false,val uris:Set<String> = emptySet()){
    init{
        require(uris.size<=8 && uris.all{it.length in 1..1200 && it.none(Char::isISOControl) && cleaned(it)==it})
    }
    val any get()=tools||prompts||resources||uris.isNotEmpty()
    fun encode()=JSONObject().apply{
        if(tools)put("toolsListChanged",true)
        if(prompts)put("promptsListChanged",true)
        if(resources)put("resourcesListChanged",true)
        if(uris.isNotEmpty())put("resourceSubscriptions",JSONArray(uris.sorted()))
    }
    fun contains(other:McpNoticeFilter)=(!other.tools||tools)&&(!other.prompts||prompts)&&(!other.resources||resources)&&uris.containsAll(other.uris)
    companion object{
        fun decode(obj:JSONObject):McpNoticeFilter{
            require(obj.keys().asSequence().all{it in setOf("toolsListChanged","promptsListChanged","resourcesListChanged","resourceSubscriptions")})
            fun flag(name:String)=if(obj.has(name))obj.get(name) as? Boolean ?:error("Invalid subscription acknowledgment.") else false
            val array=if(obj.has("resourceSubscriptions"))obj.getJSONArray("resourceSubscriptions") else JSONArray()
            require(array.length()<=8)
            val values=(0 until array.length()).map{array.get(it) as? String ?:error("Invalid subscription URI.")}
            require(values.distinct().size==values.size)
            return McpNoticeFilter(flag("toolsListChanged"),flag("promptsListChanged"),flag("resourcesListChanged"),values.toSet())
        }
    }
}
internal data class McpSubscriptionNotice(val method:String,val uri:String?=null)
internal data class McpSubscriptionReceipt(val granted:McpNoticeFilter,val notice:McpSubscriptionNotice?,val graceful:Boolean,val clientStopped:Boolean)
internal class McpSubscriptionParser(private val id:String,private val requested:McpNoticeFilter){
    private var granted:McpNoticeFilter?=null
    private var count=0
    fun message(raw:String):McpSubscriptionReceipt?{
        require(++count<=128 && raw.toByteArray().size<=524288 && ContractJson(raw).parse() is Map<*,*>)
        val row=JSONObject(raw)
        require(row.optString("jsonrpc")=="2.0")
        if(row.has("method")){
            require(!row.has("id")){"Unexpected server request on subscription."}
            val method=row.getString("method")
            val params=row.getJSONObject("params")
            require(params.getJSONObject("_meta").get("io.modelcontextprotocol/subscriptionId")==id){"Mismatched subscription notification."}
            if(granted==null){
                require(method=="notifications/subscriptions/acknowledged")
                val ack=McpNoticeFilter.decode(params.getJSONObject("notifications"))
                require(requested.contains(ack))
                granted=ack
                if(!ack.any)return McpSubscriptionReceipt(ack,null,false,true)
                return null
            }
            val active=requireNotNull(granted)
            val notice=when(method){
                "notifications/tools/list_changed"->{require(active.tools);McpSubscriptionNotice(method)}
                "notifications/prompts/list_changed"->{require(active.prompts);McpSubscriptionNotice(method)}
                "notifications/resources/list_changed"->{require(active.resources);McpSubscriptionNotice(method)}
                "notifications/resources/updated"->{val uri=params.getString("uri");require(uri in active.uris);McpSubscriptionNotice(method,uri)}
                else->error("Unrequested subscription notification.")
            }
            return McpSubscriptionReceipt(active,notice,false,true)
        }
        require(granted!=null && row.get("id")==id && row.has("result") && !row.has("error"))
        val result=row.getJSONObject("result")
        require(result.getString("resultType")=="complete" && result.getJSONObject("_meta").get("io.modelcontextprotocol/subscriptionId")==id)
        return McpSubscriptionReceipt(requireNotNull(granted),null,true,false)
    }
}
internal fun parseMcpSubscriptionSse(lines:Sequence<String>,id:String,requested:McpNoticeFilter):McpSubscriptionReceipt{
    val parser=McpSubscriptionParser(id,requested)
    var bytes=0L
    val data=mutableListOf<String>()
    for(line in lines){
        bytes+=line.toByteArray().size+1
        require(bytes<=524288)
        if(line.isEmpty()){
            if(data.isEmpty())continue
            val result=parser.message(data.joinToString("\n"));data.clear()
            if(result!=null)return result
        }else if(line.startsWith("data:"))data+=line.removePrefix("data:").removePrefix(" ")
    }
    error("Subscription ended without a verified event or graceful closure. Refresh the catalog before use.")
}
internal fun interface McpSubscriptionTransport{suspend fun listen(wire:McpWireRequest,filter:McpNoticeFilter):McpSubscriptionReceipt}
internal val httpsMcpSubscriptionTransport=McpSubscriptionTransport{wire,filter->
    val builder=Request.Builder().url(wire.endpoint)
    wire.headers.forEach{(key,value)->builder.header(key,value)}
    builder.post(requireNotNull(wire.payload).toRequestBody("application/json".toMediaType()))
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(40,TimeUnit.SECONDS).build().newCall(builder.build())
    cancellableProviderRequest(call::cancel){
        call.execute().use{response->
            require(response.isSuccessful){"Subscription HTTP "+response.code}
            val body=requireNotNull(response.body);val type=body.contentType()
            require(type!=null && type.type=="text" && type.subtype=="event-stream"){"Expected an SSE notification stream."}
            val input=body.source()
            parseMcpSubscriptionSse(sequence{
                while(!input.exhausted()){
                    val end=input.indexOf('\n'.code.toByte(),0,65537);require(end>=0)
                    val bytes=input.readByteArray(end);input.skip(1)
                    val line=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString().trimEnd('\r')
                    yield(line)
                }
            },requireNotNull(wire.id),filter)
        }
    }
}
internal data class McpCompletionResult(val values:List<String>,val total:Int?,val hasMore:Boolean)
internal fun parseMcpCompletion(result:JSONObject):McpCompletionResult{
    val completion=result.getJSONObject("completion")
    val values=completion.getJSONArray("values")
    require(values.length()<=100)
    val safe=(0 until values.length()).map{
        val value=values.get(it) as? String ?:error("Completion must be text.")
        require(value.length<=500 && value.none(Char::isISOControl) && cleaned(value)==value && ExternalInstructionGuard.detect(value).isEmpty())
        value
    }
    val total=if(completion.has("total"))completion.getInt("total").also{require(it>=safe.size)} else null
    val more=if(completion.has("hasMore"))completion.get("hasMore") as? Boolean ?:error("Invalid completion status.") else false
    return McpCompletionResult(safe,total,more)
}
internal data class McpTemplate(val uriTemplate:String,val title:String,val variables:Set<String>){
    fun expand(values:Map<String,String>):String{
        require(values.keys==variables && values.values.all{it.length<=500 && cleaned(it)==it && it.none(Char::isISOControl)})
        val expanded=Regex("\\{([A-Za-z_][A-Za-z0-9_.-]{0,63})\\}").replace(uriTemplate){
            java.net.URLEncoder.encode(values.getValue(it.groupValues[1]),"UTF-8").replace("+","%20")
        }
        require(expanded.length<=1200 && cleaned(expanded)==expanded)
        return expanded
    }
}
internal fun parseMcpTemplate(row:JSONObject):McpTemplate{
    val template=row.getString("uriTemplate")
    require(template.length in 1..1200 && template.none(Char::isISOControl) && cleaned(template)==template)
    val simple=Regex("\\{([A-Za-z_][A-Za-z0-9_.-]{0,63})\\}")
    val vars=simple.findAll(template).map{it.groupValues[1]}.toSet()
    require(vars.size in 1..12 && simple.replace(template,"value").none{it=='{'||it=='}'})
    val title=cleaned(row.optString("name",template)).filterNot(Char::isISOControl).take(100)
    require(ExternalInstructionGuard.detect(title).isEmpty())
    return McpTemplate(template,title,vars)
}
