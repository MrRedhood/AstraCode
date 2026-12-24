package com.astracode.app

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class PocketServiceKind { WEB, MOCK, OBJECTS, WEBSOCKET, GATEWAY, SQLITE }
internal enum class PocketFailure { NONE, UNAVAILABLE, TIMEOUT }
internal data class PocketMock(val method:String,val path:String,val status:Int,val body:String)
internal data class PocketRequest(val method:String,val path:String,val headers:Map<String,String>,val body:ByteArray)
internal data class PocketReply(val status:Int,val type:String="text/plain; charset=utf-8",val body:ByteArray=byteArrayOf())
internal fun pocketText(status:Int,text:String,type:String="text/plain; charset=utf-8")=PocketReply(status,type,text.toByteArray(Charsets.UTF_8))
internal data class PocketServiceConfig(
    val kinds:Set<PocketServiceKind>,
    val assets:Map<String,String> = emptyMap(),
    val mocks:List<PocketMock> = emptyList(),
    val upstreamPort:Int?=null,
    val delayMillis:Int=0,
    val failure:PocketFailure=PocketFailure.NONE
){
    init{
        require(kinds.isNotEmpty() && kinds.size<=6 && delayMillis in 0..2000)
        require(assets.size<=30 && assets.values.sumOf{it.toByteArray().size}<=512*1024)
        assets.forEach{(path,_)->require(pocketPath("/"+path)=="/"+path && path.substringAfterLast('.').lowercase() in setOf("html","htm","css","js","mjs","json","txt"))}
        require(mocks.size<=20 && mocks.map{it.method to it.path}.distinct().size==mocks.size)
        mocks.forEach{
            require(it.method in setOf("GET","POST","PUT","DELETE") && pocketPath(it.path)==it.path && it.status in 200..599 && it.body.toByteArray().size<=32768)
            ContractJson(it.body).parse()
        }
        require(upstreamPort==null || upstreamPort in 1024..65535)
        if(PocketServiceKind.GATEWAY in kinds)require(PocketServiceKind.MOCK in kinds || upstreamPort!=null){"Gateway needs a mock or reviewed loopback upstream."}
    }
}

internal fun pocketPath(path:String):String{
    require(path.length in 1..512 && path.startsWith("/") && !path.startsWith("//") && path.matches(Regex("/[A-Za-z0-9_./-]*")))
    require(path.split('/').drop(1).none{it=="." || it==".." || it.startsWith('.')})
    require(!path.contains("//"))
    return path
}
private fun pocketUtf8(bytes:ByteArray)=Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString()
private fun pocketReadLine(input:InputStream,max:Int):String{
    val out=ByteArrayOutputStream()
    while(true){
        val b=input.read();require(b>=0){"Unexpected socket EOF."}
        if(b==13){require(input.read()==10);return out.toByteArray().toString(Charsets.US_ASCII)}
        require(b in 32..126 || b==9);require(out.size()<max);out.write(b)
    }
}
private fun pocketReadBytes(input:InputStream,n:Int):ByteArray{
    require(n in 0..65536)
    val out=ByteArray(n);var offset=0
    while(offset<n){val got=input.read(out,offset,n-offset);require(got>=0);offset+=got}
    return out
}
internal fun pocketReadRequest(input:InputStream):PocketRequest{
    val parts=pocketReadLine(input,1024).split(' ')
    require(parts.size==3 && parts[0] in setOf("GET","HEAD","POST","PUT","DELETE","OPTIONS") && parts[2]=="HTTP/1.1")
    val path=pocketPath(parts[1]);val headers=linkedMapOf<String,String>();var total=0
    while(true){
        val line=pocketReadLine(input,2048)
        if(line.isEmpty())break
        total+=line.length;require(total<=8192 && headers.size<40)
        val at=line.indexOf(':');require(at>0)
        val key=line.substring(0,at).lowercase();require(key.matches(Regex("[a-z0-9-]+")) && key !in headers)
        headers[key]=line.substring(at+1).trim()
    }
    require("transfer-encoding" !in headers && "expect" !in headers)
    val size=headers["content-length"]?.let{require(it.matches(Regex("[0-9]{1,5}")));it.toInt()}?:0
    require(size in 0..65536 && (size==0 || parts[0] in setOf("POST","PUT")))
    return PocketRequest(parts[0],path,headers,pocketReadBytes(input,size))
}
private fun pocketWriteReply(out:OutputStream,reply:PocketReply,head:Boolean=false,origin:String?=null){
    require(reply.body.size<=512*1024 && reply.status in 200..599)
    val body=if(reply.status in setOf(204,304))byteArrayOf()else reply.body
    val reason=when(reply.status){200->"OK";201->"Created";204->"No Content";400->"Bad Request";403->"Forbidden";404->"Not Found";405->"Method Not Allowed";413->"Payload Too Large";429->"Too Many Requests";500->"Internal Server Error";502->"Bad Gateway";503->"Service Unavailable";else->"Result"}
    val headers=buildString{
        append("HTTP/1.1 ").append(reply.status).append(' ').append(reason).append("\r\n")
        append("Connection: close\r\nContent-Type: ").append(reply.type).append("\r\n")
        append("Content-Length: ").append(body.size).append("\r\n")
        append("Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n")
        if(origin!=null){
            append("Access-Control-Allow-Origin: ").append(origin).append("\r\nVary: Origin\r\n")
            append("Access-Control-Allow-Methods: GET,HEAD,POST,PUT,DELETE,OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type\r\n")
        }
        append("\r\n")
    }
    out.write(headers.toByteArray(Charsets.US_ASCII));if(!head)out.write(body);out.flush()
}

