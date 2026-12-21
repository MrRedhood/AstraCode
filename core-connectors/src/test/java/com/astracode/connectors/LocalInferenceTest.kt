package com.astracode.connectors

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import kotlin.test.*

class LocalInferenceTest {
    @Test fun localStreamingNeverSendsAKeyAndRejectsRedirects() {
        MockWebServer().use { server ->
            server.start()
            val transport = AiProviderTransport()
            LocalModelRuntime.start = { server.port }
            try {
                for ((model, provider) in listOf("qwen2.5-coder:1.5b" to AiProvider.QWEN_LOCAL,
                    "deepseek-r1:1.5b" to AiProvider.DEEPSEEK_LOCAL)) {
                    val adapter = AiProviderAdapters.forProvider(provider)
                    server.enqueue(MockResponse().setHeader("Content-Type","text/event-stream")
                        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
                    val payload = JSONObject().put("model",model)
                    val result = transport.stream(adapter.streamingUrl(),"",provider,payload,{})
                    assertEquals("OK",result.text)
                    val request = server.takeRequest()
                    assertEquals("/v1/chat/completions",request.path)
                    assertNull(request.getHeader("Authorization"))
                    server.enqueue(MockResponse().setResponseCode(302).setHeader("Location","https://example.org"))
                    assertFailsWith<AiProviderRequestException> { transport.getJson(adapter.modelCatalogUrl(),"",provider) }
                    server.takeRequest()
                    assertFailsWith<IllegalArgumentException> {
                        transport.stream("https://example.org/v1/chat/completions","",provider,payload,{})
                    }
                }
            } finally { LocalModelRuntime.start = null }
        }
    }
}
