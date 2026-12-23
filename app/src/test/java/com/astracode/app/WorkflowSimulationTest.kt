package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkflowSimulationTest {
    private val agent = AgentRecipe("Inspect","Inspect files","LIST")
    @Test fun simulatedFailureBlocksOnlyDependentStepsWithNoExecution() {
        val nodes = listOf(FlowNode("Inspect","",emptySet(),false),FlowNode("Inspect","",setOf(1),true),
            FlowNode("Inspect","",emptySet(),false))
        val result = simulateWorkflow(nodes,listOf(agent),setOf(agent.name),setOf(ChatTool.AGENT,ChatTool.LIST),
            ChatPermissions(),emptyList(),false,true,1)
        assertEquals(listOf(SimulationState.HypotheticalFailure,SimulationState.Blocked,SimulationState.Eligible),result.steps.map { it.state })
        assertTrue(result.report().contains("DRY RUN ONLY"))
        assertTrue(result.steps[1].reasons.any { it.contains("Explicit step approval") })
    }
    @Test fun blocksDisabledToolsPlanModeMissingAgentAndUnavailableReviews() {
        val nodes = listOf(FlowNode("Inspect","",emptySet(),false,true))
        val result = simulateWorkflow(nodes,listOf(agent),emptySet(),setOf(ChatTool.AGENT),ChatPermissions(),emptyList(),true,false)
        assertEquals(SimulationState.Blocked,result.steps.single().state)
        assertTrue(result.report().contains("Disabled tool"))
        assertTrue(result.report().contains("Leave Plan mode"))
        assertTrue(result.report().contains("Model review"))
    }
}
