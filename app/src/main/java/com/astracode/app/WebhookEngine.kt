package com.astracode.app

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal data class WebhookRule(val repository:String,val branch:String,val event:String) {
    init {
        val parts=repository.split('/');require(parts.size==2)
        CiRepository(parts[0],parts[1],branch)
        require(event in setOf("push","workflow_run"))
    }
}
internal data class VerifiedWebhook(val event:String,val repository:String,val branch:String,val sha:String,val delivery:String,val bodyHash:String) {
    fun summary()="$event · $repository · $branch · commit $sha · delivery $delivery"
}
private fun webhookHex(bytes:ByteArray)=bytes.joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
internal fun newWebhookSecret()=webhookHex(ByteArray(32).also(java.security.SecureRandom()::nextBytes))
internal fun webhookSignature(secret:String,body:ByteArray):String =
    "sha256="+webhookHex(Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(secret.toByteArray(),"HmacSHA256"))}.doFinal(body))
internal fun verifiedWebhook(rule:WebhookRule,secret:String,headers:Map<String,String>,body:ByteArray):VerifiedWebhook? {
    require(secret.matches(Regex("[a-f0-9]{64}")) && body.size in 1..262144)
    val signature=headers["x-hub-signature-256"].orEmpty()
    require(signature.matches(Regex("sha256=[a-f0-9]{64}")) &&
        MessageDigest.isEqual(signature.toByteArray(),webhookSignature(secret,body).toByteArray())) {"Webhook signature mismatch."}
    val delivery=headers["x-github-delivery"].orEmpty()
    require(delivery.matches(Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")))
    val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString()
    val payload=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid webhook JSON.")
    val repo=payload["repository"] as? Map<*,*> ?:error("Webhook repository missing.")
    require(repo["full_name"]==rule.repository)
    val event=headers["x-github-event"].orEmpty()
    if(event=="ping")return null
    require(event==rule.event)
    val sha=when(event) {
        "push"->{
            require(payload["ref"]=="refs/heads/"+rule.branch && payload["deleted"]==false)
            payload["after"] as? String ?:error("Push commit missing.")
        }
        else->{
            require(payload["action"]=="completed")
            val run=payload["workflow_run"] as? Map<*,*> ?:error("Workflow run missing.")
            require(run["head_branch"]==rule.branch && run["status"]=="completed" && run["conclusion"] in setOf("failure","timed_out"))
            require((run["head_repository"] as? Map<*,*>)?.get("full_name")==rule.repository) {"Workflow run is not on selected repository."}
            run["head_sha"] as? String ?:error("Workflow commit missing.")
        }
    }
    require(sha.matches(Regex("[a-f0-9]{40}")) && sha.any{it!='0'})
    return VerifiedWebhook(event,rule.repository,rule.branch,sha,delivery.lowercase(java.util.Locale.ROOT),contentId(body))
}
internal fun webhookReplayKeys(secret:String,event:VerifiedWebhook):Pair<String,String> {
    val scope=contentId(secret.toByteArray())
    // GitHub signs the payload, not delivery and event headers. Refuse repeated authenticated bytes even with a substituted delivery ID.
    return "body-"+contentId((scope+"\u0000"+event.bodyHash).toByteArray()) to
        "delivery-"+contentId((scope+"\u0000"+event.delivery).toByteArray())
}
internal class WebhookLoopbackServer(port:Int,private val rule:WebhookRule,private val secret:String):Closeable {
    init {require(port in 1024..65535 && secret.matches(Regex("[a-f0-9]{64}")))}
    private val server=ServerSocket().apply{bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127,0,0,1)),port),4);soTimeout=500}
    val address get()="http://127.0.0.1:"+server.localPort+"/webhook"
    @Volatile private var closed=false
    @Volatile private var active:Socket?=null
    private fun line(input:InputStream,deadline:Long,budget:IntArray):String {
        val bytes=ByteArrayOutputStream()
        while(bytes.size()<=4096) {
            require(System.nanoTime()<deadline)
            val value=input.read();require(value>=0 && --budget[0]>=0)
            if(value==13){require(input.read()==10 && --budget[0]>=0);return bytes.toString("US-ASCII")}
            require(value in 32..126 || value==9);bytes.write(value)
        }
        error("HTTP header too long.")
    }
    private fun read(peer:Socket):Pair<Int,VerifiedWebhook?> {
        val input=BufferedInputStream(peer.getInputStream());val deadline=System.nanoTime()+10_000_000_000L;val budget=intArrayOf(16000)
        require(line(input,deadline,budget)=="POST /webhook HTTP/1.1")
        val headers=linkedMapOf<String,String>()
        while(true) {
            val current=line(input,deadline,budget);if(current.isEmpty())break
            require(':' in current)
            val key=current.substringBefore(':').lowercase(java.util.Locale.ROOT)
            require(key.matches(Regex("[a-z0-9-]{1,80}")) && key !in headers)
            headers[key]=current.substringAfter(':').trim()
        }
        if(headers["host"] !in setOf("localhost:"+server.localPort,"127.0.0.1:"+server.localPort) || headers["origin"]!=null)return 403 to null
        require(headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(java.util.Locale.ROOT)=="application/json")
        require(headers["transfer-encoding"]==null && headers["content-encoding"]==null)
        val length=headers["content-length"]?.takeIf{it.matches(Regex("[0-9]{1,6}"))}?.toIntOrNull() ?:error("Length missing.")
        require(length in 1..262144)
        val bytes=ByteArray(length);var offset=0
        while(offset<length){require(System.nanoTime()<deadline);val count=input.read(bytes,offset,length-offset);require(count>0);offset+=count}
        return try {
            val event=verifiedWebhook(rule,secret,headers,bytes)
            if(event==null)200 to null else 202 to event
        }catch(_:Exception){403 to null}finally{bytes.fill(0)}
    }
    private fun respond(peer:Socket,status:Int) {
        val reason=when(status){200->"OK";202->"Accepted";403->"Forbidden";409->"Conflict";503->"Unavailable";else->"Bad Request"}
        peer.getOutputStream().apply{write(("HTTP/1.1 $status $reason\r\nContent-Length: 0\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n").toByteArray());flush()}
    }
    fun receive(seconds:Int=300,checkActive:()->Unit={},accept:(VerifiedWebhook)->Boolean):VerifiedWebhook {
        val deadline=System.nanoTime()+seconds.coerceIn(1,300)*1_000_000_000L;var count=0
        try {
            while(!closed && count<64 && System.nanoTime()<deadline) {
                checkActive()
                val socket=try{server.accept()}catch(_:SocketTimeoutException){continue}
                active=socket;count++
                if(closed){socket.close();break}
                try { socket.use{peer->
                    peer.soTimeout=5000
                    val (status,event)=try{read(peer)}catch(_:Exception){400 to null}
                    if(event==null){respond(peer,status);return@use}
                    val accepted=try{accept(event)}catch(_:Exception){respond(peer,503);return@use}
                    if(!accepted){respond(peer,409);return@use}
                    // Persist delivery before acknowledgement and never dispatch more than one event.
                    runCatching{respond(peer,202)}
                    return event
                } }catch(_:IOException){}finally{active=null}
            }
            error("No authenticated matching new webhook before listener ended.")
        }finally{close()}
    }
    override fun close(){closed=true;runCatching{active?.close()};runCatching{server.close()}}
}
