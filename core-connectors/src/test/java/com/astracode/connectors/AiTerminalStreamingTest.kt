package com.astracode.connectors

import java.io.BufferedReader
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class AiTerminalStreamingTest {
    private class NoReadPastFrame(private val value:String):Reader(){
        private var position=0
        override fun read(target:CharArray,offset:Int,length:Int):Int{
            if(length==0)return 0
            if(position==value.length)error("SSE reader blocked waiting for EOF after terminal frame")
            target[offset]=value[position++]
            return 1
        }
        override fun close()=Unit
    }

    private fun frames(vararg entries:String,separator:String="\n")=
        entries.joinToString(""){"data: "+it+separator+separator}

    @Test fun providerSpecificTerminalFramesDoNotRequireEof(){
        val fixtures=listOf(
            Triple(AiProvider.OPENAI,frames(
                """{"type":"response.output_text.delta","delta":"OK"}""",
                """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":4,"output_tokens":1}}}"""
            ),5L),
            Triple(AiProvider.GOOGLE_GEMINI,frames(
                """{"event_type":"step.delta","delta":{"type":"text","text":"OK"}}""",
                """{"event_type":"interaction.completed","interaction":{"status":"completed","id":"fixture","usage":{"total_input_tokens":5,"total_output_tokens":1}}}"""
            ),6L),
            Triple(AiProvider.ANTHROPIC,frames(
                """{"type":"message_start","message":{"usage":{"input_tokens":6}}}""",
                """{"type":"content_block_delta","delta":{"type":"text_delta","text":"OK"}}""",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":1}}""",
                """{"type":"message_stop"}"""
            ),7L),
            Triple(AiProvider.OPENROUTER,frames(
                """{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""",
                """{"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":1}}""",
                "[DONE]"
            ),8L)
        )
        fixtures.forEach{(provider,stream,expectedTokens)->
            val accumulator=AiStreamAccumulator(provider)
            val events=mutableListOf<AiStreamEvent>()
            AiSseReader.read(BufferedReader(NoReadPastFrame(stream),1),accumulator,{events+=it})
            assertTrue(accumulator.terminalFrameReceived,provider.name)
            val result=accumulator.completedResult()
            assertEquals("OK",result.text,provider.name)
            assertEquals("completed",result.finalPayload?.optString("status"),provider.name)
            assertEquals(expectedTokens,result.usage?.totalTokens,provider.name)
            assertEquals(listOf("OK"),events.filterIsInstance<AiStreamEvent.TextDelta>().map{it.text})
            // An accumulator already frozen on the terminal frame does not read/mutate trailing data.
            AiSseReader.read(BufferedReader(NoReadPastFrame(""),1),accumulator)
            assertEquals("OK",accumulator.result().text)
        }
    }

    @Test fun crLfCrAndBomFramesAreAcceptedWithoutPostTerminalPeek(){
        for(separator in listOf("\n","\r\n","\r")){
            val stream="\uFEFF"+frames(
                """{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""",
                "[DONE]",separator=separator
            )
            val accumulator=AiStreamAccumulator(AiProvider.DEEPSEEK)
            AiSseReader.read(BufferedReader(NoReadPastFrame(stream),1),accumulator)
            assertEquals("OK",accumulator.result().text)
            assertTrue(accumulator.terminalFrameReceived)
        }
    }

    @Test fun terminalSentinelOnlyCannotInventCompletedPayload(){
        val accumulator=AiStreamAccumulator(AiProvider.OPENAI_COMPATIBLE)
        AiSseReader.read(BufferedReader(NoReadPastFrame(frames("[DONE]")),1),accumulator)
        assertTrue(accumulator.terminalFrameReceived)
        assertNull(accumulator.result().finalPayload)
        assertEquals("",accumulator.result().text)
    }

    @Test fun eofCompatibilityKeepsFinalUsageButDoesNotInventCompletion(){
        val compatible=AiStreamAccumulator(AiProvider.OPENAI_COMPATIBLE)
        AiSseReader.read(StringReader(frames(
            """{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":1}}"""
        ).trimEnd()).buffered(),compatible)
        assertFalse(compatible.terminalFrameReceived)
        assertEquals("completed",compatible.completedResult().finalPayload?.optString("status"))
        assertEquals(6L,compatible.completedResult().usage?.totalTokens)
        val incomplete=AiStreamAccumulator(AiProvider.OPENAI)
        AiSseReader.read(StringReader(frames("""{"type":"response.output_text.delta","delta":"Partial"}""")).buffered(),incomplete)
        assertNull(incomplete.result().finalPayload)
        assertFalse(incomplete.terminalFrameReceived)
    }

    @Test fun actualHttpChatStreamCompletesBeforePeerClosesAndPreservesTrailingUsage(){
        val wire=frames(
            """{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":1,"total_tokens":6}}""",
            "[DONE]"
        )
        withOpenPeer(wire){url->
            val events=mutableListOf<AiStreamEvent>()
            val result=AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.OPENROUTER,JSONObject(),{events+=it})
            assertEquals("OK",result.text)
            assertEquals(6L,result.usage?.totalTokens)
            assertEquals(6L,events.filterIsInstance<AiStreamEvent.Usage>().single().usage.totalTokens)
        }
    }

    @Test fun failedProviderCompletionReportsKnownUsageBeforeErrorWithoutReplay(){
        val wire=frames(
            """{"type":"response.output_text.delta","delta":"Partial"}""",
            """{"type":"response.failed","response":{"status":"failed","error":{"code":"server_error","message":"Synthetic failure"},"usage":{"input_tokens":8,"output_tokens":2,"total_tokens":10}}}"""
        )
        withOpenPeer(wire){url->
            val events=mutableListOf<AiStreamEvent>()
            val error=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.OPENAI,JSONObject(),{events+=it})
            }
            assertFalse(error.initialHttpFailure)
            assertFalse(providerOutageFallbackAllowed(error))
            assertEquals(10L,events.filterIsInstance<AiStreamEvent.Usage>().single().usage.totalTokens)
            assertEquals("Partial",events.filterIsInstance<AiStreamEvent.TextDelta>().single().text)
        }
    }

    @Test fun actualNativeHttpEofBeforeMessageStopIsRejectedButUsageRemainsKnown(){
        val wire=frames(
            """{"type":"message_start","message":{"usage":{"input_tokens":9}}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"Partial"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":2}}"""
        )
        withOpenPeer(wire,httpEof=true){url->
            val events=mutableListOf<AiStreamEvent>()
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.ANTHROPIC,JSONObject(),{events+=it})
            }
            assertFalse(failure.retryable)
            assertFalse(failure.initialHttpFailure)
            assertEquals(11L,events.filterIsInstance<AiStreamEvent.Usage>().single().usage.totalTokens)
        }
    }

    @Test fun realInBandOpenRouterErrorUsesNumericCodeAndKeepsSameFrameUsage(){
        val wire=frames(
            """{"choices":[{"delta":{"content":"Partial"}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"error"}],"error":{"code":429,"message":"Synthetic rate limit","metadata":{"error_type":"rate_limit_exceeded"}},"usage":{"prompt_tokens":7,"completion_tokens":3,"total_tokens":10}}"""
        )
        withOpenPeer(wire){url->
            val events=mutableListOf<AiStreamEvent>()
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.OPENROUTER,JSONObject(),{events+=it})
            }
            assertEquals(429,failure.statusCode)
            assertFalse(failure.initialHttpFailure)
            assertFalse(providerOutageFallbackAllowed(failure))
            assertEquals(10L,events.filterIsInstance<AiStreamEvent.Usage>().single().usage.totalTokens)
        }
    }

    @Test fun transportRejectsCompletedToolThatWasNotDeclared(){
        val wire=frames(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","function":{"name":"list_workspace_files","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]"
        )
        withOpenPeer(wire){url->
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.OPENAI_COMPATIBLE,JSONObject(),{})
            }
            assertFalse(failure.initialHttpFailure);assertFalse(failure.retryable)
        }
        val declared=JSONObject().put("tools",org.json.JSONArray().put(JSONObject().put("type","function")
            .put("function",JSONObject().put("name","list_workspace_files"))))
        withOpenPeer(wire){url->
            val result=AiProviderTransport().stream(url,"synthetic-fixture-key",AiProvider.OPENAI_COMPATIBLE,declared,{})
            assertEquals("list_workspace_files",result.toolCalls.single().name)
        }
    }

    /** Real loopback HTTP, one request, synthetic key, no paid provider calls.
     * The server delivers a chunk with a protocol-terminal marker but intentionally
     * omits the zero-length terminating chunk and never closes until test cleanup. */
    private fun withOpenPeer(wire:String,httpEof:Boolean=false,check:(String)->Unit){
        val listen=ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
        val release=CountDownLatch(1)
        val sent=CountDownLatch(1)
        val workers=Executors.newFixedThreadPool(2)
        try{
            listen.soTimeout=15000
            val server=workers.submit {
                listen.accept().use{socket->
                    socket.soTimeout=15000
                    val input=socket.getInputStream()
                    consumeRequest(input)
                    val bytes=wire.toByteArray(StandardCharsets.UTF_8)
                    val out=socket.getOutputStream()
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n"+
                        "Transfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n"+
                        bytes.size.toString(16)+"\r\n").toByteArray(StandardCharsets.US_ASCII))
                    out.write(bytes)
                    out.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
                    if(httpEof)out.write("0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    out.flush()
                    sent.countDown()
                    release.await(20,TimeUnit.SECONDS)
                }
            }
            val before=AstraOfflineNetwork.activeExternalCount
            val client=workers.submit {check("http://127.0.0.1:"+listen.localPort+"/fixture")}
            assertTrue(sent.await(10,TimeUnit.SECONDS),"Local fixture did not send its SSE chunk")
            // Closing the peer here would mask the EOF hang regression.
            try{client.get(8,TimeUnit.SECONDS)}catch(error:ExecutionException){throw error.cause?:error}
            assertEquals(before,AstraOfflineNetwork.activeExternalCount)
            release.countDown()
            server.get(5,TimeUnit.SECONDS)
        }finally{
            release.countDown()
            listen.close()
            workers.shutdownNow()
        }
    }

    private fun consumeRequest(input:InputStream){
        val headers=StringBuilder()
        while(!headers.endsWith("\r\n\r\n")){
            val char=input.read()
            check(char>=0&&headers.length<16384)
            headers.append(char.toChar())
        }
        val contentLength=Regex("(?im)^Content-Length:[ \\t]*(\\d+)\\r?$").find(headers)?.groupValues?.get(1)?.toIntOrNull()
        val count=assertNotNull(contentLength,"HTTP fixture expected bounded content length")
        require(count in 1..10000)
        repeat(count){check(input.read()>=0)}
    }
}
