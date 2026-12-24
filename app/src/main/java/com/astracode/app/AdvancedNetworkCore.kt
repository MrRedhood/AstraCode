package com.astracode.app

import com.astracode.connectors.AstraOfflineNetwork
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** This station never accepts DNS names, public destinations, proxies, redirects or unreviewed targets. */
internal data class AdvancedNetTarget(val scheme:String,val host:String,val port:Int,val path:String){
    val loopback get()=host=="127.0.0.1"
    init{
        require(scheme in setOf("http","https","ws"))
        val parts=host.split('.')
        require(parts.size==4&&parts.all{p->p.matches(Regex("0|[1-9][0-9]{0,2}"))&&p.toInt()<=255}){"Enter a numeric IPv4 loopback or private LAN address."}
        val octets=parts.map(String::toInt)
        require(loopback||octets[0]==10||(octets[0]==172&&octets[1] in 16..31)||(octets[0]==192&&octets[1]==168)){"Public, link-local, other loopback and non-private addresses are unavailable."}
        require(port in 1..65535)
        require(path.startsWith("/")&&!path.startsWith("//")&&path.length in 1..1300&&path.none{it.isISOControl()||it in "\\# "}){"Enter an exact relative URL-encoded path."}
        require(path.substringBefore('?').split('/').none{it=="."||it==".."||it.contains("%2e",true)}){"Ambiguous path segments are unsupported."}
    }
    val url get()=(if(scheme=="ws")"http" else scheme).let{(it+"://"+host+":"+port+path).toHttpUrl().toString()}.let{if(scheme=="ws")it.replaceFirst("http://","ws://")else it}
    fun address()=InetAddress.getByAddress(host.split('.').map{it.toInt().toByte()}.toByteArray())
    fun begin()=if(loopback)null else AstraOfflineNetwork.beginExternal()
}
internal data class AdvancedNetRequest(val target:AdvancedNetTarget,val method:String,val body:String="",val media:String="application/json",val accept:String="*/*"){
    init{
        require(target.scheme!="ws"&&method in setOf("GET","HEAD","POST","PUT","PATCH","DELETE"))
        require(body.toByteArray().size<=16384&&(method in setOf("POST","PUT","PATCH")||body.isEmpty()))
        require(media in setOf("application/json","text/plain")&&accept in setOf("*/*","application/json","text/plain"))
    }
}
internal data class AdvancedNetResponse(val status:Int,val elapsedMillis:Long,val bytes:ByteArray,val headers:Map<String,String>){
    fun text():String?=runCatching{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()}.getOrNull()
    val digest get()=contentId(bytes)
    val preview get()=if(headers["Content-Encoding"].orEmpty().ifBlank{"identity"}!="identity")"[Encoded payload]" else text()?.let{cleaned(it).take(16000)}?:"[Binary payload]"
}
private val advancedLocalHttp=OkHttpClient.Builder().proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES)
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .connectTimeout(4,TimeUnit.SECONDS).readTimeout(4,TimeUnit.SECONDS).writeTimeout(4,TimeUnit.SECONDS)
    .callTimeout(9,TimeUnit.SECONDS).build()

internal fun advancedHttp(request:AdvancedNetRequest):AdvancedNetResponse{
    require(request.target.loopback||request.target.scheme=="https"){"Android cleartext requests are limited to loopback; use trusted HTTPS for private LAN."}
    val lease=request.target.begin()
    val started=System.nanoTime()
    try{
        val builder=Request.Builder().url(request.target.url).header("Accept",request.accept).header("Accept-Encoding","identity")
        val payload=if(request.method in setOf("POST","PUT","PATCH"))request.body.toRequestBody(request.media.toMediaType())else null
        advancedLocalHttp.newCall(builder.method(request.method,payload).build()).execute().use{reply->
            val body=reply.body
            require(body==null||body.contentLength()<=65536){"Response exceeds 64 KiB."}
            val out=ByteArrayOutputStream()
            body?.byteStream()?.use{input->
                val buffer=ByteArray(4096)
                while(true){
                    val count=input.read(buffer);if(count<0)break
                    require(out.size()+count<=65536){"Response exceeds 64 KiB."}
                    out.write(buffer,0,count)
                }
            }
            val headers=listOf("Content-Type","Content-Length","Content-Encoding","Cache-Control","Allow").mapNotNull{key->
                reply.header(key)?.let{key to cleaned(it).take(300)}
            }.toMap()
            return AdvancedNetResponse(reply.code,(System.nanoTime()-started)/1_000_000L,out.toByteArray(),headers)
        }
    }finally{lease?.close()}
}

