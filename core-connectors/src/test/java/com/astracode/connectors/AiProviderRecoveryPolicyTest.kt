package com.astracode.connectors

import kotlin.test.*

class AiProviderRecoveryPolicyTest {
    private fun error(status:Int?,message:String="Temporary service failure",initial:Boolean=true,retryable:Boolean=true)=
        AiProviderRequestException(message,status,retryable,initialHttpFailure=initial)

    @Test fun quotaRatePolicyAndAuthCannotBeReplayedOrRerouted() {
        for(item in listOf(error(429),error(401),error(403),error(503,"Rate_limit reached"),
            error(503,"Insufficient_quota"),error(503,"Billing payment required"),error(503,"Safety policy"))) {
            assertTrue(restrictedProviderFailure(item))
            assertFalse(providerOutageFallbackAllowed(item))
            assertFalse(sameProviderRetryAllowed(item))
        }
    }
    @Test fun onlyObservedInitialHttpOutageMayUseAnotherProvider() {
        assertTrue(providerOutageFallbackAllowed(error(502)))
        assertTrue(providerOutageFallbackAllowed(error(503)))
        assertTrue(providerOutageFallbackAllowed(error(504)))
        assertFalse(providerOutageFallbackAllowed(error(503,initial=false)))
        assertFalse(providerOutageFallbackAllowed(error(null)))
        assertFalse(providerOutageFallbackAllowed(error(500)))
        assertFalse(providerOutageFallbackAllowed(error(503,retryable=false)))
        assertTrue(sameProviderRetryAllowed(error(500)))
        assertTrue(sameProviderRetryAllowed(error(408)))
        assertFalse(sameProviderRetryAllowed(error(503,initial=false)))
    }
}
