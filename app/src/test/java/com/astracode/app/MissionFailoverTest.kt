package com.astracode.app

import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiProviderRequestException
import com.astracode.connectors.AiWorker
import org.junit.Assert.*
import org.junit.Test

class MissionFailoverTest {
    @Test fun onlyExplicitServiceOutageCanSwitchNeverQuotaOrPolicy() {
        fun eligible(status:Int?,retryable:Boolean=true,message:String="Service unavailable",initial:Boolean=true)=
            eligibleFailoverFailure(AiProviderRequestException(message,status,retryable,initialHttpFailure=initial))
        listOf(502,503,504).forEach { assertTrue(eligible(it)) }
        listOf(400,401,403,408,409,429,500).forEach { assertFalse(eligible(it)) }
        assertFalse(eligible(null))
        assertFalse(eligible(503,initial=false))
        assertFalse(eligible(503,false))
        assertFalse(eligible(503,message="Quota exhausted"))
        assertFalse(eligible(503,message="Provider safety policy"))
        assertFalse(eligible(503,message="Rate limit reached"))
    }
    @Test fun selectionIgnoresSameProviderUnrelatedAndReviewerRoutes() {
        val same=AiWorker("Fallback",AiProvider.OPENAI,"alternative")
        val unrelated=AiWorker("Developer",AiProvider.ANTHROPIC,"model-a")
        val reviewer=AiWorker("Fallback Reviewer",AiProvider.GOOGLE_GEMINI,"model-b")
        val good=AiWorker("Failover",AiProvider.ANTHROPIC,"model-c")
        assertEquals(good,chooseAuthorizedFallback(listOf(same,unrelated,reviewer,good),AiProvider.OPENAI.id))
        assertNull(chooseAuthorizedFallback(listOf(same,unrelated,reviewer),AiProvider.OPENAI.id))
    }
    @Test fun durableReservationIsBoundedAndMissionScopedAcrossRestore() {
        val key="a".repeat(64)
        val one=requireNotNull(FallbackCounter(key).next())
        val restored=FallbackCounter.restore(key,one.encode())
        val two=requireNotNull(restored.next())
        assertEquals(2,two.used)
        assertNull(two.next())
        assertTrue(runCatching { FallbackCounter.restore("b".repeat(64),two.encode()) }.isFailure)
        val state=MissionState(MissionSpec(allowFailover=true),"goal","identity",failovers=2)
        assertEquals(state,MissionState.restore(state.snapshot()))
        val legacy=requireNotNull(MissionState.restore(state.snapshot()-setOf("allowFailover","failovers")))
        assertFalse(legacy.spec.allowFailover);assertEquals(0,legacy.failovers)
    }
}