internal data class AdvancedSocketFrame(val direction:String,val kind:String,val bytes:Int,val preview:String)
private fun advancedReadBytes(input:InputStream,size:Int,guard:()->Unit={}):ByteArray{
    require(size in 0..65536)
    val bytes=ByteArray(size);var offset=0
    while(offset<size){guard();val count=input.read(bytes,offset,size-offset);if(count<0)throw EOFException();offset+=count}
    return bytes
}
private fun advancedReadLine(input:InputStream,guard:()->Unit={}):String{
    val out=ByteArrayOutputStream()
    while(out.size()<4096){guard();val b=input.read();if(b<0)throw EOFException()
        if(b==13){guard();require(input.read()==10){"Invalid HTTP handshake line."};return out.toString("US-ASCII")}
        require(b in 32..126||b==9){"Invalid HTTP handshake header."};out.write(b)
    }
    error("Handshake line exceeded limit.")
}
private fun advancedWsWrite(output:BufferedOutputStream,opcode:Int,body:ByteArray){
    require(body.size<=16384)
    output.write(0x80 or opcode)
    if(body.size<126)output.write(0x80 or body.size)else{
        output.write(0x80 or 126);output.write(body.size shr 8);output.write(body.size and 255)
    }
    val mask=ByteArray(4).also{SecureRandom().nextBytes(it)}
    output.write(mask)
    output.write(ByteArray(body.size){i->(body[i].toInt() xor mask[i%4].toInt()).toByte()})
    output.flush()
}
/** Short explicit ws test session. No fragments, extensions, proxies, redirects or oversized frames. */
internal fun advancedWebSocket(target:AdvancedNetTarget,message:String):List<AdvancedSocketFrame>{
    require(target.scheme=="ws"&&target.loopback&&message.toByteArray().size<=16384){"Classic cleartext WebSocket inspection is limited to loopback."}
    val lease=target.begin()
    try{return Socket(Proxy.NO_PROXY).use{socket->
        socket.connect(InetSocketAddress(target.address(),target.port),3000)
        socket.soTimeout=3000
        val input=BufferedInputStream(socket.getInputStream());val output=BufferedOutputStream(socket.getOutputStream())
        val nonce=Base64.getEncoder().encodeToString(ByteArray(16).also{SecureRandom().nextBytes(it)})
        val relative=target.url.substringAfter("://").substringAfter('/',"").let{"/"+it}
        output.write(("GET "+relative+" HTTP/1.1\r\nHost: "+target.host+":"+target.port+"\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: "+nonce+"\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(Charsets.US_ASCII))
        output.flush()
        val headers=linkedMapOf<String,String>()
        val deadline=System.nanoTime()+5_000_000_000L
        fun boundedTimeout(){
            val remaining=(deadline-System.nanoTime())/1_000_000
            if(remaining<=0)throw SocketTimeoutException("Observation window ended.")
            socket.soTimeout=remaining.coerceIn(1,1500).toInt()
        }
        require(advancedReadLine(input,::boundedTimeout).matches(Regex("HTTP/1\\.[01] 101(?: .*)?"))){"Upgrade not accepted."}
        var ended=false
        repeat(32){
            if(!ended){boundedTimeout();val line=advancedReadLine(input,::boundedTimeout);if(line.isEmpty())ended=true else{
                val key=line.substringBefore(':').trim().lowercase()
                require(':' in line&&key !in headers);headers[key]=line.substringAfter(':').trim()
            }}
        }
        require(ended&&headers["upgrade"].equals("websocket",true)&&headers["connection"]?.split(',')?.any{it.trim().equals("upgrade",true)}==true)
        val accept=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((nonce+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)))
        require(headers["sec-websocket-accept"]==accept&&headers["sec-websocket-extensions"]==null&&headers["sec-websocket-protocol"]==null){"Unsupported or invalid WebSocket handshake."}
        val frames=mutableListOf<AdvancedSocketFrame>()
        if(message.isNotEmpty()){val bytes=message.toByteArray();advancedWsWrite(output,1,bytes);frames+=AdvancedSocketFrame("Sent","Text",bytes.size,cleaned(message))}
        var incoming=0
        try{
            repeat(8){
                boundedTimeout()
                val first=input.read();if(first<0)return@repeat
                boundedTimeout();val second=input.read();require(second>=0)
                val opcode=first and 15
                require(first and 0xf0==0x80&&second and 0x80==0&&opcode in setOf(1,2,8,9,10)){"Unsupported WebSocket frame."}
                var length=second and 127
                if(length==126){val ext=advancedReadBytes(input,2,::boundedTimeout);length=((ext[0].toInt() and 255) shl 8) or (ext[1].toInt() and 255)}
                else require(length!=127){"Large WebSocket frame rejected."}
                require(length<=16384&&incoming+length<=65536&&(opcode<8||length<=125)){"WebSocket frame limit exceeded."}
                boundedTimeout();val bytes=advancedReadBytes(input,length,::boundedTimeout);incoming+=length
                val kind=when(opcode){1->"Text";2->"Binary";8->"Close";9->"Ping";else->"Pong"}
                val preview=if(opcode==1)cleaned(Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()).take(4096)else ""
                frames+=AdvancedSocketFrame("Received",kind,length,preview)
                if(opcode==9)advancedWsWrite(output,10,bytes)
                if(opcode==8){advancedWsWrite(output,8,bytes);return@use frames}
            }
        }catch(_:SocketTimeoutException){/* bounded observation window, not a connection success claim */}
        runCatching{advancedWsWrite(output,8,byteArrayOf(3,(-24).toByte()))}
        frames
    }}finally{lease?.close()}
}

internal data class AdvancedSavedRequest(val name:String,val request:AdvancedNetRequest,val expectedStatus:Int?=null,val expectedDigest:String?=null){
    init{
        require(name.matches(Regex("[A-Za-z0-9 _.-]{1,60}"))&&cleaned(name)==name){"Use a non-sensitive template name."}
        require(cleaned(request.target.url)==request.target.url&&'?' !in request.target.path&&
            !request.target.path.contains("/session/")&&!Regex("[a-fA-F0-9]{24,}").containsMatchIn(request.target.path)){
            "Collection templates cannot contain query strings, session paths or probable tokens."
        }
        require(request.body.length<=4000&&cleaned(request.body)==request.body)
        require(!Regex("(?i)password|secret|token|authorization|api[-_]?key|cookie").containsMatchIn(request.body)){"Remove credentials from the reusable template."}
        require((expectedStatus==null)==(expectedDigest==null))
        require(expectedStatus==null||expectedStatus in 100..599)
        require(expectedDigest==null||expectedDigest.matches(Regex("[a-f0-9]{64}")))
    }
    fun encode():String=JSONObject().put("name",name).put("scheme",request.target.scheme).put("host",request.target.host)
        .put("port",request.target.port).put("route",request.target.path).put("method",request.method)
        .put("body",request.body).put("media",request.media).put("accept",request.accept)
        .put("expectedStatus",expectedStatus?:-1).put("expectedDigest",expectedDigest.orEmpty()).toString()
    fun matches(response:AdvancedNetResponse)=expectedStatus==response.status&&expectedDigest==response.digest
    companion object{
        fun decode(raw:String):AdvancedSavedRequest{
            require(raw.length<=12000)
            val value=JSONObject(raw)
            val target=AdvancedNetTarget(value.getString("scheme"),value.getString("host"),value.getInt("port"),value.getString("route"))
            val request=AdvancedNetRequest(target,value.getString("method"),value.getString("body"),value.getString("media"),value.getString("accept"))
            return AdvancedSavedRequest(value.getString("name"),request,value.getInt("expectedStatus").takeIf{it!=-1},value.getString("expectedDigest").ifBlank{null})
        }
    }
}

internal fun advancedOpenApi(title:String,method:String,path:String,status:Int,schema:String):String{
    require(title.length in 1..100&&cleaned(title)==title)
    require(method in setOf("GET","POST","PUT","PATCH","DELETE")&&path.startsWith("/")&&!path.startsWith("//")&&path.length<=500&&path.none{it.isISOControl()||it in "\\?#{} "})
    require(schema.length<=16000&&cleaned(schema)==schema&&status in 100..599)
    val response=JSONObject().put("description","Expected local response").put("content",JSONObject().put("application/json",JSONObject().put("schema",JSONObject(schema))))
    val op=JSONObject().put("responses",JSONObject().put(status.toString(),response))
    val document=JSONObject().put("openapi","3.0.3").put("info",JSONObject().put("title",title).put("version","1.0.0"))
        .put("paths",JSONObject().put(path,JSONObject().put(method.lowercase(),op))).toString(2)
    ApiResponseContract(document,method,path,status)
    return document
}
internal fun advancedGraphQlTypes(response:AdvancedNetResponse):List<String>{
    require(response.status in 200..299)
    val root=JSONObject(requireNotNull(response.text()))
    require(root.optJSONArray("errors")?.length() in listOf(null,0)){"Schema introspection was not accepted."}
    val types=root.getJSONObject("data").getJSONObject("__schema").getJSONArray("types")
    require(types.length()<=300)
    return (0 until types.length()).map{index->
        val type=types.getJSONObject(index)
        val name=type.getString("name");val kind=type.getString("kind")
        require(name.matches(Regex("[_A-Za-z][_A-Za-z0-9]{0,99}"))&&kind in setOf("SCALAR","OBJECT","INTERFACE","UNION","ENUM","INPUT_OBJECT","LIST","NON_NULL"))
        "$kind · $name"
    }
}
internal const val ADVANCED_GRAPH_QUERY="query AstraSchema { __schema { types { name kind } } }"

internal data class AdvancedManagedPort(val label:String,val port:Int)
internal object AdvancedManagedPorts{
    private data class Lease(val item:AdvancedManagedPort,val alive:()->Boolean)
    private val entries=linkedMapOf<String,Lease>()
    @Synchronized fun register(id:String,label:String,port:Int,alive:()->Boolean){
        require(id.isNotBlank()&&port in 1..65535)
        entries[id]=Lease(AdvancedManagedPort(label,port),alive)
    }
    @Synchronized fun unregister(id:String){entries.remove(id)}
    @Synchronized fun snapshot():List<AdvancedManagedPort>{
        entries.entries.removeAll{!it.value.alive()}
        return entries.values.map{it.item}.distinct().sortedBy{it.port}
    }
}
internal fun advancedExactPortCheck(target:AdvancedNetTarget):Boolean{
    val lease=target.begin()
    return try{runCatching{Socket(Proxy.NO_PROXY).use{it.connect(InetSocketAddress(target.address(),target.port),1200)};true}.getOrDefault(false)}
    finally{lease?.close()}
}
