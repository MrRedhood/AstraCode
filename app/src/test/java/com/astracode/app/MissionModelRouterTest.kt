package com.astracode.app

import com.astracode.connectors.*
import org.junit.Assert.*
import org.junit.Test

class MissionModelRouterTest {
    private fun candidate(role:String,provider:AiProvider,model:String,context:Long?,output:Long?=12000,
        streaming:AiCapabilitySupport=AiCapabilitySupport.SUPPORTED,price:Double?=null,primary:Boolean=false)=
        MissionRouteCandidate(AiWorker(role,provider,model),AiModelCapabilities(provider,model,model,context,
            output,inputModalities=setOf("text"),outputModalities=setOf("text"),supportsStreaming=streaming,
            pricing=price?.let { AiModelPricing(it,it) }),primary)

    @Test fun actualPromptComplexityAndContextExcludeUnverifiedOrTooSmallRoutes() {
        val prompt="Implement only your assigned files"
        val need=missionRoutingNeed(prompt,prompt+"x".repeat(45000))
        assertEquals("High",need.complexity)
        assertEquals(12000,need.outputLimit)
        assertTrue(need.contextTokens>27000)
        val unknown=candidate("Developer",AiProvider.OPENAI,"unknown",null)
        val small=candidate("Developer",AiProvider.ANTHROPIC,"small",32000,4000)
        val good=candidate("Developer",AiProvider.GOOGLE_GEMINI,"good",64000)
        val unverified=candidate("Developer",AiProvider.GROQ,"stream",64000,streaming=AiCapabilitySupport.UNKNOWN)
        assertFalse(routingCandidateFits(unknown,need))
        assertFalse(routingCandidateFits(small,need))
        assertFalse(routingCandidateFits(unverified,need))
        assertTrue(routingCandidateFits(good,need))
        assertEquals(good,selectMissionRoute(prompt,need,listOf(unknown,small,unverified,good),ProjectSpecialty.General)?.candidate)
    }
    @Test fun approvedSpecialtyThenReportedCostWithoutPretendingUnknownIsFree() {
        val prompt="Implement only tests"
        val need=missionRoutingNeed(prompt)
        val selected=candidate("Selected route",AiProvider.OPENAI,"selected",64000,price=0.0,primary=true)
        val expensive=candidate("QA",AiProvider.ANTHROPIC,"expensive",64000,price=6.0)
        val unknown=candidate("Tester",AiProvider.MISTRAL,"unknown",64000)
        val cheap=candidate("Tester",AiProvider.GROQ,"cheap",64000,price=1.0)
        val unrelated=candidate("Designer",AiProvider.GOOGLE_GEMINI,"designer",64000,price=0.0)
        val choice=selectMissionRoute(prompt,need,listOf(selected,expensive,unknown,cheap,unrelated),ProjectSpecialty.Tests)!!
        assertEquals(cheap,choice.candidate)
        assertTrue(choice.costUsd!!>0)
        assertNull(selectMissionRoute(prompt,need,listOf(unrelated),ProjectSpecialty.Tests))
        assertNull(selectMissionRoute(prompt,need,listOf(unknown),ProjectSpecialty.Tests)!!.costUsd)
        val state=MissionState(MissionSpec(capabilityRouter=true),"goal","identity")
        assertEquals(state,MissionState.restore(state.snapshot()))
        assertFalse(MissionState.restore(state.snapshot()-"capabilityRouter")!!.spec.capabilityRouter)
    }
}
