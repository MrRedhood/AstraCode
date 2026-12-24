package com.astracode.connectors

import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject

/** All requests below use disposable loopback peers and synthetic keys. The peer
 * must remain open until cancellation and managed lease cleanup are actually complete. */
class AiCancellationTransportTest {
    @Test fun cancelsLivePartialSseWithoutWaitingForPeerEofAndKeepsKnownUsage(){
        val transport=AiProviderTransport()
        val observed=CountDownLatch(1)
        val events=Collections.synchronizedList(mutableListOf<AiStreamEvent>())
        val wire=frames(
            """{"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":2}}""",
            """{"choices":[{"delta":{"content":"Partial"}}]}"""
        )
        withHeldPeer(wire,transport,request={
            assertFailsWith<AiRequestCancelledException>{
                transport.stream(it,"synthetic-local-only-key",AiProvider.OPENROUTER,JSONObject(),{event->
                    events.add(event)
                    if(event is AiStreamEvent.TextDelta) observed.countDown()
                })
            }
        },ready={assertTrue(observed.await(5,TimeUnit.SECONDS),"Partial text did not arrive before cancellation")})
        assertEquals("Partial",events.filterIsInstance<AiStreamEvent.TextDelta>().single().text)
        val metered=events.filterIsInstance<AiStreamEvent.Usage>().single().usage
        assertEquals(7L,metered.inputTokens)
        assertEquals(2L,metered.outputTokens)
    }

    @Test fun cancelsModelCatalogueBodyBeforePeerFinishes(){
        val transport=AiProviderTransport()
        withHeldPeer("""{"data":[""",transport,request={
            assertFailsWith<AiRequestCancelledException>{
                transport.getJson(it,"synthetic-local-only-key",AiProvider.OPENROUTER)
            }
        },ready={Thread.sleep(100)})
    }

    @Test fun cancelledOperationDoesNotDispatchOrCreateLease(){
        MockWebServer().use{server->
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val transport=AiProviderTransport()
            val before=AstraOfflineNetwork.activeExternalCount
            transport.cancelActiveRequests()
            assertFailsWith<AiRequestCancelledException>{
                transport.stream(server.url("/fixture").newBuilder().host("127.0.0.1").build().toString(),"synthetic-local-only-key",AiProvider.OPENROUTER,JSONObject(),{})
            }
            assertEquals(0,server.requestCount)
            assertEquals(before,AstraOfflineNetwork.activeExternalCount)
        }
    }

    @Test fun refusesRedirectWithoutSendingCredentialOrRequestToAnotherPeer(){
        MockWebServer().use{target->
            target.start(InetAddress.getByName("127.0.0.1"),0)
            MockWebServer().use{source->
                source.start(InetAddress.getByName("127.0.0.1"),0)
                source.enqueue(MockResponse().setResponseCode(302).setHeader("Location",target.url("/other").newBuilder().host("127.0.0.1").build().toString()))
                val transport=AiProviderTransport()
                val error=assertFailsWith<AiProviderRequestException>{
                    transport.stream(source.url("/fixture").newBuilder().host("127.0.0.1").build().toString(),"synthetic-local-only-key",AiProvider.OPENROUTER,JSONObject(),{})
                }
                assertEquals(302,error.statusCode)
                assertEquals(1,source.requestCount)
                assertEquals("Bearer synthetic-local-only-key",source.takeRequest(2,TimeUnit.SECONDS)?.getHeader("Authorization"))
                assertEquals(0,target.requestCount)
            }
        }
    }