private fun authEqual(a:String,b:String)=MessageDigest.isEqual(a.toByteArray(Charsets.US_ASCII),b.toByteArray(Charsets.US_ASCII))
internal fun pocketToken():String=ByteArray(24).also{SecureRandom().nextBytes(it)}.joinToString(""){"%02x".format(it.toInt() and 255)}

internal class PocketObjectStore{
    private val objects=mutableMapOf<String,ByteArray>()
    @Synchronized fun respond(r:PocketRequest):PocketReply{
        if(r.path=="/objects"&&r.method in setOf("GET","HEAD")){
            val names=objects.keys.sorted().joinToString(","){ "\""+it+"\"" }
            return pocketText(200,"["+names+"]","application/json; charset=utf-8")
        }
        val key=r.path.removePrefix("/objects/")
        if(!r.path.startsWith("/objects/") || !key.matches(Regex("[A-Za-z0-9_-]{1,80}")))return pocketText(404,"Use /objects/name.")
        return when(r.method){
            "PUT"->{
                if(r.body.size>65536 || key !in objects&&objects.size>=20 || objects.values.sumOf{it.size}-(objects[key]?.size?:0)+r.body.size>512*1024)
                    pocketText(413,"Object store limit.")
                else{objects[key]=r.body.copyOf();pocketText(201,"Stored in session memory.")}
            }
            "GET","HEAD"->objects[key]?.let{PocketReply(200,"application/octet-stream",it.copyOf())}?:pocketText(404,"Missing object.")
            "DELETE"->{objects.remove(key);pocketText(204,"")}
            else->pocketText(405,"Unsupported object operation.")
        }
    }
    @Synchronized fun clear(){objects.clear()}
}

private val staticTypes=mapOf("html" to "text/html; charset=utf-8","htm" to "text/html; charset=utf-8","css" to "text/css; charset=utf-8",
    "js" to "text/javascript; charset=utf-8","mjs" to "text/javascript; charset=utf-8","json" to "application/json; charset=utf-8","txt" to "text/plain; charset=utf-8")
