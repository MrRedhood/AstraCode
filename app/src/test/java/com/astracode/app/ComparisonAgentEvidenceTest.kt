package com.astracode.app

import com.astracode.connectors.AiProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test

class ComparisonAgentEvidenceTest {
    @Test fun assignmentAndReplyAreBasedOnActualWorkerTransitions() = runBlocking {
        val route = ChatRoute(AiProvider.OPENAI,"test")
        val team = listOf(ChatAgent("Planner",route),ChatAgent("Implementer",route))
        val samples = mutableListOf<List<ComparisonAgentProgress>>()
        val reply = compareAgentsWithEvidence(team,{ samples += it }) {
            if (it.role == "Planner") "Proposed design" else error("No model reply")
        }
        assertTrue(reply.contains("Proposed design"))
        assertTrue(samples.first().all { it.stage == ComparisonAgentStage.Queued })
        assertTrue(samples.any { it.first().stage == ComparisonAgentStage.Assigned })
        assertEquals(listOf(ComparisonAgentStage.Replied,ComparisonAgentStage.Failed),samples.last().map { it.stage })
    }

    @Test fun configuredCapAndResourcePressureBoundActualConcurrentRequests() = runBlocking {
        assertEquals(3,comparisonWorkerLimit(3,false,false))
        assertEquals(1,comparisonWorkerLimit(3,true,false))
        assertEquals(1,comparisonWorkerLimit(2,false,true))
        val team = (1..3).map { ChatAgent("Agent $it",ChatRoute(AiProvider.OPENAI,"test")) }
        var peak = 0
        compareAgentsWithEvidence(team,{ updates ->
            peak = maxOf(peak,updates.count { it.stage == ComparisonAgentStage.Assigned })
        },parallel = comparisonWorkerLimit(3,true,false)) {
            delay(10)
            "reply"
        }
        assertEquals(1,peak)
    }
}
