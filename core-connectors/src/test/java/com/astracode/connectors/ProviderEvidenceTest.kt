package com.astracode.connectors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class ProviderEvidenceTest{
    @Test fun normalizedEndpointIdentityAndCredentialRevisionKeepCatalogsConcordant(){
        val provider=AiProvider.OPENAI_COMPATIBLE
        val a=providerEndpointIdentity(provider," https://API.example.invalid:443/v1/ ")
        assertEquals(a,providerEndpointIdentity(provider,"https://api.example.invalid/v1/chat/completions"))
        assertNotEquals(a,providerEndpointIdentity(provider,"https://other.example.invalid/v1"))
        assertNotEquals(a,providerEndpointIdentity(provider,"https://api.example.invalid:444/v1"))
        assertNotEquals(a,providerEndpointIdentity(provider,"https://api.example.invalid/other/v1"))
        assertEquals(64,a.length)
        assertFalse(a.contains("example"))
        assertTrue(runCatching{providerEndpointIdentity(provider,"https://api.example.invalid/v1?secret=x")}.isFailure)
        val identity=ProviderEvidenceIdentity(provider,a,"a".repeat(32))
        val cap=AiModelCapabilities(provider,"model-x","Model X",contextWindowTokens=128_000,maxOutputTokens=4096,
            inputModalities=setOf("text","image"),supportsToolCalling=AiCapabilitySupport.UNKNOWN,
            supportsStreaming=AiCapabilitySupport.SUPPORTED,source=AiCapabilitySource.PROVIDER_MODEL_METADATA,
            pricing=AiModelPricing(2.0,8.0,1.0))
        val snapshot=AiObservedModelCatalog(provider,1000,listOf(cap))
        val encoded=encodeObservedCatalog(identity,snapshot)
        assertFalse(encoded.contains("example.invalid"))
        assertEquals(snapshot,decodeObservedCatalog(identity,encoded))
        assertNull(decodeObservedCatalog(identity.copy(endpoint="b".repeat(64)),encoded))
        assertNull(decodeObservedCatalog(identity.copy(revision="b".repeat(32)),encoded))
        assertNull(decodeObservedCatalog(identity,"not json"))
        assertTrue(snapshot.isFresh(1000+15*60*1000-1))
        assertFalse(snapshot.isFresh(1000+15*60*1000))
        assertFalse(snapshot.isFresh(999))
        assertEquals(AiCapabilitySupport.UNKNOWN,decodeObservedCatalog(identity,encoded)?.models?.single()?.supportsToolCalling)
    }
    @Test fun catalogUntrustedNamesAndLimitsAreBoundedAndSanitized(){
        val secretLike="sk-"+"A".repeat(24)
        val bad=AiModelCapabilities(AiProvider.OPENAI,secretLike,"Untrusted")
        assertNull(safeCatalogModel(bad))
        val good=AiModelCapabilities(AiProvider.OPENAI,"safe-model","Name "+secretLike,contextWindowTokens=Long.MAX_VALUE,
            supportedParameters=setOf("tools",secretLike,"bad\nvalue"))
        val safe=assertNotNull(safeCatalogModel(good))
        assertFalse(safe.displayName.contains(secretLike))
        assertTrue(safe.displayName.contains("[REDACTED]"))
        assertNull(safe.contextWindowTokens)
        assertEquals(setOf("tools"),safe.supportedParameters)
        assertFalse(safe.canSatisfy(AiCapabilityRequirements(requiresToolCalling=true)))
    }
    @Test fun userDocumentationCannotInflateKnownContextOrOverrideUnsupported(){
        val cap=AiModelCapabilities(AiProvider.OPENAI,"model","model",contextWindowTokens=4096,supportsToolCalling=AiCapabilitySupport.UNSUPPORTED)
        val confirmed=cap.withUserConfirmedCapabilities(128000,true,true)
        assertEquals(4096L,confirmed.contextWindowTokens)
        assertEquals(AiCapabilitySupport.UNSUPPORTED,confirmed.supportsToolCalling)
        assertEquals(AiCapabilitySupport.SUPPORTED,confirmed.supportsStreaming)
        assertEquals(2048L,cap.withUserConfirmedCapabilities(2048,false,false).contextWindowTokens)
    }
    @Test fun providerProbeRequestsContainOnlyFixedPromptAndBoundedProviderEnvelope(){
        for(provider in AiProvider.entries){
            val body=providerHealthProbeRequest(provider,"fixture-model")
            val text=body.toString()
            assertFalse(body.has("tools"));assertFalse(body.has("system"));assertFalse(body.has("instructions"))
            assertFalse(body.has("system_instruction"));assertFalse(body.has("prompt_cache_key"));assertFalse(body.has("previous_interaction_id"))
            val expected=when(provider){
                AiProvider.OPENAI->{
                    assertEquals(AI_PROVIDER_HEALTH_OUTPUT_CAP,body.getInt("max_output_tokens"))
                    assertFalse(body.getBoolean("store"))
                    body.getJSONArray("input").getJSONObject(0).getString("content")
                }
                AiProvider.GOOGLE_GEMINI->{
                    assertEquals(AI_PROVIDER_HEALTH_OUTPUT_CAP,body.getJSONObject("generation_config").getInt("max_output_tokens"))
                    assertFalse(body.getBoolean("store"));body.getString("input")
                }
                else->{
                    val messages=body.getJSONArray("messages")
                    assertEquals(1,messages.length());assertEquals("user",messages.getJSONObject(0).getString("role"))
                    assertEquals(AI_PROVIDER_HEALTH_OUTPUT_CAP,body.getInt(provider.chatTokenLimitField))
                    if(provider==AiProvider.OPENROUTER)assertFalse(body.getJSONObject("provider").getBoolean("allow_fallbacks"))
                    messages.getJSONObject(0).getString("content")
                }
            }
            assertEquals(AI_PROVIDER_HEALTH_PROMPT,expected)
            assertFalse(text.contains("workspace"));assertFalse(text.contains("history"))
        }
    }
    @Test fun realDeltaTimingAndUsageRequireCompletedStreamNotOptimisticStatus(){
        var time=0L
        val usage=AiTokenUsage(inputTokens=12,outputTokens=2,totalTokens=14,cachedInputTokens=0)
        val result=observeProviderHealth(AiProvider.OPENAI,"fixture-model",1000,nanoTime={time}){_,event->
            time=80_000_000L;event(AiStreamEvent.Status("Provider accepted"))
            time=100_000_000L;event(AiStreamEvent.TextDelta(" "))
            time=130_000_000L;event(AiStreamEvent.TextDelta("OK"))
            time=240_000_000L;event(AiStreamEvent.Usage(usage))
            AiStreamResult("OK",emptyList(),JSONObject().put("status","completed"),usage=usage)
        }
        assertTrue(result.succeeded);assertEquals(130L,result.firstTextMillis);assertEquals(240L,result.elapsedMillis);assertEquals(usage,result.usage)
        val saved=encodeProviderHealth(result)
        assertFalse(saved.has("prompt"));assertFalse(saved.has("response"));assertEquals(result,decodeProviderHealth(result.provider,saved))
        val truncated=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,event->
            event(AiStreamEvent.TextDelta("OK"));AiStreamResult("OK",emptyList(),null)
        }
        assertFalse(truncated.succeeded);assertEquals(AiProviderHealthOutcome.PROTOCOL,truncated.outcome)
        val empty=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,_->AiStreamResult("",emptyList(),JSONObject().put("status","completed"))}
        assertFalse(empty.succeeded);assertNull(empty.firstTextMillis)
    }
    @Test fun providerFailureStatusOfflineAndCancellationAreNotRetried(){
        var attempts=0
        val rate=observeProviderHealth(AiProvider.QWEN,"fixture-model"){_,_->
            attempts++;throw AiProviderRequestException("Untrusted raw error",429,true)
        }
        assertEquals(1,attempts);assertFalse(rate.succeeded);assertEquals(429,rate.statusCode);assertEquals(AiProviderHealthOutcome.RATE_OR_QUOTA,rate.outcome)
        assertFalse(encodeProviderHealth(rate).toString().contains("Untrusted raw error"))
        val offline=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,_->throw AstraOfflineException()}
        assertEquals(AiProviderHealthOutcome.OFFLINE,offline.outcome);assertFalse(offline.succeeded)
        val denied=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,_->throw AiProviderRequestException("Denied",401,false)}
        assertEquals(AiProviderHealthOutcome.AUTHORIZATION,denied.outcome)
        val cancelled=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,_->throw AiRequestCancelledException()}
        assertEquals(AiProviderHealthOutcome.CANCELLED,cancelled.outcome);assertFalse(cancelled.succeeded)
        val failure=observeProviderHealth(AiProvider.OPENAI,"fixture-model"){_,event->
            event(AiStreamEvent.Usage(AiTokenUsage(inputTokens=4,outputTokens=3,totalTokens=7,cachedInputTokens=0)))
            throw AiProviderProtocolException("Stream failed")
        }
        assertEquals(7L,failure.usage?.totalTokens);assertEquals(AiProviderHealthOutcome.PROTOCOL,failure.outcome)
    }

    @Test fun exactCredentialAndCustomEndpointReflectionsAreNeverCatalogEvidence(){
        val provider=AiProvider.OPENAI_COMPATIBLE
        val key="fixture-Arbitrary-Key-AbC"+"9".repeat(20)
        val endpoint="https://private-catalog.example.invalid/v1"
        assertTrue(safeProviderModelId(key)) // not a known provider token pattern
        val guard=ProviderReflectionGuard(provider,endpoint,key)
        val ordinary=AiModelCapabilities(provider,"model-x","Normal model",inputModalities=setOf("text"),supportedParameters=setOf("tools"))
        assertEquals(ordinary,guard.model(ordinary))
        for(reflected in listOf(
            ordinary.copy(modelId=key),
            ordinary.copy(displayName="echo "+key),
            ordinary.copy(inputModalities=setOf(key)),
            ordinary.copy(outputModalities=setOf(key.lowercase())),
            ordinary.copy(supportedParameters=setOf(key)),
            ordinary.copy(modelId="reflected-"+key),
            ordinary.copy(displayName=endpoint),
            ordinary.copy(modelId="private-catalog.example.invalid/model")
        ))assertNull(guard.model(reflected))
        assertTrue(guard.permitsCatalogItem(JSONObject().put("id","model-x").put("name","Normal model")))
        assertFalse(guard.permitsCatalogItem(JSONObject().put("nested",JSONObject().put("parameters",org.json.JSONArray().put(key)))))
        assertFalse(guard.permitsCatalogItem(JSONObject().put("id","model-x").put("name",endpoint+"/models")))
        assertFalse(guard.permitsCatalogItem(JSONObject().put("id","model-x").put(key,"value")))
        val encoded=encodeObservedCatalog(ProviderEvidenceIdentity(provider,providerEndpointIdentity(provider,endpoint),"a".repeat(32)),
            AiObservedModelCatalog(provider,1000,listOfNotNull(guard.model(ordinary),guard.model(ordinary.copy(displayName=key)))))
        assertTrue(encoded.contains("model-x"));assertFalse(encoded.contains(key));assertFalse(encoded.contains("private-catalog.example.invalid"))
    }
}
