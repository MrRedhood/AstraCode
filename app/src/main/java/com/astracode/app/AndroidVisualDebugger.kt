package com.astracode.app

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal data class DebugIdSizes(val field:Int,val method:Int,val objectId:Int,val reference:Int,val frame:Int){
    init{require(listOf(field,method,objectId,reference,frame).all{it in 1..8})}
}
internal data class DebugLocation(val tag:Int,val type:Long,val method:Long,val index:Long)
internal data class DebugEvent(val kind:Int,val request:Int,val thread:Long?,val location:DebugLocation?,val suspendPolicy:Int)
internal data class DebugStackFrame(val id:Long,val location:DebugLocation,val label:String,val binaryClass:String?=null,val sourceFile:String?=null,val sourceLine:Int?=null)
internal data class DebugThread(val id:Long,val name:String)
internal data class DebugLocal(val name:String,val signature:String,val value:String)
private val jdwpHandshake="JDWP-Handshake".toByteArray(Charsets.US_ASCII)
private fun DataInputStream.debugExact(n:Int)=ByteArray(n).also{readFully(it)}
private fun DataInputStream.debugId(size:Int):Long{var result=0L;repeat(size){result=(result shl 8) or readUnsignedByte().toLong()};return result}
private fun DataOutputStream.debugId(id:Long,size:Int){for(i in size-1 downTo 0)writeByte((id ushr (i*8)).toInt())}
private fun DataInputStream.debugString():String{
    val count=readInt();require(count in 0..32768)
    return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(debugExact(count))).toString()
}
private fun DataOutputStream.debugString(value:String){val bytes=value.toByteArray();require(bytes.size<=32768);writeInt(bytes.size);write(bytes)}
private fun DataInputStream.debugLocation(s:DebugIdSizes)=DebugLocation(readUnsignedByte(),debugId(s.reference),debugId(s.method),readLong())
private fun DataOutputStream.debugLocation(location:DebugLocation,s:DebugIdSizes){writeByte(location.tag);debugId(location.type,s.reference);debugId(location.method,s.method);writeLong(location.index)}
private fun debugBody(block:DataOutputStream.()->Unit):ByteArray=ByteArrayOutputStream().let{buffer->DataOutputStream(buffer).use{it.block()};buffer.toByteArray()}
private fun DataInputStream.debugCount(max:Int)=readInt().also{require(it in 0..max)}
internal fun decodeDebugEvents(payload:ByteArray,sizes:DebugIdSizes):List<DebugEvent> = DataInputStream(ByteArrayInputStream(payload)).use{input->
    val policy=input.readUnsignedByte();require(policy in 0..2)
    val events=List(input.debugCount(64)){
        val kind=input.readUnsignedByte();val request=input.readInt()
        when(kind){
            1,2->DebugEvent(kind,request,input.debugId(sizes.objectId),input.debugLocation(sizes),policy)
            90->DebugEvent(kind,request,input.debugId(sizes.objectId),null,policy)
            99->DebugEvent(kind,request,null,null,policy)
            else->error("Unexpected JDWP event kind "+kind)
        }
    }
    require(input.read()==-1);events
}
private class DebugCommandError(val code:Int,set:Int,command:Int):IllegalArgumentException("JDWP command $set/$command failed with code $code")
private data class DebugPacket(val id:Int,val reply:Boolean,val error:Int,val commandSet:Int,val command:Int,val body:ByteArray)
private fun DataInputStream.debugPacket():DebugPacket{
    val length=readInt();require(length in 11..2_000_000)
    val id=readInt();val flags=readUnsignedByte();require(flags==0 || flags==128)
    val first=readUnsignedByte();val second=readUnsignedByte()
    return DebugPacket(id,flags==128,if(flags==128)first*256+second else 0,first,second,debugExact(length-11))
}
private fun DataOutputStream.debugRequest(id:Int,set:Int,command:Int,body:ByteArray){
    require(body.size<=100000)
    writeInt(body.size+11);writeInt(id);writeByte(0);writeByte(set);writeByte(command);write(body);flush()
}
internal fun adbDebugService(output:DataOutputStream,input:DataInputStream,service:String){
    val bytes=service.toByteArray(Charsets.US_ASCII);require(bytes.size in 1..512)
    output.write(String.format(java.util.Locale.ROOT,"%04x",bytes.size).toByteArray(Charsets.US_ASCII));output.write(bytes);output.flush()
    val status=input.debugExact(4).toString(Charsets.US_ASCII)
    if(status=="FAIL"){
        val n=input.debugExact(4).toString(Charsets.US_ASCII).toInt(16);require(n in 0..4096)
        input.debugExact(n)
        error("Local ADB rejected debug service.")
    }
    require(status=="OKAY"){"Invalid ADB service response."}
}
internal fun debugClassSignature(className:String):String{
    require(className.matches(Regex("[A-Za-z_$][A-Za-z0-9_$.]{0,239}")) && !className.contains("..") && !className.endsWith('.'))
    return "L"+className.replace('.','/')+";"
}
/** Local-only ADB smart socket and read/step subset of JDWP; no port forwarding, shell, field writes or evaluation. */
internal class AndroidVisualDebugger private constructor(private val socket:Socket):Closeable{
    private val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private var nextId=1
    private var sizes:DebugIdSizes?=null
    private val deferred=mutableListOf<ByteArray>()
    private val events=ArrayDeque<DebugEvent>()
    @Volatile var paused=false
        private set
    @Volatile var eventThread:Long?=null
        private set
    private var breakpoint:Int?=null
    private var stepRequest:Int?=null
    private fun acceptEvent(body:ByteArray){
        val known=sizes
        if(known==null){require(deferred.size<8);deferred+=body;return}
        decodeDebugEvents(body,known).forEach{event->
            if(event.kind==99)error("Debuggee exited.")
            if(event.suspendPolicy!=0){paused=true;eventThread=event.thread}
            if(event.kind in setOf(1,2)){require(events.size<64);events.addLast(event)}
        }
    }
    private fun request(set:Int,command:Int,body:ByteArray=byteArrayOf()):DataInputStream{
        val id=nextId++;output.debugRequest(id,set,command,body)
        repeat(128){
            val p=input.debugPacket()
            if(p.reply){
                require(p.id==id){"Unexpected JDWP response."}
                if(p.error!=0)throw DebugCommandError(p.error,set,command)
                return DataInputStream(ByteArrayInputStream(p.body))
            }
            require(p.commandSet==64 && p.command==100){"Unexpected JDWP command."}
            acceptEvent(p.body)
        }
        error("Too many debugger events.")
    }
    private fun ids()=requireNotNull(sizes)
    private fun initialize(serial:String,pid:Int){
        adbPrefix(serial);require(pid>0)
        adbDebugService(output,input,"host:transport:"+serial);adbDebugService(output,input,"jdwp:"+pid)
        output.write(jdwpHandshake);output.flush();require(input.debugExact(jdwpHandshake.size).contentEquals(jdwpHandshake)){"JDWP handshake failed."}
        request(1,7).use{r->sizes=DebugIdSizes(r.readInt(),r.readInt(),r.readInt(),r.readInt(),r.readInt());require(r.read()==-1)}
        deferred.forEach(::acceptEvent);deferred.clear()
    }
    @Synchronized fun threads():List<DebugThread>{
        val s=ids()
        val members=request(1,4).use{r->List(r.debugCount(5000)){r.debugId(s.objectId)}}
        return members.take(40).map{thread->
            val name=request(11,1,debugBody{debugId(thread,s.objectId)}).use{it.debugString()}
            DebugThread(thread,cleaned(name).take(100))
        }
    }
    @Synchronized fun pause(){
        check(!paused)
        request(1,8).close();paused=true
    }
    @Synchronized fun resume(){
        check(paused)
        events.clear();paused=false;eventThread=null
        request(1,9).close()
    }
    private data class MethodInfo(val id:Long,val name:String,val signature:String)
    private fun methods(type:Long):List<MethodInfo>{
        val s=ids()
        return request(2,5,debugBody{debugId(type,s.reference)}).use{r->List(r.debugCount(10000)){
            val id=r.debugId(s.method);val name=r.debugString();val signature=r.debugString();r.readInt()
            MethodInfo(id,name,signature)
        }}
    }
    private fun className(type:Long):String=request(2,1,debugBody{debugId(type,ids().reference)}).use{it.debugString()}.removePrefix("L").removeSuffix(";").replace('/','.')
    // JDWP replies with protocol-level errors for stripped/native metadata.
    // Do not catch transport errors or malformed packets: the caller must detach.
    private fun <T> optionalMetadata(block:()->T):T?=try{block()}catch(error:DebugCommandError){
        if(error.code in setOf(21,23,99,101,511))null else throw error
    }
    private fun sourceFile(type:Long):String=request(2,7,debugBody{debugId(type,ids().reference)}).use{reply->
        val name=reply.debugString();require(reply.read()==-1){"Unexpected source file response"}
        name
    }
    private fun lineTable(type:Long,method:Long):List<Pair<Long,Int>>{
        val s=ids()
        return request(6,1,debugBody{debugId(type,s.reference);debugId(method,s.method)}).use{r->
            r.readLong();r.readLong();List(r.debugCount(20000)){r.readLong() to r.readInt()}.also{require(r.read()==-1){"Unexpected line table response"}}
        }
    }
    @Synchronized fun setBreakpoint(binaryClass:String,line:Int):DebugLocation{
        require(line in 1..1_000_000 && breakpoint==null)
        val s=ids()
        val types=request(1,2,debugBody{debugString(debugClassSignature(binaryClass))}).use{r->List(r.debugCount(100)){
            val tag=r.readUnsignedByte();val id=r.debugId(s.reference);val status=r.readInt();Triple(tag,id,status)
        }}.filter{(it.third and 2)!=0}
        val type=types.singleOrNull() ?:error("Expected one prepared loaded class. Open target screen first.")
        val candidates=methods(type.second).take(150).mapNotNull{method->
            val match=optionalMetadata{lineTable(type.second,method.id).filter{it.second==line}.minByOrNull{it.first}}
            match?.let{DebugLocation(type.first,type.second,method.id,it.first)}
        }
        val location=candidates.singleOrNull() ?:error("No unique executable line in loaded class.")
        breakpoint=request(15,1,debugBody{
            writeByte(2);writeByte(2);writeInt(2);writeByte(7);debugLocation(location,s);writeByte(1);writeInt(1)
        }).use{it.readInt()}
        return location
    }
    @Synchronized fun clearBreakpoint(){breakpoint?.let{req->request(15,2,debugBody{writeByte(2);writeInt(req)}).close()};breakpoint=null}
    @Synchronized fun awaitStop():DebugEvent{
        val oldTimeout=socket.soTimeout
        try{
            socket.soTimeout=15000
            while(events.isEmpty()){
                val p=input.debugPacket();require(!p.reply && p.commandSet==64 && p.command==100);acceptEvent(p.body)
            }
        }finally{socket.soTimeout=oldTimeout}
        val found=events.removeFirst()
        if(found.kind==2 && found.request==breakpoint){clearBreakpoint()}
        if(found.kind==1 && found.request==stepRequest){
            request(15,2,debugBody{writeByte(1);writeInt(found.request)}).close();stepRequest=null
        }
        return found
    }
    @Synchronized fun step(thread:Long,depth:Int):DebugEvent{
        require(paused && depth in 0..2 && stepRequest==null)
        val s=ids()
        stepRequest=request(15,1,debugBody{
            writeByte(1);writeByte(2);writeInt(2);writeByte(10);debugId(thread,s.objectId);writeInt(1);writeInt(depth);writeByte(1);writeInt(1)
        }).use{it.readInt()}
        resume()
        return awaitStop()
    }
    @Synchronized fun stack(thread:Long):List<DebugStackFrame>{
        check(paused);val s=ids()
        val count=request(11,7,debugBody{debugId(thread,s.objectId)}).use{it.debugCount(100000)}
        if(count==0)return emptyList()
        return request(11,6,debugBody{debugId(thread,s.objectId);writeInt(0);writeInt(minOf(count,20))}).use{r->
            List(r.debugCount(20)){val id=r.debugId(s.frame);val where=r.debugLocation(s);id to where}
        }.map{(id,where)->
            val name=optionalMetadata{className(where.type)}
            val method=optionalMetadata{methods(where.type).firstOrNull{it.id==where.method}?.name}.orEmpty()
            val line=optionalMetadata{lineTable(where.type,where.method).filter{it.first<=where.index&&it.second in 1..1_000_000}.maxByOrNull{it.first}?.second}
            val file=optionalMetadata{sourceFile(where.type)}?.takeIf(::debugSourceFileName)
            val binary=name?.takeIf{runCatching{debugClassSignature(it)}.isSuccess&&it==cleaned(it)}
            DebugStackFrame(id,where,cleaned((name?:"type "+where.type)+"."+method+(line?.let{":"+it} ?: "")).take(180),binary,file,line)
        }
    }
    @Synchronized fun locals(thread:Long,frame:DebugStackFrame):List<DebugLocal>{
        check(paused);val s=ids();val where=frame.location
        data class Slot(val start:Long,val name:String,val signature:String,val length:Int,val slot:Int)
        val slots=request(6,2,debugBody{debugId(where.type,s.reference);debugId(where.method,s.method)}).use{r->
            r.readInt()
            List(r.debugCount(10000)){Slot(r.readLong(),r.debugString(),r.debugString(),r.readInt(),r.readInt())}
        }.filter{it.length>0 && where.index>=it.start && where.index-it.start<it.length}.take(80)
        val primitive=slots.filter{it.signature.length==1 && it.signature[0] in "BCDFIJSZ"}
        val values=if(primitive.isEmpty())emptyList() else request(16,1,debugBody{
            debugId(thread,s.objectId);debugId(frame.id,s.frame);writeInt(primitive.size)
            primitive.forEach{writeInt(it.slot);writeByte(it.signature[0].code)}
        }).use{r->require(r.debugCount(80)==primitive.size);List(primitive.size){
            when(r.readUnsignedByte().toChar()){
                'B'->r.readByte().toString();'C'->r.readChar().code.toString();'D'->r.readDouble().toString();'F'->r.readFloat().toString()
                'I'->r.readInt().toString();'J'->r.readLong().toString();'S'->r.readShort().toString();'Z'->r.readBoolean().toString()
                else->error("Unsupported primitive debug value.")
            }
        }}
        return slots.map{slot->DebugLocal(cleaned(slot.name).take(100),cleaned(slot.signature).take(120),if(slot in primitive)values[primitive.indexOf(slot)] else "Object value not inspected")}
    }
    @Synchronized fun dispose(){try{request(1,6).close()}finally{close()}}
    override fun close(){runCatching{socket.close()}}
    companion object{
        private fun localAppPid(serial:String,pkg:String):Int{
            adbPrefix(serial);val id=checkedPackage(pkg)
            return Socket().use{socket->
                socket.connect(InetSocketAddress("127.0.0.1",5037),4000);socket.soTimeout=5000
                val input=DataInputStream(BufferedInputStream(socket.getInputStream()));val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                adbDebugService(output,input,"host:transport:"+serial)
                adbDebugService(output,input,"shell:pidof -s "+id)
                val bytes=ByteArrayOutputStream();val buffer=ByteArray(64)
                while(true){val n=input.read(buffer);if(n<0)break;require(n>0 && bytes.size()+n<=256);bytes.write(buffer,0,n)}
                bytes.toString("US-ASCII").trim().toIntOrNull()?.takeIf{it>0} ?:error("Selected app has no unique local ADB process.")
            }
        }
        fun attachApp(serial:String,pkg:String):AndroidVisualDebugger{
            val pid=localAppPid(serial,pkg)
            val debugger=attachLocal(serial,pid,5037)
            return try{require(localAppPid(serial,pkg)==pid){"Selected process changed during attach."};debugger}catch(error:Throwable){debugger.close();throw error}
        }
        fun attach(serial:String,pid:Int):AndroidVisualDebugger=attachLocal(serial,pid,5037)
        internal fun attachLocal(serial:String,pid:Int,port:Int):AndroidVisualDebugger{
            require(port in 1024..65535)
            val socket=Socket()
            try{
                socket.connect(InetSocketAddress("127.0.0.1",port),4000);socket.soTimeout=5000;socket.tcpNoDelay=true
                return AndroidVisualDebugger(socket).also{it.initialize(serial,pid)}
            }catch(error:Throwable){socket.close();throw error}
        }
    }
}
