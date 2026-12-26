package com.astracode.app

import com.astracode.connectors.AiModelCapabilities
import com.astracode.connectors.AiProvider
import org.junit.Assert.*
import org.junit.Test

class ChatThinkingTest {
    @Test fun explicitGuidanceIsTinyAndDisabledPathIsByteIdentical(){
        val request="Hi \n🙂"
        assertEquals(request,withChatThinkingGuidance(request,false))
        val guided=withChatThinkingGuidance(request,true)
        assertEquals(request+"\n\n"+CHAT_THINKING_GUIDANCE,guided)
        assertTrue(CHAT_THINKING_GUIDANCE.length<=400)
        assertTrue(CHAT_THINKING_GUIDANCE.contains("no private reasoning"))
    }

    @Test fun documentedFamiliesAndExactNativeCapabilityDisableGuidance(){
        val cases=listOf(
            AiProvider.OPENAI to "o3-mini",
            AiProvider.OPENAI to "gpt-6.3-astra",
            AiProvider.GOOGLE_GEMINI to "gemini-2.5-flash",
            AiProvider.ANTHROPIC to "claude-sonnet-4-6",
            AiProvider.DEEPSEEK to "deepseek-reasoner",
            AiProvider.QWEN to "qwen3.5-plus",
            AiProvider.OPENROUTER to "openai/gpt-oss-120b",
            AiProvider.GROQ to "qwen/qwen3-32b",
            AiProvider.MISTRAL to "magistral-small",
            AiProvider.XAI to "grok-4.7",
            AiProvider.CEREBRAS to "gpt-oss-120b"
        )
        for((provider,model) in cases){
            val availability=chatThinkingAvailability(ChatRoute(provider,model),null)
            assertEquals("$provider / $model",ChatThinkingAvailability.NATIVE,availability)
            assertFalse(availability.canToggle)
        }
        val custom=ChatRoute(AiProvider.OPENAI_COMPATIBLE,"aliased-model")
        val native=AiModelCapabilities(custom.provider,custom.model,custom.model,supportedParameters=setOf("reasoning_effort"))
        assertEquals(ChatThinkingAvailability.NATIVE,chatThinkingAvailability(custom,native))
        assertEquals(ChatThinkingAvailability.UNKNOWN,chatThinkingAvailability(custom,native.copy(modelId="other")))
        assertEquals(ChatThinkingAvailability.UNKNOWN,chatThinkingAvailability(custom,native.copy(provider=AiProvider.OPENAI)))
    }

    @Test fun unknownOrOrdinaryModelsAreHonestAndRoutePreferenceNeverCrossesEndpoints(){
        assertEquals(ChatThinkingAvailability.PROMPT_ONLY,chatThinkingAvailability(ChatRoute(AiProvider.OPENAI,"gpt-4.1"),null))
        assertEquals(ChatThinkingAvailability.UNKNOWN,chatThinkingAvailability(ChatRoute(AiProvider.QWEN,"qwen3-vl-8b-instruct"),null))
        assertEquals(ChatThinkingAvailability.UNKNOWN,chatThinkingAvailability(ChatRoute(AiProvider.XAI,"grok-4-fast-non-reasoning"),null))
        val custom=ChatRoute(AiProvider.OPENAI_COMPATIBLE,"o3")
        assertEquals(ChatThinkingAvailability.UNKNOWN,chatThinkingAvailability(custom,null))
        assertTrue(chatThinkingAvailability(custom,null).canToggle)
        assertEquals(ChatThinkingAvailability.CHECKING,chatThinkingAvailability(custom,null,checked=false))
        assertEquals(ChatThinkingAvailability.COMPARISON,chatThinkingAvailability(custom,null,comparing=true))
        assertEquals(ChatThinkingAvailability.CHOOSE_MODEL,chatThinkingAvailability(custom.copy(model=""),null))
        val a=chatThinkingPreferenceKey(custom,"https://one.example.com/v1")
        assertNotEquals(a,chatThinkingPreferenceKey(custom,"https://two.example.com/v1"))
        assertNotEquals(a,chatThinkingPreferenceKey(custom.copy(model="another"),"https://one.example.com/v1"))
        assertTrue(a.matches(Regex("chat-thinking-[0-9a-f]{64}")))
    }
}
