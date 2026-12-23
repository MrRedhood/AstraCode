package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

private val peerMagic="ASTRAAG1".toByteArray(Charsets.US_ASCII)
private val peerRandom=SecureRandom()
private const val peerMax=262144
private fun peerUtf8(bytes:ByteArray)=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
internal enum class PeerTaskMode{ADVISORY,PATCH}
internal data class PeerAdvisoryTask(val id:String,val request:String,val sources:Map<String,String>,val mode:PeerTaskMode=PeerTaskMode.ADVISORY) {
    fun validate(){
        require(id.matches(Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) && request.isNotBlank() && request.length<=3000 && cleaned(request)==request)
        require(sources.size<=8 && sources.values.sumOf{it.length}<=100000)
        if(mode==PeerTaskMode.PATCH)require(sources.size in 1..4 && sources.keys.all{isAiWorkspaceTextFile(it)&&!isSigningMaterial(it)&&it.matches(Regex("[A-Za-z0-9_./+-]{1,240}"))}){"Choose 1–4 exact eligible existing text files."}
        sources.forEach{(path,text)->WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path) && path.length<=240 && text.length<=20000 && cleaned(text)==text)}
    }
    fun encode():ByteArray {
        validate();return JSONObject().put("id",id).put("request",request).put("sources",JSONObject(sources.toSortedMap())).apply{if(mode!=PeerTaskMode.ADVISORY)put("mode",mode.name)}.toString().toByteArray().also{require(it.size<=peerMax)}
    }
    companion object {
        fun decode(bytes:ByteArray):PeerAdvisoryTask {
            require(bytes.size<=peerMax)
            val root=ContractJson(peerUtf8(bytes)).parse() as? Map<*,*> ?:error("Invalid peer task.")
            require(root.keys==setOf("id","request","sources") || root.keys==setOf("id","request","sources","mode"))
            val sources=(root["sources"] as? Map<*,*> ?:error("Sources missing.")).entries.associate{(k,v)->
                (k as? String ?:error("Invalid path.")) to (v as? String ?:error("Invalid source."))}
            return PeerAdvisoryTask(root["id"] as? String ?:error("Task ID missing."),root["request"] as? String ?:error("Request missing."),sources,if(root.containsKey("mode"))PeerTaskMode.valueOf(root["mode"] as? String ?:error("Invalid task mode")) else PeerTaskMode.ADVISORY).also{it.validate()}
        }
    }
}
internal data class PeerAdvisoryResult(val taskId:String,val status:String,val worker:String,val response:String) {
    fun validate(){
        require(taskId.matches(Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) && status in setOf("completed","declined","failed") &&
            worker.length<=180 && response.length<=24000 && cleaned(worker)==worker && cleaned(response)==response)
    }
    fun encode():ByteArray {
        validate();return JSONObject().put("taskId",taskId).put("status",status).put("worker",worker).put("response",response).toString().toByteArray()
    }
    companion object {
        fun decode(bytes:ByteArray):PeerAdvisoryResult {
            require(bytes.size<=peerMax)
            val map=ContractJson(peerUtf8(bytes)).parse() as? Map<*,*> ?:error("Invalid peer result.")
            require(map.keys==setOf("taskId","status","worker","response"))
            fun text(k:String)=map[k] as? String ?:error("Invalid peer result field.")
            return PeerAdvisoryResult(text("taskId"),text("status"),text("worker"),text("response")).also{it.validate()}
        }
    }
}
internal fun peerInviteText(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-agent-1:")
internal fun parsePeerInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite {
    require(raw.startsWith("astra-agent-1:"))
    return ProjectTransferInvite.parse(raw.replaceFirst("astra-agent-1:","astra-p2p-1:"),allowLoopback)
}
private fun peerCipher(invite:ProjectTransferInvite,nonce:ByteArray,label:String,iv:ByteArray,mode:Int):Cipher {
    val key=invite.proof("peer-agent-key-"+label,nonce)
    try {
        return Cipher.getInstance("AES/GCM/NoPadding").apply{
            init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv));updateAAD(peerMagic);updateAAD(nonce);updateAAD(label.toByteArray())
        }
    }finally{key.fill(0)}
}
internal fun sealPeerMessage(invite:ProjectTransferInvite,nonce:ByteArray,label:String,plain:ByteArray):ByteArray {
    require(plain.size in 1..peerMax)
    val iv=ByteArray(12).also(peerRandom::nextBytes)
    return iv+peerCipher(invite,nonce,label,iv,Cipher.ENCRYPT_MODE).doFinal(plain)
}
internal fun openPeerMessage(invite:ProjectTransferInvite,nonce:ByteArray,label:String,sealed:ByteArray):ByteArray {
    require(sealed.size in 29..peerMax+28)
    val iv=sealed.copyOfRange(0,12)
    return peerCipher(invite,nonce,label,iv,Cipher.DECRYPT_MODE).doFinal(sealed,12,sealed.size-12)
}
private fun DataInputStream.peerExact(n:Int)=ByteArray(n).also{readFully(it)}
private fun DataInputStream.peerFrame():ByteArray {val size=readInt();require(size in 29..peerMax+28);return peerExact(size)}
private fun DataOutputStream.peerFrame(bytes:ByteArray){writeInt(bytes.size);write(bytes);flush()}
private fun peerDigest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
private fun configurePeer(socket:Socket){socket.soTimeout=10000;socket.tcpNoDelay=true}
internal class PeerAgentController(host:String,allowLoopback:Boolean=false):Closeable {
    private val server=ServerSocket().apply{bind(InetSocketAddress(privateTransferAddress(host,allowLoopback),0),2);soTimeout=500}
    val invite=ProjectTransferInvite(host,server.localPort,ByteArray(32).also(peerRandom::nextBytes),allowLoopback)
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    fun exchange(task:PeerAdvisoryTask,seconds:Int=300,checkActive:()->Unit={}):PeerAdvisoryResult {
        val payload=task.encode()
        val deadline=System.nanoTime()+seconds.coerceIn(1,300)*1_000_000_000L
        var claimed=false;var attempts=0
        try {
            while(!closed && attempts<8 && System.nanoTime()<deadline) {
                checkActive()
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}
                active=socket;attempts++
                if(closed){socket.close();break}
                try {socket.use{peer->
                    configurePeer(peer)
                    val input=DataInputStream(BufferedInputStream(peer.getInputStream()))
                    val output=DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
                    val nonce=ByteArray(32).also(peerRandom::nextBytes)
                    output.write(peerMagic);output.write(nonce);output.flush()
                    val mode=input.readUnsignedByte()
                    val label=when(mode){1->"fetch";2->"submit";else->error("Invalid peer operation.")}
                    require(MessageDigest.isEqual(input.peerExact(32),invite.proof("peer-agent-"+label,nonce)))
                    if(mode==1) {
                        require(!claimed)
                        output.peerFrame(sealPeerMessage(invite,nonce,"task",payload))
                        claimed=true
                    } else {
                        require(claimed)
                        val sealed=input.peerFrame()
                        val plain=openPeerMessage(invite,nonce,"result",sealed)
                        val result=try{PeerAdvisoryResult.decode(plain)}finally{plain.fill(0)}
                        require(result.taskId==task.id)
                        runCatching{output.write(invite.proof("peer-agent-receipt",nonce,peerDigest(sealed)));output.flush()}
                        return result
                    }
                }}catch(error:Exception){if(error is kotlinx.coroutines.CancellationException)throw error}finally{active=null}
            }
            error("Peer advisory exchange expired or stopped before a verified response.")
        }finally{payload.fill(0);close()}
    }
    override fun close(){closed=true;runCatching{active?.close()};runCatching{server.close()}}
}
internal class PeerAgentConnection(private val invite:ProjectTransferInvite,private val allowLoopback:Boolean=false):Closeable {
    private val socket=Socket()
    private fun <T> connect(mode:Int,action:(DataInputStream,DataOutputStream,ByteArray)->T):T {
        try {
            socket.connect(InetSocketAddress(privateTransferAddress(invite.host,allowLoopback),invite.port),10000);configurePeer(socket)
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            require(input.peerExact(peerMagic.size).contentEquals(peerMagic))
            val nonce=input.peerExact(32);val label=if(mode==1)"fetch" else "submit"
            output.writeByte(mode);output.write(invite.proof("peer-agent-"+label,nonce));output.flush()
            return action(input,output,nonce)
        }finally{close()}
    }
    fun fetch():PeerAdvisoryTask=connect(1){input,_,nonce->
        val bytes=openPeerMessage(invite,nonce,"task",input.peerFrame())
        try{PeerAdvisoryTask.decode(bytes)}finally{bytes.fill(0)}
    }
    fun submit(result:PeerAdvisoryResult):Boolean=connect(2){input,output,nonce->
        val bytes=result.encode()
        try {
            val sealed=sealPeerMessage(invite,nonce,"result",bytes)
            output.peerFrame(sealed)
            MessageDigest.isEqual(input.peerExact(32),invite.proof("peer-agent-receipt",nonce,peerDigest(sealed)))
        }finally{bytes.fill(0)}
    }
    override fun close(){runCatching{socket.close()}}
}

internal fun peerScopedPatch(task:PeerAdvisoryTask,raw:String):ComparisonPatch{
    task.validate();require(task.mode==PeerTaskMode.PATCH)
    require(raw.length in 1..24000 && cleaned(raw)==raw && com.astracode.connectors.ExternalInstructionGuard.detect(raw).isEmpty())
    val reply=reviewedComparisonReply("Peer patch",raw)
    val text=if(raw.trimStart().startsWith("diff --git "))raw.trimStart()else reply.patches.singleOrNull()?:error("Use one complete git diff.")
    require(!reply.responseClipped)
    val candidate=validateComparisonPatch(text)
    require(candidate.text.length<=2000 && candidate.paths.all{it in task.sources.keys})
    require(candidate.text.lines().none{it=="--- /dev/null" || it=="+++ /dev/null" || it.startsWith("new file mode ") || it.startsWith("deleted file mode ")}){"Peer patch may only modify the exact assigned existing source paths."}
    return candidate
}
