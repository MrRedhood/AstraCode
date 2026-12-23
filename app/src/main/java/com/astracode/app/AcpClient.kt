package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONArray

internal fun acpCommand(raw:String):List<String> {
    require(raw.length<=8000)
    val args=(ContractJson(raw).parse() as? List<*>)?.map{it as? String ?:error("ACP argv must contain strings.")} ?:error("Use JSON argv array.")
    require(args.size in 1..32 && args.all{it.length in 1..1000 && it.none(Char::isISOControl) && cleaned(it)==it})
    require(args.first().startsWith('/')) {"Select an absolute trusted executable path."}
    return args
}
internal data class AcpPromptResult(val text:String,val stop:String,val agentReported:List<String>)
internal interface AcpWire:Closeable { fun send(message:JSONObject);fun receive():JSONObject }
internal class AcpProcessWire(private val process:Process):AcpWire {
    private data class Line(val message:JSONObject?,val error:Boolean=false)
    private val queue=ArrayBlockingQueue<Line>(64)
    private val output=BufferedOutputStream(process.outputStream)
    @Volatile private var closed=false
    private val reader=Thread({
        try {
            process.inputStream.use { input->
                val buffer=ByteArrayOutputStream()
                while(!closed) {
                    val b=input.read()
                    if(b<0)break
                    if(b==10) {
                        val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(buffer.toByteArray())).toString().trimEnd('\r')
                        buffer.reset()
                        if(raw.isBlank())continue
                        require(ContractJson(raw).parse() is Map<*,*>)
                        if(!queue.offer(Line(JSONObject(raw))))error("ACP receive queue exceeded bound.")
                    } else {require(buffer.size()<65536);buffer.write(b)}
                }
            }
        }catch(_:Exception){queue.clear();queue.offer(Line(null,true))}
        finally{queue.offer(Line(null));if(!closed)runCatching{process.destroy()}}
    },"astra-acp-stdout").apply{isDaemon=true;start()}
    private val stderr=Thread({
        runCatching{process.errorStream.use{input->val discarded=ByteArray(8192);while(!closed && input.read(discarded)>=0){};discarded.fill(0)}}
    },"astra-acp-stderr").apply{isDaemon=true;start()}
    @Synchronized override fun send(message:JSONObject) {
        require(!closed)
        val bytes=message.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size<=65536)
        output.write(bytes);output.write(10);output.flush()
    }
    override fun receive():JSONObject {
        val line=queue.poll(45,TimeUnit.SECONDS) ?:error("ACP response timed out.")
        return line.message ?:error(if(line.error)"Invalid or excessive ACP protocol output." else "ACP process ended.")
    }
    override fun close() {
        if(closed)return
        closed=true
        runCatching{process.destroy()}
        runCatching{process.inputStream.close()};runCatching{process.errorStream.close()};runCatching{output.close()}
        if(!runCatching{process.waitFor(1,TimeUnit.SECONDS)}.getOrDefault(false))runCatching{process.destroyForcibly()}
        queue.clear();queue.offer(Line(null))
        reader.interrupt();stderr.interrupt()
    }
}
internal fun deleteAcpScratch(root:File) {
    if(!Files.exists(root.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS))return
    Files.walkFileTree(root.toPath(),object:SimpleFileVisitor<Path>(){
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult {Files.deleteIfExists(file);return FileVisitResult.CONTINUE}
        override fun postVisitDirectory(dir:Path,error:IOException?):FileVisitResult {if(error!=null)throw error;Files.deleteIfExists(dir);return FileVisitResult.CONTINUE}
    })
}
internal fun prepareAcpSources(root:File,sources:Map<String,String>):Map<String,String> {
    require(sources.size<=8)
    val result=linkedMapOf<String,String>()
    sources.forEach{(path,value)->
        WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path) && value.length<=32000 && cleaned(value)==value)
        val file=File(root,path).canonicalFile
        require(file.path.startsWith(root.canonicalPath+File.separator) && !file.exists())
        require(file.parentFile?.mkdirs()==true || file.parentFile?.isDirectory==true)
        file.writeText(value)
        result[file.path]=value
    }
    return result
}
internal fun openAcpProcess(args:List<String>,root:File,useExistingHome:Boolean):AcpProcessWire {
    val executable=File(args.first())
    require(executable.isAbsolute && executable.isFile && executable.canExecute()) {"Trusted executable is not accessible in this Android runtime."}
    val builder=ProcessBuilder(args).directory(root)
    val environment=builder.environment();val path=environment["PATH"] ?: "/system/bin"
    val home=if(useExistingHome)environment["HOME"] ?:root.path else root.path
    environment.clear();environment["PATH"]=path;environment["HOME"]=home;environment["TMPDIR"]=root.path;environment["LANG"]="C.UTF-8"
    return AcpProcessWire(builder.start())
}
internal class AcpV1Client(private val wire:AcpWire,private val approvedSources:Map<String,String>) {
    private var session:String?=null
    private var nextId=0
    private var messages=0
    private val output=StringBuilder()
    private val toolReports=mutableListOf<String>()
    private fun result(id:Any,data:JSONObject)=JSONObject().put("jsonrpc","2.0").put("id",id).put("result",data)
    private fun error(id:Any,code:Int)=JSONObject().put("jsonrpc","2.0").put("id",id).put("error",JSONObject().put("code",code).put("message","Not available in reviewed read-only ACP session."))
    private fun inboundRequest(message:JSONObject) {
        val id=message.get("id")
        require(id is String || id is Number)
        val params=message.optJSONObject("params") ?:JSONObject()
        val active=session!=null && params.optString("sessionId")==session
        if(!active){wire.send(error(id,-32602));return}
        when(message.getString("method")) {
            "session/request_permission"->{
                val options=params.optJSONArray("options") ?:JSONArray()
                val reject=(0 until minOf(options.length(),20)).mapNotNull{options.optJSONObject(it)}
                    .singleOrNull{it.optString("kind")=="reject_once"}
                val option=reject?.optString("optionId")?.takeIf{it.length in 1..120 && it.none(Char::isISOControl)}
                val outcome=if(option!=null)JSONObject().put("outcome","selected").put("optionId",option) else JSONObject().put("outcome","cancelled")
                wire.send(result(id,JSONObject().put("outcome",outcome)))
                if(option==null)wire.send(JSONObject().put("jsonrpc","2.0").put("method","session/cancel").put("params",JSONObject().put("sessionId",session)))
            }
            "fs/read_text_file"->{
                val source=approvedSources[params.optString("path")]
                if(source==null){wire.send(error(id,-32602));return}
                val lines=source.lines()
                fun number(key:String,default:Int):Int? {
                    if(!params.has(key) || params.isNull(key))return default
                    val n=params.get(key)
                    return (n as? Number)?.toString()?.toIntOrNull()?.takeIf{it>0}
                }
                val start=number("line",1);val limit=number("limit",lines.size)
                if(start==null || limit==null || start>lines.size){wire.send(error(id,-32602));return}
                val end=minOf(lines.size.toLong(),start.toLong()-1+limit).toInt()
                val text=lines.subList(start-1,end).joinToString("\n")
                wire.send(result(id,JSONObject().put("content",text)))
            }
            else->wire.send(error(id,-32601))
        }
    }
    private fun update(message:JSONObject) {
        if(message.optString("method")!="session/update")return
        val params=message.optJSONObject("params") ?:return
        if(session==null || params.optString("sessionId")!=session)return
        val data=params.optJSONObject("update") ?:return
        when(data.optString("sessionUpdate")){
            "agent_message_chunk"->{
                val content=data.optJSONObject("content") ?:return
                if(content.optString("type")=="text"){
                    val text=content.optString("text")
                    require(output.length+text.length<=24000){"ACP response exceeds local display bound."}
                    output.append(text)
                }
            }
            "tool_call","tool_call_update"->{
                val report="Agent reported "+cleaned(data.optString("title","tool")).take(100)+" · "+cleaned(data.optString("status","unknown")).take(40)
                if(toolReports.size<60)toolReports+=report
            }
        }
    }
    private fun rpc(method:String,params:JSONObject,checkActive:()->Unit):JSONObject {
        val id=++nextId
        wire.send(JSONObject().put("jsonrpc","2.0").put("id",id).put("method",method).put("params",params))
        while(true) {
            checkActive();require(++messages<=512){"ACP response message budget exceeded."}
            val message=wire.receive()
            require(message.optString("jsonrpc")=="2.0")
            if(message.has("method")){
                if(message.has("id") && !message.isNull("id"))inboundRequest(message) else update(message)
                continue
            }
            val replyId=message.opt("id")
            require(replyId is Number && replyId.toString()==id.toString() && (message.has("result") xor message.has("error"))){"ACP response ID mismatch."}
            if(message.has("error"))error("ACP agent returned an error for "+method+". Check trusted agent authentication/compatibility.")
            return message.getJSONObject("result")
        }
    }
    fun prompt(cwd:String,text:String,checkActive:()->Unit={}):AcpPromptResult {
        require(session==null && text.isNotBlank() && text.length<=6000 && cleaned(text)==text)
        val initialized=rpc("initialize",JSONObject().put("protocolVersion",1)
            .put("clientCapabilities",JSONObject().put("fs",JSONObject().put("readTextFile",true).put("writeTextFile",false)).put("terminal",false))
            .put("clientInfo",JSONObject().put("name","AstraCode").put("version","1.0")),checkActive)
        require(initialized.opt("protocolVersion")?.toString()=="1"){"Agent does not support implemented ACP v1."}
        val created=rpc("session/new",JSONObject().put("cwd",cwd).put("mcpServers",JSONArray()),checkActive)
        session=created.getString("sessionId").also{require(it.length in 1..200 && it.none(Char::isISOControl))}
        val full="Read-only advisory session. Do not execute commands, edit files or perform mutations. Selected redacted snapshot paths: "+
            approvedSources.keys.joinToString()+"\nUser request:\n"+text
        val reply=rpc("session/prompt",JSONObject().put("sessionId",session).put("prompt",JSONArray()
            .put(JSONObject().put("type","text").put("text",full))),checkActive)
        val stop=reply.getString("stopReason")
        require(stop in setOf("end_turn","max_tokens","max_turn_requests","refusal","cancelled"))
        val safe=cleaned(output.toString())
        return AcpPromptResult(if(ExternalInstructionGuard.detect(safe).isEmpty())safe else ExternalInstructionGuard.NOTICE,stop,toolReports.toList())
    }
}
