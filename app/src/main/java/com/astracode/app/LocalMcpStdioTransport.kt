package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.*
import org.json.JSONObject

internal data class LocalMcpCommand(val runtime:String,val script:String,val args:List<String>){
    init{
        require(runtime in setOf("python","node") && script.length<=240 && cleaned(script)==script)
        WorkspaceSafety.validatePath(script);require(!WorkspaceSafety.isReservedPath(script) && !isSigningMaterial(script))
        require(if(runtime=="python")script.endsWith(".py") else script.substringAfterLast('.') in setOf("js","mjs","cjs"))
        require(args.size<=8 && args.all{it.length<=200 && cleaned(it)==it && it.none(Char::isISOControl)})
    }
    fun argv(root:File,program:File):List<String>{
        val file=File(root,script)
        require(file.canonicalFile==file.absoluteFile && file.isFile && file.length() in 1..1024*1024)
        require(program.canExecute())
        return listOf(program.absolutePath)+(if(runtime=="python")listOf("-u")else emptyList())+listOf(file.absolutePath)+args
    }
}
internal fun parseLocalMcpArgs(raw:String):List<String>{
    require(raw.length<=2000 && cleaned(raw)==raw)
    val list=ContractJson(raw).parse() as? List<*> ?:error("Use a JSON array of string arguments.")
    return list.map{it as? String ?:error("Every argument must be text.")}
}
private fun readMcpStdioLine(input:InputStream):String{
    val bytes=ByteArrayOutputStream()
    while(true){
        val n=input.read()
        require(n>=0){"MCP local process closed output."}
        if(n==10)break
        require(bytes.size()<524288){"MCP local message exceeds bound."}
        bytes.write(n)
    }
    return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes.toByteArray())).toString().trimEnd('\r')
}
private fun deleteLocalMcpHome(root:File){
    java.nio.file.Files.walkFileTree(root.toPath(),object:java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
        override fun visitFile(file:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{java.nio.file.Files.deleteIfExists(file);return java.nio.file.FileVisitResult.CONTINUE}
        override fun postVisitDirectory(dir:java.nio.file.Path,error:IOException?):java.nio.file.FileVisitResult{if(error!=null)throw error;java.nio.file.Files.deleteIfExists(dir);return java.nio.file.FileVisitResult.CONTINUE}
    })
}
internal class LocalMcpStdioTransport(private val process:Process,private val cleanup:()->Unit={}):McpWireTransport,Closeable{
    private val input=BufferedInputStream(process.inputStream)
    private val output=BufferedOutputStream(process.outputStream)
    private val executor=Executors.newSingleThreadExecutor()
    private val timer=Executors.newSingleThreadScheduledExecutor()
    private val cancelledSubscriptions=linkedSetOf<String>()
    private val closed=java.util.concurrent.atomic.AtomicBoolean(false)
    init{
        timer.schedule({close()},5,TimeUnit.MINUTES)
        Thread({
            val buffer=ByteArray(4096);var total=0L
            runCatching{process.errorStream.use{stream->while(!closed.get()){
                val n=stream.read(buffer);if(n<0)break;total+=n
                if(total>1_048_576){close();break}
            }}}
        },"astra-mcp-stderr").apply{isDaemon=true;start()}
    }
    private fun write(raw:String){
        require(raw.toByteArray().size<=524288 && '\n' !in raw && '\r' !in raw)
        output.write(raw.toByteArray());output.write(10);output.flush()
    }
    private fun exchange(wire:McpWireRequest):McpWireResponse{
        check(!closed.get() && process.isAlive){"MCP local process stopped."}
        require(wire.method=="POST")
        write(requireNotNull(wire.payload))
        if(wire.id==null)return McpWireResponse(202,null,null)
        repeat(128){
            val raw=readMcpStdioLine(input)
            require(ContractJson(raw).parse() is Map<*,*>)
            val message=JSONObject(raw)
            require(message.optString("jsonrpc")=="2.0")
            if(message.has("method")){
                if(message.has("id")){
                    require(wire.headers["MCP-Protocol-Version"]!=McpProtocol.MODERN.version){"Modern server requested an unadvertised standalone method."}
                    val reply=JSONObject().put("jsonrpc","2.0").put("id",message.get("id"))
                    if(message.optString("method")=="ping")reply.put("result",JSONObject())
                    else reply.put("error",JSONObject().put("code",-32601).put("message","Client capability not available"))
                    write(reply.toString())
                }
                return@repeat
            }
            if(message.optString("id") in cancelledSubscriptions){cancelledSubscriptions.remove(message.optString("id"));return@repeat}
            require(message.optString("id")==wire.id){"MCP local response ID mismatch."}
            return McpWireResponse(200,null,message)
        }
        error("MCP local process exceeded notification/request bound.")
    }
    override suspend fun send(request:McpWireRequest):McpWireResponse=cancellableProviderRequest(::close){
        val future=executor.submit(Callable{exchange(request)})
        try{future.get(30,TimeUnit.SECONDS)}
        catch(error:Throwable){future.cancel(true);close();throw error}
    }
    private fun listenOnce(wire:McpWireRequest,filter:McpNoticeFilter):McpSubscriptionReceipt{
        check(!closed.get() && process.isAlive)
        val id=requireNotNull(wire.id)
        val payload=requireNotNull(wire.payload)
        val parser=McpSubscriptionParser(id,filter)
        write(payload)
        var bytes=0L
        repeat(128){
            val raw=readMcpStdioLine(input);bytes+=raw.toByteArray().size+1;require(bytes<=524288)
            val obj=JSONObject(raw)
            if(obj.optString("id") in cancelledSubscriptions){cancelledSubscriptions.remove(obj.optString("id"));return@repeat}
            val oldId=obj.optJSONObject("params")?.optJSONObject("_meta")?.optString("io.modelcontextprotocol/subscriptionId")
            if(oldId!=null && oldId in cancelledSubscriptions)return@repeat
            val receipt=parser.message(raw)
            if(receipt!=null){
                if(receipt.clientStopped){
                    val meta=JSONObject(payload).getJSONObject("params").getJSONObject("_meta")
                    write(JSONObject().put("jsonrpc","2.0").put("method","notifications/cancelled").put("params",JSONObject().put("_meta",meta).put("requestId",id).put("reason","Reviewed foreground subscription ended")).toString())
                    cancelledSubscriptions+=id
                    if(cancelledSubscriptions.size>16)cancelledSubscriptions.remove(cancelledSubscriptions.first())
                }
                return receipt
            }
        }
        error("MCP local subscription exceeded the message limit.")
    }
    suspend fun listen(wire:McpWireRequest,filter:McpNoticeFilter):McpSubscriptionReceipt=cancellableProviderRequest(::close){
        val future=executor.submit(Callable{listenOnce(wire,filter)})
        try{future.get(40,TimeUnit.SECONDS)}
        catch(error:Throwable){future.cancel(true);close();throw error}
    }
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        runCatching{process.destroyForcibly()};runCatching{input.close()};runCatching{output.close()};runCatching{process.errorStream.close()}
        executor.shutdownNow();timer.shutdownNow();runCatching(cleanup)
    }
    companion object{
        fun start(context:android.content.Context,root:File,command:LocalMcpCommand):LocalMcpStdioTransport{
            val shell=TermuxShell.get(context)
            val program=File(shell.prefix,"bin/"+command.runtime)
            val argv=command.argv(root,program)
            val temporary=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"mcp-local-home-").toFile()
            try{
                val process=ProcessBuilder(argv).directory(root).apply{
                    environment().clear();environment().putAll(shell.environment(root).filterKeys{it in setOf("PATH","PREFIX","LD_LIBRARY_PATH","ANDROID_ROOT","ANDROID_DATA","LANG","CURL_CA_BUNDLE")})
                    environment()["HOME"]=temporary.path;environment()["TMPDIR"]=temporary.path
                }.start()
                return LocalMcpStdioTransport(process){deleteLocalMcpHome(temporary)}
            }catch(error:Throwable){temporary.deleteRecursively();throw error}
        }
    }
}