private fun pocketStatic(config:PocketServiceConfig,r:PocketRequest):PocketReply{
    if(r.method !in setOf("GET","HEAD"))return pocketText(405,"Static snapshots are read only.")
    val path=if(r.path=="/")"index.html" else r.path.removePrefix("/")
    val value=config.assets[path]?:return pocketText(404,"Not in the selected static snapshot.")
    return pocketText(200,value,staticTypes.getValue(path.substringAfterLast('.').lowercase()))
}
private fun pocketMock(config:PocketServiceConfig,r:PocketRequest):PocketReply{
    val method=if(r.method=="HEAD")"GET" else  r.method
    val m=config.mocks.firstOrNull{it.method==method&&it.path==r.path}?:return pocketText(404,"Mock route not configured.")
    return pocketText(m.status,m.body,"application/json; charset=utf-8")
}

/** Reverse proxy accepts only a fixed reviewed numeric IPv4 loopback port; never forward auth/cookies or follow redirects. */
private fun pocketProxy(port:Int,path:String,r:PocketRequest):PocketReply{
    require(port in 1..65535);pocketPath(path)
    if(r.method !in setOf("GET","HEAD","POST","PUT","DELETE"))return pocketText(405,"Unsupported proxy method.")
    return try{
        Socket(java.net.Proxy.NO_PROXY).use{socket->
            socket.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127,0,0,1)),port),2000)
            socket.soTimeout=3000
            val output=BufferedOutputStream(socket.getOutputStream())
            val requestType=r.headers["content-type"]?.substringBefore(';')?.lowercase()
            require(requestType==null || requestType in setOf("application/json","text/plain","application/octet-stream"))
            val header=buildString{
                append(r.method).append(' ').append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port)
                append("\r\nConnection: close\r\n")
                if(r.method in setOf("POST","PUT"))append("Content-Type: ").append(requestType?:"application/octet-stream").append("\r\nContent-Length: ").append(r.body.size).append("\r\n")
                append("\r\n")
            }
            output.write(header.toByteArray(Charsets.US_ASCII));output.write(r.body);output.flush()
            val input=BufferedInputStream(socket.getInputStream())
            val line=pocketReadLine(input,512).split(' ',limit=3)
            require(line.size>=2&&line[0] in setOf("HTTP/1.0","HTTP/1.1"))
            val code=line[1].toInt();require(code in 200..599)
            if(code in 300..399)return pocketText(502,"Upstream redirect refused.")
            val headers=mutableMapOf<String,String>();var total=0
            while(true){
                val field=pocketReadLine(input,2048);if(field.isEmpty())break
                total+=field.length;require(total<=8192&&headers.size<40)
                val at=field.indexOf(':');require(at>0)
                val name=field.substring(0,at).lowercase();require(name.matches(Regex("[a-z0-9-]+"))&&name !in headers)
                headers[name]=field.substring(at+1).trim()
            }
            require("transfer-encoding" !in headers){"Chunked upstream is not supported by this bounded proxy."}
            val type=when(headers["content-type"]?.substringBefore(';')?.lowercase()){
                "application/json"->"application/json; charset=utf-8"
                "text/plain"->"text/plain; charset=utf-8"
                else->"application/octet-stream"
            }
            val body=if(r.method=="HEAD"||code==204)byteArrayOf() else headers["content-length"]?.let{
                require(it.matches(Regex("[0-9]{1,5}")));pocketReadBytes(input,it.toInt())
            }?:ByteArrayOutputStream().use{buffer->
                val bytes=ByteArray(8192)
                while(true){val n=input.read(bytes);if(n<0)break;require(buffer.size()+n<=65536);buffer.write(bytes,0,n)}
                buffer.toByteArray()
            }
            PocketReply(code,type,body)
        }
    }catch(_:Exception){pocketText(502,"Reviewed loopback upstream unavailable or unsupported response framing.")}
}

