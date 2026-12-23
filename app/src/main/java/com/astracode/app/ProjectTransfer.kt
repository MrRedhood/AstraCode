package com.astracode.app

import com.astracode.app.storage.EncryptedProjectBackup
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*

private val transferMagic="ASTRAP2P".toByteArray(Charsets.US_ASCII)
private val transferRandom=SecureRandom()
private fun transferHex(bytes:ByteArray)=bytes.joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
private fun transferKey(raw:String):ByteArray {
    require(raw.matches(Regex("[a-f0-9]{64}"))) {"Invalid transfer invitation."}
    return raw.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
}
internal fun privateTransferAddress(raw:String,allowLoopback:Boolean=false):InetAddress {
    val fields=raw.split('.');require(fields.size==4 && fields.all{it.matches(Regex("[0-9]{1,3}"))})
    val x=fields.map{it.toInt().also{n->require(n in 0..255)}}
    require(x.joinToString(".")==raw)
    val local=x[0]==10 || x[0]==172 && x[1] in 16..31 || x[0]==192 && x[1]==168 || x[0]==169 && x[1]==254
    require(local || allowLoopback && x==listOf(127,0,0,1)) {"Select a private local IPv4 network address."}
    return InetAddress.getByAddress(x.map{it.toByte()}.toByteArray())
}
internal fun localTransferAddresses():List<String> = runCatching {
    java.util.Collections.list(NetworkInterface.getNetworkInterfaces()).filter{it.isUp && !it.isLoopback}.flatMap { network ->
        java.util.Collections.list(network.inetAddresses).mapNotNull { address ->
            address.hostAddress?.takeIf{runCatching{privateTransferAddress(it)}.isSuccess}
        }
    }.distinct().sorted()
}.getOrDefault(emptyList())

internal class ProjectTransferInvite(val host:String,val port:Int,private val key:ByteArray,allowLoopback:Boolean=false) {
    init {privateTransferAddress(host,allowLoopback);require(port in 1024..65535 && key.size==32)}
    fun encode()="astra-p2p-1:$host:$port:"+transferHex(key)
    fun passphrase()=transferHex(key).toCharArray()
    fun proof(label:String,challenge:ByteArray,digest:ByteArray=byteArrayOf()):ByteArray =
        Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(key,"HmacSHA256"));update(transferMagic);update(label.toByteArray());update(challenge);update(digest)}.doFinal()
    fun destroy(){key.fill(0)}
    companion object {
        fun parse(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite {
            require(raw.length<=150)
            val parts=raw.trim().split(':')
            require(parts.size==4 && parts[0]=="astra-p2p-1")
            val key=transferKey(parts[3])
            return try{ProjectTransferInvite(parts[1],parts[2].toIntOrNull() ?:error("Invalid transfer port."),key,allowLoopback)}
                catch(error:Exception){key.fill(0);throw error}
        }
    }
}
private fun transferDigest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
private fun DataInputStream.exact(size:Int)=ByteArray(size).also{readFully(it)}
private fun configureTransferSocket(socket:Socket) {
    socket.soTimeout=10000
    socket.tcpNoDelay=true
}
internal class ProjectTransferServer(host:String,allowLoopback:Boolean=false):Closeable {
    private val server=ServerSocket().apply {
        reuseAddress=false
        bind(InetSocketAddress(privateTransferAddress(host,allowLoopback),0),1)
        soTimeout=500
    }
    val invite=ProjectTransferInvite(host,server.localPort,ByteArray(32).also(transferRandom::nextBytes),allowLoopback)
    @Volatile private var active:Socket?=null
    @Volatile private var closed=false
    fun serve(payload:ByteArray,seconds:Int=120,checkActive:()->Unit={}) {
        require(payload.size in 1..EncryptedProjectBackup.MAX_BUNDLE_BYTES && seconds in 1..180)
        val digest=transferDigest(payload)
        val deadline=System.nanoTime()+seconds*1_000_000_000L
        val expiry=privateTransferDeadline(this,seconds)
        var failures=0
        try {
            while(!closed && System.nanoTime()<deadline && failures<3) {
                checkActive()
                val peer=try{server.accept()}catch(_:SocketTimeoutException){continue}
                active=peer
                if(closed){peer.close();error("Transfer stopped.")}
                var authenticated=false
                try {
                    peer.use { socket->
                        configureTransferSocket(socket)
                        val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
                        val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                        val nonce=ByteArray(32).also(transferRandom::nextBytes)
                        output.write(transferMagic);output.write(nonce);output.flush()
                        require(MessageDigest.isEqual(input.exact(32),invite.proof("client",nonce))) {"Peer authentication failed."}
                        authenticated=true
                        checkActive()
                        output.writeInt(payload.size)
                        var offset=0
                        while(offset<payload.size){checkActive();val count=minOf(32768,payload.size-offset);output.write(payload,offset,count);offset+=count}
                        checkActive()
                        output.write(invite.proof("payload",nonce,digest));output.flush()
                        require(MessageDigest.isEqual(input.exact(32),invite.proof("received",nonce,digest))){"Peer did not confirm encrypted transfer."}
                        checkActive()
                        return
                    }
                } catch(cancelled:CancellationException){throw cancelled}
                catch(error:Exception){
                    if(authenticated)throw IOException("Authenticated peer transfer interrupted; no receipt verified.")
                    failures++
                } finally { active=null }
            }
            error("Transfer invitation expired or too many authentication failures.")
        } finally { expiry.close();close();digest.fill(0) }
    }
    override fun close() {
        closed=true
        runCatching{active?.close()};runCatching{server.close()}
    }
}
internal class ProjectTransferReceiver(private val invite:ProjectTransferInvite,private val allowLoopback:Boolean=false):Closeable {
    private val socket=Socket()
    fun receive(checkActive:()->Unit={}):ByteArray {
        val expiry=privateTransferDeadline(this,180)
        try {
            checkActive()
            socket.connect(InetSocketAddress(privateTransferAddress(invite.host,allowLoopback),invite.port),10000)
            configureTransferSocket(socket)
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            require(input.exact(transferMagic.size).contentEquals(transferMagic))
            val nonce=input.exact(32)
            checkActive()
            output.write(invite.proof("client",nonce));output.flush()
            val size=input.readInt()
            require(size in 1..EncryptedProjectBackup.MAX_BUNDLE_BYTES)
            val bytes=ByteArray(size)
            try {
                var offset=0
                while(offset<size){checkActive();val count=minOf(32768,size-offset);input.readFully(bytes,offset,count);offset+=count}
                val digest=transferDigest(bytes)
                require(MessageDigest.isEqual(input.exact(32),invite.proof("payload",nonce,digest))){"Transfer integrity failed."}
                checkActive()
                output.write(invite.proof("received",nonce,digest));output.flush()
                return bytes
            }catch(error:Exception){bytes.fill(0);throw error}
        }finally{expiry.close();close()}
    }
    override fun close(){runCatching{socket.close()}}
}
internal suspend fun <T> cancellableTransfer(resource:Closeable,block:(()->Unit)->T):T=suspendCancellableCoroutine { continuation ->
    val job=CoroutineScope(Dispatchers.IO).launch {
        try {
            val context=coroutineContext
            val result=block{context.ensureActive()}
            continuation.resumeWith(Result.success(result))
        } catch(error:Throwable) { continuation.resumeWith(Result.failure(error)) }
        finally { resource.close() }
    }
    continuation.invokeOnCancellation { resource.close();job.cancel() }
}
