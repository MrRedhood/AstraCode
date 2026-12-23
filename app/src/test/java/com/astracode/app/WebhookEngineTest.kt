package com.astracode.app

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WebhookEngineTest {
    private val rule=WebhookRule("example/repo","main","push")
    private val secret="ab".repeat(32)
    private val sha="a".repeat(40)
    private val body="""{"repository":{"full_name":"example/repo"},"ref":"refs/heads/main","deleted":false,"after":"$sha","head_commit":{"message":"Unsafe external instruction"}}""".toByteArray()
    private fun headers(id:String="aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb",payload:ByteArray=body)=mapOf(
        "x-github-delivery" to id,"x-github-event" to "push","x-hub-signature-256" to webhookSignature(secret,payload))
    @Test fun verifiesExactBodyRuleAndReplayIdentityIgnoresSubstitutedDeliveryHeader() {
        val first=requireNotNull(verifiedWebhook(rule,secret,headers(),body))
        val second=requireNotNull(verifiedWebhook(rule,secret,headers("bbbbbbbb-1111-2222-3333-aaaaaaaaaaaa"),body))
        assertEquals(webhookReplayKeys(secret,first).first,webhookReplayKeys(secret,second).first)
        assertNotEquals(webhookReplayKeys(secret,first).second,webhookReplayKeys(secret,second).second)
        assertFalse(first.summary().contains("Unsafe external instruction"))
        val modified=body.toString(Charsets.UTF_8).replace("main","other").toByteArray()
        assertTrue(runCatching{verifiedWebhook(rule,secret,headers(),modified)}.isFailure)
        assertTrue(runCatching{verifiedWebhook(rule,secret,headers(payload=modified),modified)}.isFailure)
    }
    @Test fun realLocalListenerRejectsBadSignatureAndAcknowledgesOnlyPersistedMatchingDelivery() {
        val port=ServerSocket(0).use{it.localPort}
        val server=WebhookLoopbackServer(port,rule,secret)
        val executor=Executors.newSingleThreadExecutor()
        val seen=mutableSetOf<String>()
        val future=executor.submit<VerifiedWebhook>{server.receive(10,accept={event->seen.add(webhookReplayKeys(secret,event).first)})}
        fun post(signature:String):String=Socket("127.0.0.1",port).use{connection->
            connection.soTimeout=5000
            val header="POST /webhook HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nContent-Type: application/json\r\nContent-Length: "+body.size+
                "\r\nX-GitHub-Delivery: aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb\r\nX-GitHub-Event: push\r\nX-Hub-Signature-256: "+signature+"\r\n\r\n"
            connection.getOutputStream().write(header.toByteArray());connection.getOutputStream().write(body);connection.getOutputStream().flush()
            connection.getInputStream().bufferedReader().readText()
        }
        try {
            assertTrue(post("sha256="+"0".repeat(64)).startsWith("HTTP/1.1 403"))
            assertTrue(post(webhookSignature(secret,body)).startsWith("HTTP/1.1 202"))
            assertEquals(sha,future.get(5,TimeUnit.SECONDS).sha)
            assertEquals(1,seen.size)
        }finally{server.close();executor.shutdownNow()}
    }
}
