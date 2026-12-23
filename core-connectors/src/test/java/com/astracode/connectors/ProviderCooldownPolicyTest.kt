package com.astracode.connectors

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.Assert.*
import org.junit.Test

class ProviderCooldownPolicyTest{
    @Test fun retryAfterSupportsSecondsAndHttpDateWithoutShortening(){
        val now=1700000000000L
        assertEquals(now+60000,retryAfterEpochMillis("60",now))
        val date=java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now+120000),java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        assertEquals(now+120000,retryAfterEpochMillis(date,now))
        assertNull(retryAfterEpochMillis("unknown",now));assertNull(retryAfterEpochMillis("999999999999999",now))
    }
    @Test fun realHttp429CapturesProviderRetryAfterBeforeAnyStream(){
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/rate"){exchange->
            exchange.responseHeaders.add("Retry-After","60")
            val body="""{"error":{"code":"rate_limit","message":"slow down"}}""".toByteArray()
            exchange.sendResponseHeaders(429,body.size.toLong());exchange.responseBody.use{it.write(body)}
        }
        server.start()
        try{
            val before=System.currentTimeMillis()
            val error=runCatching{AiProviderTransport().getJson("http://127.0.0.1:"+server.address.port+"/rate","fixture",AiProvider.OPENAI)}.exceptionOrNull() as AiProviderRequestException
            assertEquals(429,error.statusCode);assertTrue(error.initialHttpFailure)
            assertTrue(requireNotNull(error.retryAfterAt)>=before+60000)
        }finally{server.stop(0)}
    }
    @Test fun opaqueCacheRoutingKeyIsStableAndWorkspaceIsolated(){
        val salt="a".repeat(64)
        val first=isolatedPromptCacheKey(salt,"workspace-a","gpt-5.1")
        assertEquals(first,isolatedPromptCacheKey(salt,"workspace-a","gpt-5.1"))
        assertNotEquals(first,isolatedPromptCacheKey(salt,"workspace-b","gpt-5.1"))
        assertNotEquals(first,isolatedPromptCacheKey(salt,"workspace-a","gpt-4.1"))
        assertTrue(openAiPromptCacheModel("gpt-5.1"));assertFalse(openAiPromptCacheModel("gpt-5.6"))
        assertFalse(openAiPromptCacheModel("unknown-compatible-model"))
    }
}
