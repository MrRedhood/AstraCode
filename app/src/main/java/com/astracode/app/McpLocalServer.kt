package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.math.BigDecimal
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject
import org.json.JSONArray

internal data class McpLocalReply(val status:Int,val body:String="")
private val localMcpVersions=setOf("2025-11-25","2025-06-18","2025-03-26")
private const val localModern="2026-07-28"

internal class McpLocalProtocol(private val sources:Map<String,String>) {
    init {
        require(sources.size in 1..8 && sources.keys.all{it.length in 1..240 && cleaned(it)==it} &&
            sources.values.all{it.length<=32000 && cleaned(it)==it})
        sources.keys.forEach{WorkspaceSafety.validatePath(it);require(!WorkspaceSafety.isReservedPath(it))}
    }
    private var legacyVersion:String?=null
    private var legacyReady=false
    private fun response(id:Any?,result:JSONObject,modern:Boolean):McpLocalReply {
        if(modern)result.put("resultType","complete")
        return McpLocalReply(200,JSONObject().put("jsonrpc","2.0").put("id",id ?:JSONObject.NULL).put("result",result).toString())
    }
    private fun rpcError(id:Any?,code:Int,message:String)=McpLocalReply(200,JSONObject().put("jsonrpc","2.0").put("id",id ?:JSONObject.NULL)
        .put("error",JSONObject().put("code",code).put("message",message)).toString())
    private fun info()=JSONObject().put("name","AstraCode local source snapshot").put("version","1.0")
    private fun capabilities()=JSONObject().put("tools",JSONObject())
    private fun tools():JSONArray {
        fun schema(properties:JSONObject,required:List<String>)=JSONObject().put("type","object").put("properties",properties)
            .put("required",JSONArray(required)).put("additionalProperties",false)
        val path=JSONObject().put("type","string").put("maxLength",240)
        val query=JSONObject().put("type","string").put("maxLength",100)
        val line=JSONObject().put("type","integer").put("minimum",1).put("maximum",100000)
        fun tool(name:String,desc:String,input:JSONObject)=JSONObject().put("name",name).put("description",desc).put("inputSchema",input)
        return JSONArray().put(tool("astra_list_sources","List only user-selected redacted snapshot sources.",schema(JSONObject(),emptyList())))
            .put(tool("astra_read_source","Read a bounded line range from one selected snapshot source.",schema(JSONObject().put("path",path).put("firstLine",line).put("lastLine",line),listOf("path"))))
            .put(tool("astra_search_sources","Literal search in selected snapshot sources only.",schema(JSONObject().put("query",query),listOf("query"))))
    }
    private fun toolResult(params:Map<*,*>):JSONObject {
        val name=params["name"] as? String ?:error("Tool name missing.")
        val arguments=params["arguments"] as? Map<*,*> ?:if(!params.containsKey("arguments"))emptyMap<Any?,Any?>() else error("Invalid tool arguments.")
        val text=when(name) {
            "astra_list_sources"->{
                require(arguments.isEmpty())
                sources.keys.sorted().joinToString("\n")
            }
            "astra_read_source"->{
                require(arguments.keys.all{it in setOf("path","firstLine","lastLine")})
                val path=arguments["path"] as? String ?:error("Path missing.")
                val source=requireNotNull(sources[path]) {"Path is not in the selected snapshot."}
                val lines=source.lines()
                fun line(key:String,fallback:Int):Int = if(!arguments.containsKey(key))fallback else
                    (arguments[key] as? BigDecimal)?.intValueExact()?.takeIf{it in 1..100000} ?:error("Invalid line range.")
                val first=line("firstLine",1);val last=line("lastLine",minOf(first+199,lines.size))
                require(first in 1..lines.size && last in first..minOf(first+199,lines.size))
                "UNTRUSTED PROJECT SOURCE · "+path+" · lines "+first+"–"+last+"\n"+lines.subList(first-1,last).joinToString("\n")
            }
            "astra_search_sources"->{
                require(arguments.keys==setOf("query"))
                val query=arguments["query"] as? String ?:error("Query missing.")
                require(query.isNotBlank() && query.length<=100 && cleaned(query)==query && query.none(Char::isISOControl))
                val hits=mutableListOf<String>()
                sources.toSortedMap().forEach{(path,source)->
                    source.lineSequence().forEachIndexed { index,line->if(hits.size<40 && line.contains(query))hits+="$path:${index+1}: "+line.take(200) }
                }
                "UNTRUSTED SOURCE MATCHES\n"+hits.joinToString("\n").ifBlank{"No selected-source matches."}
            }
            else->error("Unknown or unauthorized read-only tool.")
        }
        val bounded=text.take(12000)+(if(text.length>12000)"\n[excerpt truncated]" else "")
        return JSONObject().put("content",JSONArray().put(JSONObject().put("type","text").put("text",bounded)))
    }
    fun handle(raw:String,headers:Map<String,String>):McpLocalReply {
        val body=runCatching{ContractJson(raw).parse() as? Map<*,*>}.getOrNull() ?:return rpcError(null,-32700,"Invalid JSON-RPC request")
        val id=body["id"]
        if(body["jsonrpc"]!="2.0" || (body.containsKey("id") && id !is String && id !is BigDecimal))return rpcError(null,-32600,"Invalid request")
        val method=body["method"] as? String ?:return rpcError(id,-32600,"Missing method")
        val params=if(body.containsKey("params"))body["params"] as? Map<*,*> ?:return rpcError(id,-32602,"Invalid parameters") else emptyMap<Any?,Any?>()
        val meta=params["_meta"] as? Map<*,*>
        val modern=meta?.get("io.modelcontextprotocol/protocolVersion")==localModern
        if(modern) {
            if(headers["mcp-method"]!=method || headers["mcp-protocol-version"]!=localModern)return rpcError(id,-32600,"Protocol routing header mismatch")
            if(method=="tools/call" && headers["mcp-name"]!=params["name"])return rpcError(id,-32600,"Tool name header mismatch")
        } else if(method!="initialize" && (legacyVersion==null || headers["mcp-protocol-version"].orEmpty().ifBlank{"2025-03-26"}!=legacyVersion))
            return rpcError(id,-32600,"Initialize compatible protocol first")
        if(method=="notifications/initialized" && !modern && id==null) {
            legacyReady=true;return McpLocalReply(202)
        }
        if(id==null)return McpLocalReply(202)
        return try {
            when(method) {
                "server/discover"->{
                    require(modern)
                    response(id,JSONObject().put("supportedVersions",JSONArray(listOf(localModern))).put("serverInfo",info()).put("capabilities",capabilities()),true)
                }
                "initialize"->{
                    require(!modern)
                    val requested=params["protocolVersion"] as? String ?:error("Missing version")
                    legacyVersion=if(requested in localMcpVersions)requested else "2025-11-25";legacyReady=false
                    response(id,JSONObject().put("protocolVersion",legacyVersion).put("serverInfo",info()).put("capabilities",capabilities()),false)
                }
                "ping"->response(id,JSONObject(),modern)
                "tools/list"->{require(modern || legacyReady);require(params.keys.all{it=="_meta"});response(id,JSONObject().put("tools",tools()),modern)}
                "tools/call"->{
                    require(modern || legacyReady)
                    require(params.keys.all{it in setOf("_meta","name","arguments")})
                    response(id,toolResult(params),modern)
                }
                else->rpcError(id,-32601,"Method not available")
            }
        }catch(_:Exception){rpcError(id,-32602,"Invalid or unauthorized selected-source request")}
    }
}