    @Test fun doesNotReplayAnAlreadyDispatchedPostEvenFor503RetryAfterZero(){
        MockWebServer().use{server->
            server.start(InetAddress.getByName("127.0.0.1"),0)
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After","0")
                .setBody("""{"error":{"code":"server_error","message":"Synthetic outage"}}"""))
            server.enqueue(MockResponse().setBody(frames("""{"choices":[{"delta":{"content":"Unrequested repeat"},"finish_reason":"stop"}]}""","[DONE]")))
            val transport=AiProviderTransport()
            val error=assertFailsWith<AiProviderRequestException>{
                transport.stream(server.url("/fixture").newBuilder().host("127.0.0.1").build().toString(),"synthetic-local-only-key",AiProvider.OPENROUTER,JSONObject(),{})
            }
            assertEquals(503,error.statusCode)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun catalogue503ZeroDelayDoesNotSilentlyReplayEither(){
        MockWebServer().use{server->
            server.start(InetAddress.getByName("127.0.0.1"),0)
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After","0")
                .setBody("""{"error":{"code":"server_error"}}"""))
            server.enqueue(MockResponse().setBody("""{"data":[]}"""))
            val transport=AiProviderTransport()
            val url=server.url("/fixture").newBuilder().host("127.0.0.1").build().toString()
            val error=assertFailsWith<AiProviderRequestException>{
                transport.getJson(url,"synthetic-local-only-key",AiProvider.OPENROUTER)
            }
            assertEquals(503,error.statusCode)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun refusesUrlEmbeddedCredentialBeforeAnyLocalDispatch(){
        MockWebServer().use{server->
            server.start(InetAddress.getByName("127.0.0.1"),0)
            val before=AstraOfflineNetwork.activeExternalCount
            val url="http://embedded:credential@127.0.0.1:"+server.port+"/fixture"
            assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().getJson(url,"synthetic-local-only-key",AiProvider.OPENROUTER)
            }
            assertEquals(0,server.requestCount)
            assertEquals(before,AstraOfflineNetwork.activeExternalCount)
        }
    }

    private fun frames(vararg entries:String)=entries.joinToString(""){"data: "+it+"\n\n"}

    private fun withHeldPeer(wire:String,transport:AiProviderTransport,request:(String)->Unit,ready:()->Unit){
        val listen=ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
        val release=CountDownLatch(1)
        val sent=CountDownLatch(1)
        val workers=Executors.newFixedThreadPool(3)
        try{
            listen.soTimeout=10000
            val server=workers.submit {
                listen.accept().use{socket->
                    socket.soTimeout=10000
                    consumeRequest(socket.getInputStream())
                    val bytes=wire.toByteArray(StandardCharsets.UTF_8)
                    val out=socket.getOutputStream()
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n"+
                        "Transfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n"+
                        bytes.size.toString(16)+"\r\n").toByteArray(StandardCharsets.US_ASCII))
                    out.write(bytes);out.write("\r\n".toByteArray(StandardCharsets.US_ASCII));out.flush()
                    sent.countDown()
                    release.await(20,TimeUnit.SECONDS)
                }
            }
            val before=AstraOfflineNetwork.activeExternalCount
            val client=workers.submit {request("http://127.0.0.1:"+listen.localPort+"/fixture")}
            assertTrue(sent.await(5,TimeUnit.SECONDS))
            ready()
            // Both the initiating cancellation and the in-flight request must finish
            // before the peer closes. Releasing the server earlier masks the deadlock.
            workers.submit {transport.cancelActiveRequests()}.get(2,TimeUnit.SECONDS)
            client.get(5,TimeUnit.SECONDS)
            assertEquals(before,AstraOfflineNetwork.activeExternalCount)
            release.countDown()
            server.get(5,TimeUnit.SECONDS)
        }finally{
            release.countDown();listen.close();workers.shutdownNow()
        }
    }

    private fun consumeRequest(input:InputStream){
        val headers=StringBuilder()
        while(!headers.endsWith("\r\n\r\n")){
            val c=input.read();check(c>=0&&headers.length<16384);headers.append(c.toChar())
        }
        val count=Regex("(?im)^Content-Length:[ \\t]*(\\d+)\\r?$").find(headers)?.groupValues?.get(1)?.toInt()?:0
        require(count in 0..10000)
        repeat(count){check(input.read()>=0)}
    }
}
