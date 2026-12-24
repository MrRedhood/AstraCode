package com.astracode.connectors

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject

class AiProviderDiagnosticPrivacyTest{
    private val fixtureKey="opaqueFixtureCredential_9842"
    private fun assertPrivate(error:Throwable,url:String){
        val displayed=error.stackTraceToString()
        assertFalse(fixtureKey in displayed)
        assertFalse(url in displayed)
        assertFalse("private-workspace-endpoint" in displayed)
        assertNull(error.cause)
        assertTrue(error.suppressed.isEmpty())
    }
    private fun sse(vararg events:String)=events.joinToString(""){"data: "+it+"\n\n"}
    private fun <T> localServer(run:(MockWebServer,String)->T):T{
        val server=MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"),0)
        val url=server.url("/private-workspace-endpoint/fixture?tenant=opaque").newBuilder().host("127.0.0.1").build().toString()
        return try{run(server,url)}finally{server.shutdown()}
    }

    @Test fun actualHttpErrorNeverEchoesKeyOrEndpointAndKeepsRestriction(){
        localServer{server,url->
            server.enqueue(MockResponse().setResponseCode(503).setBody(
                JSONObject().put("error",JSONObject().put("type","server_error")
                    .put("message","Synthetic quota restriction: "+fixtureKey+" at "+url)).toString()))
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().getJson(url,fixtureKey,AiProvider.OPENAI_COMPATIBLE)
            }
            assertPrivate(failure,url)
            assertEquals(503,failure.statusCode)
            assertTrue(failure.initialHttpFailure)
            assertTrue(restrictedProviderFailure(failure))
            assertFalse(providerOutageFallbackAllowed(failure))
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun actualInitialUnsupportedToolsClassificationDoesNotExposeProviderText(){
        localServer{server,url->
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                JSONObject().put("error",JSONObject().put("message","Tool functions are not supported: "+fixtureKey+" "+url)).toString()))
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,fixtureKey,AiProvider.OPENAI_COMPATIBLE,JSONObject(),{})
            }
            assertPrivate(failure,url)
            assertEquals(400,failure.statusCode);assertTrue(failure.initialHttpFailure)
            assertFalse(restrictedProviderFailure(failure))
            assertTrue(failure.message.orEmpty().contains("tool"))
            assertTrue(failure.message.orEmpty().contains("not supported"))
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun actualStreamErrorReflectionKeepsUsageAndSafeInBandRateClassification(){
        localServer{server,url->
            val error=JSONObject().put("error",JSONObject().put("code",429).put("message",fixtureKey+" "+url))
                .put("usage",JSONObject().put("prompt_tokens",4).put("completion_tokens",2)
                    .put("prompt_tokens_details",JSONObject().put("cached_tokens",12)))
            server.enqueue(MockResponse().setHeader("Content-Type","text/event-stream").setBody(sse(error.toString())))
            val events=mutableListOf<AiStreamEvent>()
            val failure=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,fixtureKey,AiProvider.OPENAI_COMPATIBLE,JSONObject(),{events+=it},AiModelPricing(1.0,2.0,0.1))
            }
            assertPrivate(failure,url)
            assertEquals(429,failure.statusCode);assertFalse(failure.initialHttpFailure)
            assertTrue(restrictedProviderFailure(failure))
            val usage=events.filterIsInstance<AiStreamEvent.Usage>().single().usage
            assertEquals(4L,usage.inputTokens);assertEquals(2L,usage.outputTokens)
            assertNull(usage.cachedInputTokens);assertNull(usage.estimatedCostUsd)
        }
    }

    @Test fun malformedJsonAndUndeclaredMalformedToolNeverReflectRawPayloadOrName(){
        localServer{server,url->
            server.enqueue(MockResponse().setBody("{invalid "+fixtureKey+" "+url))
            val catalogue=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().getJson(url,fixtureKey,AiProvider.OPENAI_COMPATIBLE)
            }
            assertPrivate(catalogue,url)
            val function=JSONObject().put("name",fixtureKey).put("arguments","{")
            val call=JSONObject().put("id","call-fixture").put("function",function)
            val delta=JSONObject().put("tool_calls",org.json.JSONArray().put(call))
            val choice=JSONObject().put("delta",delta).put("finish_reason","tool_calls")
            val frame=JSONObject().put("choices",org.json.JSONArray().put(choice))
            server.enqueue(MockResponse().setHeader("Content-Type","text/event-stream").setBody(sse(frame.toString(),"[DONE]")))
            val events=mutableListOf<AiStreamEvent>()
            val tool=assertFailsWith<AiProviderRequestException>{
                AiProviderTransport().stream(url,fixtureKey,AiProvider.OPENAI_COMPATIBLE,JSONObject(),{events+=it})
            }
            assertPrivate(tool,url)
            assertFalse(events.filterIsInstance<AiStreamEvent.Status>().any{fixtureKey in it.message})
        }
        val invalid="not-a-real-url://private-workspace-endpoint/"+fixtureKey
        val setup=assertFailsWith<AiProviderRequestException>{
            AiProviderTransport().getJson(invalid,fixtureKey,AiProvider.OPENAI_COMPATIBLE)
        }
        assertPrivate(setup,invalid)
    }

    @Test fun cancellationAfterPartialTextWinsEvenWithMalformedTrailingJson(){
        localServer{server,url->
            val tail=sse(
                """{"type":"message_start","message":{"usage":{"input_tokens":5}}}""",
                """{"type":"content_block_delta","delta":{"type":"text_delta","text":"first"}}"""
            )+"data: {\"type\":\""+fixtureKey+" "+url
            server.enqueue(MockResponse().setHeader("Content-Type","text/event-stream").setBody(tail))
            val transport=AiProviderTransport()
            val observed=mutableListOf<AiStreamEvent>()
            val failure=assertFailsWith<AiRequestCancelledException>{
                transport.stream(url,fixtureKey,AiProvider.ANTHROPIC,JSONObject(),{event->
                    observed+=event
                    if(event is AiStreamEvent.TextDelta)transport.cancelActiveRequests()
                })
            }
            assertPrivate(failure,url)
            assertTrue(transport.isCancellationRequested())
            assertEquals("first",observed.filterIsInstance<AiStreamEvent.TextDelta>().single().text)
            assertEquals(5L,observed.filterIsInstance<AiStreamEvent.Usage>().single().usage.inputTokens)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun restrictedFlagRemainsEffectiveEvenIfCredentialMatchesDiagnosticWords(){
        val issue=classifyProviderFailure(AiProvider.OPENAI_COMPATIBLE,
            JSONObject().put("error",JSONObject().put("message","quota")),httpStatus=503)
        val key="quota or billing restriction"
        val safe=redactRequestDiagnostic(issue.message,key,"https://private-workspace-endpoint.example/fixture")
        assertFalse(key in safe)
        val exception=AiProviderRequestException(safe,503,true,initialHttpFailure=true,restrictedFailure=issue.restricted)
        assertTrue(restrictedProviderFailure(exception))
        assertFalse(providerOutageFallbackAllowed(exception))
        assertFalse("[REDACTED]" in redactRequestDiagnostic("[REDACTED]","[REDACTED]",""))
    }
}
