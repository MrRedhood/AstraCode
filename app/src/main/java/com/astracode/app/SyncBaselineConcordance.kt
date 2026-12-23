package com.astracode.app

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

private val baselineMagic="ASTRASB1".toByteArray(Charsets.US_ASCII)
private val baselineRandom=SecureRandom()
internal data class SyncBaselineOffer(val pair:String,val digest:String,val count:Int,val assets:Boolean){
    init{syncPairName(pair);require(digest.matches(Regex("[a-f0-9]{64}")) && count in 1..2030)}
    fun encode()=JSONObject().put("pair",pair).put("digest",digest).put("count",count).put("assets",assets).toString().toByteArray()
    companion object{
        fun create(pair:String,snapshot:Map<String,String>,assets:Boolean)=SyncBaselineOffer(pair,syncBaselineId(syncHashes(snapshot)),snapshot.size,assets)
        fun decode(data:ByteArray):SyncBaselineOffer{
            require(data.size in 1..1024)
            val doc=ContractJson(data.toString(Charsets.UTF_8)).parse() as? Map<*,*> ?:error("Invalid baseline statement.")
            require(doc.keys==setOf("pair","digest","count","assets"))
            return SyncBaselineOffer(doc["pair"] as? String ?:error("Invalid pair"),doc["digest"] as? String ?:error("Invalid digest"),(doc["count"] as? java.math.BigDecimal)?.intValueExact() ?:error("Invalid count"),doc["assets"] as? Boolean ?:error("Invalid asset mode"))
        }
    }
}
internal data class SyncBaselineReceipt(val local:SyncBaselineOffer,val peer:SyncBaselineOffer){
    val matches get()=local==peer
}
internal fun syncBaselineInvite(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-sync-base-1:")
internal fun parseSyncBaselineInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite{
    require(raw.startsWith("astra-sync-base-1:"))
    return ProjectTransferInvite.parse(raw.replaceFirst("astra-sync-base-1:","astra-p2p-1:"),allowLoopback)
}
private fun DataInputStream.baselineRead(n:Int)=ByteArray(n).also{readFully(it)}
private fun DataInputStream.baselineFrame():ByteArray{val n=readInt();require(n in 29..2048);return baselineRead(n)}
private fun DataOutputStream.baselineFrame(bytes:ByteArray){require(bytes.size in 29..2048);writeInt(bytes.size);write(bytes);flush()}
private fun baselineDigest(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data)
private fun configureBaseline(socket:Socket){socket.soTimeout=10000;socket.tcpNoDelay=true}
internal class SyncBaselineController(host:String,allowLoopback:Boolean=false):Closeable{
    private val server=ServerSocket().apply{bind(InetSocketAddress(privateTransferAddress(host,allowLoopback),0),2);soTimeout=500}
    val invite=ProjectTransferInvite(host,server.localPort,ByteArray(32).also(baselineRandom::nextBytes),allowLoopback)
    @Volatile private var closed=false
    @Volatile private var current:Socket?=null
    fun exchange(local:SyncBaselineOffer,seconds:Int=120,checkActive:()->Unit={}):SyncBaselineReceipt{
        require(seconds in 1..120)
        val until=System.nanoTime()+seconds*1_000_000_000L
        val deadline=privateTransferDeadline(this,seconds)
        var attempts=0
        try{
            while(!closed&&attempts<8&&System.nanoTime()<until){
                checkActive()
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}
                current=socket;attempts++
                if(closed){socket.close();break}
                var authenticated=false
                try{
                    return socket.use{peer->
                        configureBaseline(peer)
                        val input=DataInputStream(BufferedInputStream(peer.getInputStream()));val output=DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
                        val nonce=ByteArray(32).also(baselineRandom::nextBytes)
                        output.write(baselineMagic);output.write(nonce);output.flush()
                        require(MessageDigest.isEqual(input.baselineRead(32),invite.proof("sync-baseline-hello",nonce)))
                        authenticated=true
                        checkActive()
                        output.baselineFrame(sealPeerMessage(invite,nonce,"sync-baseline-offer",local.encode()))
                        val reply=input.baselineFrame()
                        val plain=openPeerMessage(invite,nonce,"sync-baseline-peer",reply)
                        val other=try{SyncBaselineOffer.decode(plain)}finally{plain.fill(0)}
                        val receipt=SyncBaselineReceipt(local,other)
                        checkActive()
                        val ack=JSONObject().put("match",receipt.matches).put("offer",local.digest).put("peer",other.digest).toString().toByteArray()
                        val sealed=sealPeerMessage(invite,nonce,"sync-baseline-result",ack)
                        output.baselineFrame(sealed)
                        require(MessageDigest.isEqual(input.baselineRead(32),invite.proof("sync-baseline-received",nonce,baselineDigest(sealed)))){"Peer did not confirm the comparison receipt."}
                        checkActive()
                        receipt
                    }
                }catch(error:Exception){
                    if(error is kotlinx.coroutines.CancellationException || authenticated)throw error
                }finally{current=null}
            }
            error("Private baseline comparison expired before authenticated acknowledgment.")
        }finally{deadline.close();close()}
    }
    override fun close(){closed=true;runCatching{current?.close()};runCatching{server.close()}}
}
internal class SyncBaselinePeer(private val invite:ProjectTransferInvite,private val allowLoopback:Boolean=false):Closeable{
    private val socket=Socket()
    fun exchange(local:SyncBaselineOffer,checkActive:()->Unit={}):SyncBaselineReceipt{
        val deadline=privateTransferDeadline(this,30)
        try{
            checkActive()
            socket.connect(InetSocketAddress(privateTransferAddress(invite.host,allowLoopback),invite.port),10000);configureBaseline(socket)
            val input=DataInputStream(BufferedInputStream(socket.getInputStream()));val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            require(input.baselineRead(baselineMagic.size).contentEquals(baselineMagic))
            val nonce=input.baselineRead(32)
            checkActive()
            output.write(invite.proof("sync-baseline-hello",nonce));output.flush()
            val offer=openPeerMessage(invite,nonce,"sync-baseline-offer",input.baselineFrame())
            val other=try{SyncBaselineOffer.decode(offer)}finally{offer.fill(0)}
            checkActive()
            output.baselineFrame(sealPeerMessage(invite,nonce,"sync-baseline-peer",local.encode()))
            val encrypted=input.baselineFrame()
            val plain=openPeerMessage(invite,nonce,"sync-baseline-result",encrypted)
            val receipt=SyncBaselineReceipt(local,other)
            try{
                val doc=ContractJson(plain.toString(Charsets.UTF_8)).parse() as? Map<*,*> ?:error("Invalid baseline receipt.")
                require(doc.keys==setOf("match","offer","peer") && doc["match"]==receipt.matches && doc["offer"]==other.digest && doc["peer"]==local.digest)
            }finally{plain.fill(0)}
            checkActive()
            output.write(invite.proof("sync-baseline-received",nonce,baselineDigest(encrypted)));output.flush()
            return receipt
        }finally{deadline.close();close()}
    }
    override fun close(){runCatching{socket.close()}}
}