private fun pocketWsWrite(output:OutputStream,opcode:Int,body:ByteArray)=synchronized(output){
    require(body.size<=4096)
    output.write(128 or opcode)
    if(body.size<126)output.write(body.size)else{output.write(126);output.write(body.size shr 8);output.write(body.size and 255)}
    output.write(body);output.flush()
}
private class PocketWsRoom{
    private val peers=ConcurrentHashMap.newKeySet<OutputStream>()
    fun join(output:OutputStream){peers+=output}
    fun leave(output:OutputStream){peers-=output}
    @Synchronized fun broadcast(body:ByteArray){
        peers.toList().forEach{peer->if(runCatching{pocketWsWrite(peer,1,body)}.isFailure)leave(peer)}
    }
}
private fun pocketWs(input:InputStream,out:OutputStream,r:PocketRequest,room:PocketWsRoom?=null){
    require(r.method=="GET" && r.body.isEmpty() && r.headers["upgrade"]?.equals("websocket",true)==true &&
        r.headers["connection"]?.split(',')?.any{it.trim().equals("upgrade",true)}==true && r.headers["sec-websocket-version"]=="13")
    val key=requireNotNull(r.headers["sec-websocket-key"])
    require(Base64.getDecoder().decode(key).size==16)
    // Offered extensions are not negotiated. No application subprotocol is selected.
    require("sec-websocket-protocol" !in r.headers)
    val accept=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)))
    try{
        synchronized(out){
            room?.join(out)
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "+accept+"\r\n\r\n").toByteArray(Charsets.US_ASCII));out.flush()
        }
    val deadline=System.nanoTime()+20_000_000_000L
    repeat(32){
        if(System.nanoTime()>=deadline){pocketWsWrite(out,8,byteArrayOf(3,-24));return}
        val first=input.read();if(first<0)return
        val second=input.read();require(second>=0 && (first and 0xF0)==0x80 && (second and 128)!=0)
        val opcode=first and 15
        val length=when(val short=second and 127){
            126->{val a=input.read();val b=input.read();require(a>=0&&b>=0);(a shl 8) or b}
            127->error("Unsupported WebSocket frame length.")
            else->short
        }
        require(length in 0..4096 && (opcode<8 || length<=125))
        val mask=pocketReadBytes(input,4);val bytes=pocketReadBytes(input,length)
        bytes.indices.forEach{i->bytes[i]=(bytes[i].toInt() xor mask[i%4].toInt()).toByte()}
        when(opcode){
            1->{pocketUtf8(bytes);if(room==null)pocketWsWrite(out,1,bytes) else room.broadcast(bytes)}
            8->{require(length!=1);pocketWsWrite(out,8,bytes);return}
            9->pocketWsWrite(out,10,bytes)
            10->Unit
            else->{pocketWsWrite(out,8,byteArrayOf(3,-21));return}
        }
    }
    pocketWsWrite(out,8,byteArrayOf(3,-24))
    }finally{room?.leave(out)}
}

