package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

private val collabMagic="ASTRACL1".toByteArray(Charsets.US_ASCII)
private val collabRandom=SecureRandom()
private const val collabLimit=32000
internal data class CollaborativeRevision(val version:Long,val path:String,val text:String) {
    init {
        require(version>=0 && path.length in 1..240 && text.length<=collabLimit && cleaned(text)==text)
        WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path))
    }
}
internal data class CollaborativeReply(val accepted:Boolean,val revision:CollaborativeRevision)
internal class CollaborativeDraft(path:String,text:String) {
    private var state=CollaborativeRevision(0,path,text)
    @Synchronized fun snapshot()=state
    @Synchronized fun propose(base:Long,text:String):CollaborativeReply {
        if(base!=state.version)return CollaborativeReply(false,state)
        val candidate=CollaborativeRevision(state.version+1,state.path,text)
        if(text!=state.text)state=candidate
        return CollaborativeReply(true,state)
    }
}
internal fun collabInviteText(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-collab-1:")
internal fun parseCollabInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite {
    require(raw.startsWith("astra-collab-1:"))
    return ProjectTransferInvite.parse(raw.replaceFirst("astra-collab-1:","astra-p2p-1:"),allowLoopback)
}
private fun DataInputStream.exactCollab(n:Int)=ByteArray(n).also{readFully(it)}
private fun DataInputStream.collabFrame():ByteArray {val n=readInt();require(n in 29..262172);return exactCollab(n)}
private fun DataOutputStream.collabFrame(bytes:ByteArray){writeInt(bytes.size);write(bytes);flush()}
private fun DataOutputStream.collabText(text:String){val bytes=text.toByteArray();require(bytes.size<=128000);writeInt(bytes.size);write(bytes)}
private fun DataInputStream.collabText():String {
    val n=readInt();require(n in 0..128000)
    return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(exactCollab(n))).toString()
}
private fun encodeCollab(block:DataOutputStream.()->Unit):ByteArray=ByteArrayOutputStream().let{buffer->DataOutputStream(buffer).use{it.block()};buffer.toByteArray()}
private fun decodeCollabReply(bytes:ByteArray):CollaborativeReply=DataInputStream(ByteArrayInputStream(bytes)).use{input->
    val accepted=input.readBoolean()
    val snapshot=CollaborativeRevision(input.readLong(),input.collabText(),input.collabText())
    require(input.read()==-1)
    CollaborativeReply(accepted,snapshot)
}
private fun encodeCollabReply(reply:CollaborativeReply)=encodeCollab{
    writeBoolean(reply.accepted);writeLong(reply.revision.version);collabText(reply.revision.path);collabText(reply.revision.text)
}
internal class CollaborationServer(host:String,val draft:CollaborativeDraft,allowLoopback:Boolean=false):Closeable {
    private val server=ServerSocket().apply{bind(InetSocketAddress(privateTransferAddress(host,allowLoopback),0),2);soTimeout=500}
    val invite=ProjectTransferInvite(host,server.localPort,ByteArray(32).also(collabRandom::nextBytes),allowLoopback)
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    fun serve(seconds:Int=300,checkActive:()->Unit={}){
        val deadline=System.nanoTime()+seconds.coerceIn(1,300)*1_000_000_000L
        var failures=0;var requests=0
        try {
            while(!closed && failures<8 && requests<600 && System.nanoTime()<deadline){
                checkActive()
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}catch(error:SocketException){if(closed)break else throw error}
                active=socket
                if(closed){socket.close();break}
                try{socket.use{peer->
                    peer.soTimeout=5000;peer.tcpNoDelay=true
                    val input=DataInputStream(BufferedInputStream(peer.getInputStream()))
                    val output=DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
                    val nonce=ByteArray(32).also(collabRandom::nextBytes)
                    output.write(collabMagic);output.write(nonce);output.flush()
                    require(MessageDigest.isEqual(input.exactCollab(32),invite.proof("collab-client",nonce)))
                    val plain=openPeerMessage(invite,nonce,"collab-request",input.collabFrame())
                    val reply=try{DataInputStream(ByteArrayInputStream(plain)).use{data->
                        val mode=data.readUnsignedByte()
                        when(mode){
                            0->{require(data.read()==-1);CollaborativeReply(true,draft.snapshot())}
                            1->{val base=data.readLong();val text=data.collabText();require(data.read()==-1);draft.propose(base,text)}
                            else->error("Invalid collaboration operation")
                        }
                    }}finally{plain.fill(0)}
                    val encoded=encodeCollabReply(reply)
                    try{output.collabFrame(sealPeerMessage(invite,nonce,"collab-response",encoded))}finally{encoded.fill(0)}
                    requests++
                }}catch(error:Exception){if(error is kotlinx.coroutines.CancellationException)throw error;failures++}finally{active=null}
            }
        }finally{close()}
    }
    override fun close(){closed=true;runCatching{active?.close()};runCatching{server.close()}}
}
internal class CollaborationClient(private val invite:ProjectTransferInvite,private val allowLoopback:Boolean=false):Closeable {
    private val socket=Socket()
    fun sync(base:Long?=null,text:String?=null):CollaborativeReply {
        require((base==null)==(text==null))
        if(text!=null)require(text.length<=collabLimit && cleaned(text)==text)
        try {
            socket.connect(InetSocketAddress(privateTransferAddress(invite.host,allowLoopback),invite.port),5000)
            socket.soTimeout=5000;socket.tcpNoDelay=true
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            require(input.exactCollab(collabMagic.size).contentEquals(collabMagic))
            val nonce=input.exactCollab(32)
            output.write(invite.proof("collab-client",nonce))
            val encoded=encodeCollab{if(base==null)writeByte(0)else{writeByte(1);writeLong(base);collabText(requireNotNull(text))}}
            try{output.collabFrame(sealPeerMessage(invite,nonce,"collab-request",encoded))}finally{encoded.fill(0)}
            val plain=openPeerMessage(invite,nonce,"collab-response",input.collabFrame())
            return try{decodeCollabReply(plain)}finally{plain.fill(0)}
        }finally{close()}
    }
    override fun close(){runCatching{socket.close()}}
}