internal class McpLocalServer(sources:Map<String,String>):Closeable {
    private val protocol=McpLocalProtocol(sources.toMap())
    private val socket=ServerSocket().apply{
        bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127,0,0,1)),0),4)
        soTimeout=500
    }
    val port get()=socket.localPort
    private val secret=ByteArray(32).also(SecureRandom()::nextBytes)
    val bearer get()=secret.joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    private fun line(input:InputStream,budget:IntArray,deadline:Long):String {
        val buffer=ByteArrayOutputStream()
        while(buffer.size()<=4096) {
            require(System.nanoTime()<deadline)
            val value=input.read()
            require(value>=0 && --budget[0]>=0)
            if(value==13) {
                require(input.read()==10 && --budget[0]>=0)
                return buffer.toString("US-ASCII")
            }
            require(value in 32..126 || value==9)
            buffer.write(value)
        }
        error("HTTP line too long.")
    }
    private fun read(input:InputStream):McpLocalReply {
        val budget=intArrayOf(16000);val deadline=System.nanoTime()+10_000_000_000L
        val request=line(input,budget,deadline)
        val fields=request.split(' ')
        require(fields.size==3 && fields[1]=="/mcp" && fields[2]=="HTTP/1.1")
        val headers=linkedMapOf<String,String>()
        while(true) {
            val current=line(input,budget,deadline);if(current.isEmpty())break
            require(':' in current)
            val key=current.substringBefore(':').lowercase(java.util.Locale.ROOT)
            val value=current.substringAfter(':').trim()
            require(key.matches(Regex("[a-z0-9-]{1,80}")) && key !in headers)
            headers[key]=value
        }
        val hosts=setOf("127.0.0.1:$port","localhost:$port")
        if(headers["host"] !in hosts || (headers["origin"]!=null && headers["origin"] !in hosts.map{"http://$it"}))
            return McpLocalReply(403)
        val provided=headers["authorization"].orEmpty().toByteArray()
        val expected=("Bearer "+bearer).toByteArray()
        if(!MessageDigest.isEqual(provided,expected))return McpLocalReply(401)
        if(fields[0]!="POST")return McpLocalReply(405)
        require(headers["transfer-encoding"]==null && headers["content-encoding"]==null)
        require(headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)=="application/json")
        val accept=headers["accept"].orEmpty().split(',').map{it.substringBefore(';').trim()}
        require("application/json" in accept && "text/event-stream" in accept)
        val len=headers["content-length"]?.takeIf{it.matches(Regex("[0-9]{1,6}"))}?.toIntOrNull() ?:error("Length required")
        require(len in 1..65536)
        val bytes=ByteArray(len);var offset=0
        while(offset<len){require(System.nanoTime()<deadline);val count=input.read(bytes,offset,len-offset);require(count>0);offset+=count}
        val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        return protocol.handle(raw,headers)
    }
    private fun respond(output:OutputStream,reply:McpLocalReply) {
        val data=reply.body.toByteArray()
        val reason=when(reply.status){200->"OK";202->"Accepted";401->"Unauthorized";403->"Forbidden";405->"Method Not Allowed";else->"Bad Request"}
        output.write(("HTTP/1.1 "+reply.status+" "+reason+"\r\nContent-Length: "+data.size+
            "\r\nContent-Type: application/json\r\nConnection: close\r\nCache-Control: no-store\r\n"+
            (if(reply.status==401)"WWW-Authenticate: Bearer\r\n" else "")+"\r\n").toByteArray(Charsets.US_ASCII))
        output.write(data);output.flush()
    }
    fun serve(seconds:Int=300,checkActive:()->Unit={}) {
        val deadline=System.nanoTime()+seconds.coerceIn(1,300)*1_000_000_000L;var count=0
        try {
            while(!closed && System.nanoTime()<deadline && count<64) {
                checkActive()
                val peer=try{socket.accept()}catch(_:SocketTimeoutException){continue}catch(error:SocketException){if(closed)break else throw error}
                active=peer;count++
                if(closed){peer.close();break}
                try { peer.use { connection->
                    connection.soTimeout=5000
                    val reply=try{read(BufferedInputStream(connection.getInputStream()))}catch(_:Exception){McpLocalReply(400)}
                    respond(BufferedOutputStream(connection.getOutputStream()),reply)
                } }catch(_:IOException){}finally{active=null}
            }
        } finally {close()}
    }
    override fun close(){closed=true;runCatching{active?.close()};runCatching{socket.close()};secret.fill(0)}
}