/** One private gateway + dependency services. All sockets bind only explicit IPv4 loopback, not an OS sandbox. */
internal class PocketServiceSuite(private val config:PocketServiceConfig,private val sqliteHandler:((PocketRequest)->PocketReply)?=null):Closeable{
    private val token=pocketToken()
    private val portsId=java.util.UUID.randomUUID().toString()
    private val closed=AtomicBoolean(false)
    private val objects=PocketObjectStore()
    private val room=PocketWsRoom()
    private val websocketWorkers=ThreadPoolExecutor(4,4,0L,TimeUnit.MILLISECONDS,SynchronousQueue<Runnable>()){r->Thread(r,"astra-pocket-websocket").apply{isDaemon=true}}
    private val listeners=linkedMapOf<PocketServiceKind,ServerSocket>()
    private val clients=ConcurrentHashMap.newKeySet<Socket>()
    private val executor=Executors.newFixedThreadPool(config.kinds.size){r->Thread(r,"astra-pocket-service").apply{isDaemon=true}}
    private val expiry=Executors.newSingleThreadScheduledExecutor{r->Thread(r,"astra-pocket-expiry").apply{isDaemon=true}}
    val endpoints:Map<PocketServiceKind,String> get()=listeners.mapValues{(kind,socket)->(if(kind==PocketServiceKind.WEBSOCKET)"ws" else  "http")+"://127.0.0.1:"+socket.localPort+"/session/"+token+(if(kind==PocketServiceKind.WEBSOCKET)"/echo" else  "/")}
    private val origins:Set<String> get()=listeners.values.map{"http://127.0.0.1:"+it.localPort}.toSet()
    init{
        require(PocketServiceKind.SQLITE !in config.kinds || sqliteHandler!=null)
        try{
            // Mock port exists before dependent gateway can route to it.
            config.kinds.sortedBy{if(it==PocketServiceKind.GATEWAY)1 else 0}.forEach{kind->
                val socket=ServerSocket()
                try{socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),8);socket.soTimeout=500;listeners[kind]=socket}
                catch(e:Exception){socket.close();throw e}
            }
            require(config.upstreamPort==null || listeners.values.none{it.localPort==config.upstreamPort}){"Proxy self-loop not allowed."}
            listeners.forEach{(kind,socket)->
                AdvancedManagedPorts.register(portsId+kind.name,"Pocket "+kind.name,socket.localPort){!closed.get()&&!socket.isClosed}
                executor.execute{accept(kind,socket)}
            }
            expiry.schedule({close()},180,TimeUnit.SECONDS)
        }catch(e:Exception){close();throw e}
    }
    private fun accept(kind:PocketServiceKind,server:ServerSocket){
        var connections=0
        try{
            while(!closed.get() && connections<64){
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}
                connections++
                val accepted=synchronized(this){
                    if(closed.get()){socket.close();false}else{clients+=socket;true}
                }
                if(!accepted)break
                if(kind==PocketServiceKind.WEBSOCKET){
                    try{websocketWorkers.execute{serveClient(kind,server,socket)}}
                    catch(_:RejectedExecutionException){clients-=socket;socket.close()}
                }else serveClient(kind,server,socket)
            }
        }catch(_:IOException){ }finally{runCatching{server.close()};AdvancedManagedPorts.unregister(portsId+kind.name)}
    }
    private fun serveClient(kind:PocketServiceKind,server:ServerSocket,socket:Socket){
        try{socket.use{client->
                    if(closed.get())return@use
                    client.soTimeout=4000
                    val input=BufferedInputStream(client.getInputStream());val out=BufferedOutputStream(client.getOutputStream())
                    var upgraded=false
                    try{
                        val req=pocketReadRequest(input)
                        val host="127.0.0.1:"+server.localPort
                        val origin=req.headers["origin"]
                        val prefix="/session/"+token
                        val first=req.path.split('/').drop(1)
                        if(req.headers["host"]!=host || (origin!=null && origin !in origins) || first.size<2 || first[0]!="session" || !authEqual(first[1],token)){
                            pocketWriteReply(out,pocketText(403,"Session authorization or host refused."));return@use
                        }
                        val relative=req.path.removePrefix(prefix).ifBlank{"/"}
                        val exact=req.copy(path=pocketPath(relative))
                        if(req.method=="OPTIONS"){pocketWriteReply(out,pocketText(204,""),origin=origin);return@use}
                        if(kind in setOf(PocketServiceKind.MOCK,PocketServiceKind.GATEWAY)){
                            if(config.delayMillis>0)Thread.sleep(config.delayMillis.toLong())
                            when(config.failure){
                                PocketFailure.UNAVAILABLE->{pocketWriteReply(out,pocketText(503,"Simulated service failure."),head=req.method=="HEAD",origin=origin);return@use}
                                PocketFailure.TIMEOUT->{Thread.sleep(4000);return@use} // intentional response-free connection closure
                                else->Unit
                            }
                        }
                        if(kind==PocketServiceKind.WEBSOCKET){
                            require(exact.path in setOf("/echo","/room"))
                            upgraded=true;pocketWs(input,out,exact,if(exact.path=="/room")room else null);return@use
                        }
                        val result=when(kind){
                            PocketServiceKind.WEB->pocketStatic(config,exact)
                            PocketServiceKind.MOCK->pocketMock(config,exact)
                            PocketServiceKind.OBJECTS->objects.respond(exact)
                            PocketServiceKind.SQLITE->requireNotNull(sqliteHandler)(exact)
                            PocketServiceKind.GATEWAY->{
                                val mock=listeners[PocketServiceKind.MOCK]
                                val port=config.upstreamPort?:requireNotNull(mock).localPort
                                val path=if(config.upstreamPort==null)prefix+exact.path else exact.path
                                pocketProxy(port,path,exact)
                            }
                            PocketServiceKind.WEBSOCKET->error("Handled above.")
                        }
                        if(!closed.get())pocketWriteReply(out,result,req.method=="HEAD",origin)
                    }catch(_:Exception){if(!upgraded&&!closed.get())runCatching{pocketWriteReply(out,pocketText(400,"Invalid bounded local request."))}}
                }}catch(_:IOException){}finally{clients-=socket}
    }
    /** Exact owned loopback listener only. No arbitrary host, redirect, credential or external-network lease. */
    internal fun localRequest(kind:PocketServiceKind,method:String,path:String,body:ByteArray,contentType:String):PocketReply{
        require(active&&kind!=PocketServiceKind.WEBSOCKET&&kind in listeners)
        require(method in setOf("GET","HEAD","POST","PUT","DELETE")&&body.size<=65536&&(body.isEmpty()||method in setOf("POST","PUT")))
        require(contentType in setOf("application/json","text/plain","application/octet-stream"))
        val exact=pocketPath(path)
        val port=listeners.getValue(kind).localPort
        return pocketProxy(port,"/session/"+token+exact,PocketRequest(method,exact,mapOf("content-type" to contentType),body))
    }
    val active:Boolean get()=!closed.get()&&listeners.values.all{!it.isClosed}
    // Concurrent close callers wait for the same synchronous listener/socket closure.
    // Do not join workers here: callers include Compose and the expiry executor itself.
    @Synchronized override fun close(){
        if(closed.compareAndSet(false,true)){
            listeners.values.toList().asReversed().forEach{runCatching{it.close()}}
            listeners.keys.forEach{AdvancedManagedPorts.unregister(portsId+it.name)}
            clients.forEach{runCatching{it.close()}}
            clients.clear()
            executor.shutdownNow();websocketWorkers.shutdownNow();expiry.shutdownNow();objects.clear()
        }
    }
    internal val ownedListenersClosed:Boolean get()=synchronized(this){closed.get()&&listeners.values.all{it.isClosed}}
    /** Optional bounded worker-quiescence observation; call from a background thread only. */
    internal fun awaitStopped(timeoutMillis:Long):Boolean{
        require(timeoutMillis in 1..8000)
        val deadline=System.nanoTime()+timeoutMillis*1_000_000L
        fun remaining()=(deadline-System.nanoTime()).coerceAtLeast(0L)
        return ownedListenersClosed&&executor.awaitTermination(remaining(),TimeUnit.NANOSECONDS)&&
            websocketWorkers.awaitTermination(remaining(),TimeUnit.NANOSECONDS)&&clients.isEmpty()
    }
}

internal fun pocketPortAvailable(port:Int):Boolean=runCatching{
    require(port in 1024..65535)
    ServerSocket().use{it.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),port))}
    true
}.getOrDefault(false)
internal fun pocketRuntimeHealthy(port:Int,runtime:String,path:String="/health"):Boolean=runCatching{
    require(port in 1024..65535&&runtime in setOf("node","python"))
    pocketPath(path)
    val request=PocketRequest("GET",path,emptyMap(),byteArrayOf())
    val reply=pocketProxy(port,path,request)
    val value=ContractJson(pocketUtf8(reply.body)).parse()
    reply.status==200&&value is Map<*,*>&&value["ok"]==true&&value["runtime"]==runtime
}.getOrDefault(false)
