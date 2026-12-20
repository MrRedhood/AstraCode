package com.astracode.connectors

import java.net.URI

/**
 * Provider-specific endpoint and authentication information.
 *
 * Request-body formats remain in the gateway because each API has a different
 * conversation/tool protocol. This adapter keeps routing and credentials in
 * one place so adding a provider does not require changing the HTTP transport.
 */
internal data class AiProviderAdapter(
    val provider: AiProvider,
    private val modelCatalogEndpoint: String?,
    private val streamingEndpoint: String?,
    private val apiKeyHeader: String,
    private val apiKeyPrefix: String = "",
    private val extraHeaders: Map<String, String> = emptyMap(),
    private val customEndpoint: Boolean = false,
) {
    fun validateBaseUrl(customBaseUrl: String): String {
        require(customEndpoint) { provider.displayName + " does not use a custom endpoint" }
        return validateCustomBaseUrl(customBaseUrl)
    }

    fun modelCatalogUrl(customBaseUrl: String = ""): String =
        customEndpointUrl(customBaseUrl, "models")
            ?: modelCatalogEndpoint
            ?: throw IllegalStateException(provider.displayName + " has no model catalogue endpoint")

    fun streamingUrl(customBaseUrl: String = ""): String =
        customEndpointUrl(customBaseUrl, "chat/completions")
            ?: streamingEndpoint
            ?: throw IllegalStateException(provider.displayName + " has no streaming endpoint")

    fun authenticationHeaders(apiKey: String): Map<String, String> {
        if (provider.onDevice) return emptyMap()
        require(apiKey.isNotBlank()) { "An API key is required for " + provider.displayName }
        return buildMap {
            put(apiKeyHeader, apiKeyPrefix + apiKey)
            putAll(extraHeaders)
        }
    }

    private fun customEndpointUrl(baseUrl: String, suffix: String): String? {
        if (!customEndpoint) return null
        val base = validateCustomBaseUrl(baseUrl)
        return appendEndpoint(base, suffix)
    }

    companion object {
        private fun validateCustomBaseUrl(value: String): String {
            require(value.isNotBlank() && value.length <= MAX_CUSTOM_URL_CHARS) {
                "Enter the OpenAI-compatible HTTPS API base URL"
            }
            val uri = try {
                URI(value.trim())
            } catch (error: Exception) {
                throw IllegalArgumentException("The custom API base URL is invalid", error)
            }
            require(
                uri.scheme?.equals("https", ignoreCase = true) == true &&
                    !uri.host.isNullOrBlank() &&
                    uri.userInfo == null &&
                    uri.query == null &&
                    uri.fragment == null,
            ) {
                "The custom API base URL must use HTTPS and cannot contain credentials, query, or fragment"
            }
            return value.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models")
        }

        private fun appendEndpoint(baseUrl: String, suffix: String): String {
            val base = baseUrl.trimEnd('/')
            return if (base.endsWith("/" + suffix)) base else "$base/$suffix"
        }

        private const val MAX_CUSTOM_URL_CHARS = 2_048
    }
}

internal val AiProvider.chatTokenLimitField: String
    get() = if (this == AiProvider.CEREBRAS) "max_completion_tokens" else "max_tokens"

internal object AiProviderAdapters {
    private const val ANTHROPIC_API_VERSION = "2026-10-21"

    private fun chatApi(provider: AiProvider, base: String) = provider to AiProviderAdapter(
        provider, "$base/models", "$base/chat/completions", "Authorization", "Bearer ",
    )

    private val adapters = mapOf(
        chatApi(AiProvider.QWEN_LOCAL, "http://127.0.0.1:11434/v1"),
        chatApi(AiProvider.DEEPSEEK_LOCAL, "http://127.0.0.1:11434/v1"),
        AiProvider.QWEN to AiProviderAdapter(AiProvider.QWEN, null, null, "Authorization", "Bearer ", customEndpoint = true),
        chatApi(AiProvider.DEEPSEEK, "https://api.deepseek.com"),
        chatApi(AiProvider.GROQ, "https://api.groq.com/openai/v1"),
        chatApi(AiProvider.MISTRAL, "https://api.mistral.ai/v1"),
        chatApi(AiProvider.XAI, "https://api.x.ai/v1"),
        chatApi(AiProvider.CEREBRAS, "https://api.cerebras.ai/v1"),
        chatApi(AiProvider.NVIDIA, "https://integrate.api.nvidia.com/v1"),
        AiProvider.OPENAI to AiProviderAdapter(
            provider = AiProvider.OPENAI,
            modelCatalogEndpoint = "https://api.openai.com/v1/models",
            streamingEndpoint = "https://api.openai.com/v1/responses",
            apiKeyHeader = "Authorization",
            apiKeyPrefix = "Bearer ",
        ),
        AiProvider.GOOGLE_GEMINI to AiProviderAdapter(
            provider = AiProvider.GOOGLE_GEMINI,
            modelCatalogEndpoint = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000",
            streamingEndpoint = "https://generativelanguage.googleapis.com/v1beta/interactions",
            apiKeyHeader = "x-goog-api-key",
        ),
        AiProvider.ANTHROPIC to AiProviderAdapter(
            provider = AiProvider.ANTHROPIC,
            modelCatalogEndpoint = "https://api.anthropic.com/v1/models?limit=1000&lifecycle=active",
            streamingEndpoint = "https://api.anthropic.com/v1/messages",
            apiKeyHeader = "x-api-key",
            extraHeaders = mapOf("anthropic-version" to ANTHROPIC_API_VERSION),
        ),
        AiProvider.OPENROUTER to AiProviderAdapter(
            provider = AiProvider.OPENROUTER,
            modelCatalogEndpoint = "https://openrouter.ai/api/v1/models",
            streamingEndpoint = "https://openrouter.ai/api/v1/chat/completions",
            apiKeyHeader = "Authorization",
            apiKeyPrefix = "Bearer ",
        ),
        AiProvider.OPENAI_COMPATIBLE to AiProviderAdapter(
            provider = AiProvider.OPENAI_COMPATIBLE,
            modelCatalogEndpoint = null,
            streamingEndpoint = null,
            apiKeyHeader = "Authorization",
            apiKeyPrefix = "Bearer ",
            customEndpoint = true,
        ),
    )

    fun forProvider(provider: AiProvider): AiProviderAdapter =
        adapters[provider] ?: throw IllegalArgumentException(
            "No provider adapter is registered for " + provider.displayName,
        )

}
