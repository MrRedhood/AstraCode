package com.astracode.connectors

import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
        val server=ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
        server.soTimeout=5000
        val worker=Executors.newSingleThreadExecutor()
        val served=worker.submit(java.util.concurrent.Callable{
            server.accept().use{socket->
                socket.soTimeout=5000
                val reader=socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                val request=requireNotNull(reader.readLine())
                assertTrue(request,request.startsWith("GET /rate "))
                var headers=0
                while(true){
                    val line=requireNotNull(reader.readLine())
                    if(line.isEmpty())break
                    require(++headers<=64&&line.length<=8192)
                }
                val body="""{"error":{"code":"rate_limit","message":"slow down"}}""".toByteArray(Charsets.UTF_8)
                val header="HTTP/1.1 429 Too Many Requests\r\nRetry-After: 60\r\nContent-Type: application/json\r\nContent-Length: "+body.size+"\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().apply{write(header.toByteArray(Charsets.US_ASCII));write(body);flush()}
            }
            true
        })
        try{
            val before=System.currentTimeMillis()
            val error=runCatching{AiProviderTransport().getJson("http://127.0.0.1:"+server.localPort+"/rate","fixture",AiProvider.OPENAI)}.exceptionOrNull() as AiProviderRequestException
            assertTrue(served.get(5,TimeUnit.SECONDS))
            assertEquals(429,error.statusCode);assertTrue(error.initialHttpFailure)
            assertTrue(requireNotNull(error.retryAfterAt)>=before+60000)
        }finally{server.close();worker.shutdownNow()}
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
