package com.astracode.connectors

import kotlin.test.*

class ChatEndpointsTest {
    @Test fun webProvidersAreSeparateFromCredentialedApiEndpoints() {
        assertTrue(AiProvider.entries.none { it.id.endsWith("-local") })
        assertFailsWith<IllegalArgumentException> { AiProviderAdapters.forProvider(AiProvider.QWEN).authenticationHeaders("") }
    }
    @Test fun additionalProvidersUseTheChatProtocol() {
        mapOf(
            AiProvider.DEEPSEEK to "https://api.deepseek.com",
            AiProvider.GROQ to "https://api.groq.com/openai/v1",
            AiProvider.MISTRAL to "https://api.mistral.ai/v1",
            AiProvider.XAI to "https://api.x.ai/v1",
            AiProvider.CEREBRAS to "https://api.cerebras.ai/v1",
            AiProvider.NVIDIA to "https://integrate.api.nvidia.com/v1",
        ).forEach { (provider, base) ->
            val api = AiProviderAdapters.forProvider(provider)
            assertEquals("$base/models", api.modelCatalogUrl())
            assertEquals("$base/chat/completions", api.streamingUrl())
            assertEquals("Bearer sample", api.authenticationHeaders("sample")["Authorization"])
            val stream = AiStreamAccumulator(provider)
            stream.accept("""{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""") {}
            assertEquals("OK", stream.result().text)
        }
    }

    @Test fun chatLimitsAndDraftFilteringMatchTheProvider() {
        assertEquals("max_completion_tokens", AiProvider.CEREBRAS.chatTokenLimitField)
        assertEquals("max_tokens", AiProvider.NVIDIA.chatTokenLimitField)
        for (prefix in listOf("nvapi-", "csk-")) {
            val sample = prefix + "x".repeat(32)
            val filtered = AiSecretRedactor.redactWorkspaceSnapshot("please omit " + sample)
            assertTrue(filtered.writeProtected)
            assertFalse(filtered.content.contains(sample))
        }
    }

    @Test fun pastedChatEndpointAlsoLoadsCatalog() {
        val api = AiProviderAdapters.forProvider(AiProvider.OPENAI_COMPATIBLE)
        assertEquals("https://example.org/v1/models", api.modelCatalogUrl("https://example.org/v1/chat/completions/"))
        assertEquals("https://example.org/v1/chat/completions", api.streamingUrl("https://example.org/v1/models"))
    }

    @Test fun workersRequireExplicitValidRoutes() {
        assertFailsWith<IllegalArgumentException> { AiWorker("Review", AiProvider.GROQ, "") }
        assertFailsWith<IllegalArgumentException> {
            AiWorker("Review", AiProvider.OPENAI_COMPATIBLE, "test", "http://example.org")
        }
        val report = AiAgentRunReport("Cancelled", AiWorkspaceProposal("", listOf()), listOf(), emptySet(), listOf())
        assertFalse(report.succeeded)
    }
}
