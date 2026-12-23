package com.astracode.app

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

internal data class MultiCollabFile(val path:String,val version:Long)
internal class MultiCollaborationDraft(files:Map<String,String>){
    private val entries=files.mapValues{(path,text)->require(isAiWorkspaceTextFile(remoteDevPath(path)));CollaborativeRevision(0,path,text)}.toMutableMap()
    init{require(entries.size in 2..8)}
    @Synchronized fun list()=entries.values.map{MultiCollabFile(it.path,it.version)}.sortedBy{it.path}
    @Synchronized fun read(path:String)=requireNotNull(entries[path]){"Path not selected for collaboration."}
    @Synchronized fun snapshots()=entries.toMap()
    @Synchronized fun propose(path:String,base:Long,text:String):CollaborativeReply{
        val previous=read(path)
        if(previous.version!=base)return CollaborativeReply(false,previous)
        if(previous.text!=text)entries[path]=CollaborativeRevision(Math.addExact(base,1L),path,text)
        return CollaborativeReply(true,read(path))
    }
}
internal fun multiCollabInvite(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-collab-2:")
internal fun parseMultiCollabInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite{
    require(raw.startsWith("astra-collab-2:"));return ProjectTransferInvite.parse(raw.replaceFirst("astra-collab-2:","astra-p2p-1:"),allowLoopback)
}
private val multiMagic="ASTRACL2".toByteArray(Charsets.US_ASCII)
private val multiRandom=SecureRandom()
private fun DataInputStream.multiExact(n:Int)=ByteArray(n).also{readFully(it)}
private fun DataInputStream.multiFrame():ByteArray=multiExact(readInt().also{require(it in 29..262172)})
private fun DataOutputStream.multiFrame(bytes:ByteArray){require(bytes.size in 29..262172);writeInt(bytes.size);write(bytes);flush()}
private fun multiJson(bytes:ByteArray):JSONObject{
    require(bytes.size<=262144)
    val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    require(ContractJson(raw).parse() is Map<*,*>);return JSONObject(raw)
}
private fun multiFileResult(reply:CollaborativeReply)=JSONObject().put("accepted",reply.accepted).put("path",reply.revision.path).put("version",reply.revision.version).put("text",reply.revision.text)
private fun parseMultiReply(obj:JSONObject)=CollaborativeReply(obj.getBoolean("accepted"),CollaborativeRevision(obj.getLong("version"),obj.getString("path"),obj.getString("text")))
internal class MultiCollaborationServer(host:String,val draft:MultiCollaborationDraft,allowLoopback:Boolean=false):Closeable{
    private val server=ServerSocket().apply{bind(InetSocketAddress(privateTransferAddress(host,allowLoopback),0),4);soTimeout=500}
    val invite=ProjectTransferInvite(host,server.localPort,ByteArray(32).also(multiRandom::nextBytes),allowLoopback)
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    fun serve(seconds:Int=300,checkActive:()->Unit={}){
        require(seconds in 1..300);val deadline=System.nanoTime()+seconds*1_000_000_000L
        var failures=0;var requests=0
        try{
            while(!closed&&failures<12&&requests<1500&&System.nanoTime()<deadline){
                checkActive()
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}catch(error:SocketException){if(closed)break else throw error};active=socket
                if(closed){socket.close();break}
                try{socket.use{peer->
                    peer.soTimeout=5000;peer.tcpNoDelay=true
                    val input=DataInputStream(BufferedInputStream(peer.getInputStream()));val output=DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
                    val nonce=ByteArray(32).also(multiRandom::nextBytes)
                    output.write(multiMagic);output.write(nonce);output.flush()
                    require(MessageDigest.isEqual(input.multiExact(32),invite.proof("multi-collab-client",nonce)))
                    val plain=openPeerMessage(invite,nonce,"multi-collab-request",input.multiFrame())
                    val reply=try{
                        val request=multiJson(plain)
                        when(request.getString("mode")){
                            "list"->{require(request.length()==1);JSONObject().put("files",JSONArray(draft.list().map{JSONObject().put("path",it.path).put("version",it.version)}))}
                            "read"->{require(request.length()==2);multiFileResult(CollaborativeReply(true,draft.read(request.getString("path"))))}
                            "edit"->{require(request.length()==4);multiFileResult(draft.propose(request.getString("path"),request.getLong("base"),request.getString("text")))}
                            else->error("Unknown collaboration operation")
                        }
                    }finally{plain.fill(0)}
                    val bytes=reply.toString().toByteArray()
                    try{output.multiFrame(sealPeerMessage(invite,nonce,"multi-collab-response",bytes))}finally{bytes.fill(0)}
                    requests++
                }}catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}catch(_:Exception){failures++}finally{active=null}
            }
        }finally{close()}
    }
    override fun close(){closed=true;runCatching{active?.close()};runCatching{server.close()}}
}
internal class MultiCollaborationClient(private val invite:ProjectTransferInvite,private val allowLoopback:Boolean=false):Closeable{
    private val socket=Socket()
    private fun exchange(request:JSONObject):JSONObject{
        try{
            socket.connect(InetSocketAddress(privateTransferAddress(invite.host,allowLoopback),invite.port),5000);socket.soTimeout=5000;socket.tcpNoDelay=true
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()));val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            require(input.multiExact(multiMagic.size).contentEquals(multiMagic));val nonce=input.multiExact(32)
            output.write(invite.proof("multi-collab-client",nonce))
            val bytes=request.toString().toByteArray()
            try{output.multiFrame(sealPeerMessage(invite,nonce,"multi-collab-request",bytes))}finally{bytes.fill(0)}
            val plain=openPeerMessage(invite,nonce,"multi-collab-response",input.multiFrame())
            return try{multiJson(plain)}finally{plain.fill(0)}
        }finally{close()}
    }
    fun list():List<MultiCollabFile>{
        val rows=exchange(JSONObject().put("mode","list")).getJSONArray("files");require(rows.length() in 2..8)
        return (0 until rows.length()).map{i->val row=rows.getJSONObject(i);MultiCollabFile(remoteDevPath(row.getString("path")),row.getLong("version").also{require(it>=0)})}.also{require(it.map{f->f.path}.distinct().size==it.size)}
    }
    fun read(path:String):CollaborativeRevision=parseMultiReply(exchange(JSONObject().put("mode","read").put("path",remoteDevPath(path))))
        .also{require(it.accepted)}.revision.also{require(it.path==path)}
    fun edit(path:String,base:Long,text:String):CollaborativeReply{
        CollaborativeRevision(base,path,text);remoteDevPath(path)
        return parseMultiReply(exchange(JSONObject().put("mode","edit").put("path",path).put("base",base).put("text",text))).also{require(it.revision.path==path)}
    }
    override fun close(){runCatching{socket.close()}}
}
