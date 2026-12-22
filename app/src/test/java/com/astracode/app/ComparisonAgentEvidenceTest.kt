package com.astracode.app

import com.astracode.connectors.AiProvider
import kotlinx.coroutines.runBlocking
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
}
