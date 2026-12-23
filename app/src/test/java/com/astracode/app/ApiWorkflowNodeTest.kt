package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ApiWorkflowNodeTest {
    private val raw="""[{"method":"GET","path":"/health","body":"","status":200}]"""
    private val cfg=mapOf("apiOrigin" to "https://example.org","requests" to raw)
    private val plan=requireNotNull(savedApiWorkflowPlan(cfg))
    private val inspect=AgentRecipe("Inspect","Inspect files","LIST")

    @Test fun savedApiNodeRoundTripsAndRefusesStaleOrUnreviewedSequence() {
        val nodes=listOf(FlowNode(inspect.name,"",emptySet(),true),plan.node(setOf(1)))
        assertEquals(nodes,parseFlow(flowText(nodes)))
        assertEquals(plan,checkedApiWorkflowPlan(nodes,cfg))
        assertTrue(runCatching { checkedApiWorkflowPlan(nodes,cfg+("requests" to raw.replace("/health","/other"))) }.isFailure)
        assertTrue(runCatching { validateWorkflow(listOf(plan.node(emptySet()).copy(confirm=false))) }.isFailure)
        assertTrue(runCatching { validateWorkflow(listOf(plan.node(emptySet()).copy(review=true))) }.isFailure)
        assertTrue(runCatching { savedApiWorkflowPlan(cfg+("requests" to raw.replace("/health","/password"))) }.isFailure)
        assertNull(checkedApiWorkflowPlan(listOf(nodes.first()),emptyMap()))
    }
    @Test fun dryRunReportsExplicitExternalApprovalAndPropagatesFailureWithoutAnySend() {
        val nodes=listOf(plan.node(emptySet()),FlowNode(inspect.name,"",setOf(1),true))
        val enabled=setOf(ChatTool.WEB,ChatTool.AGENT,ChatTool.LIST)
        fun simulate(tools:Set<ChatTool>,snapshot:SavedApiWorkflowPlan?,fail:Int?=null)=
            simulateWorkflow(nodes,listOf(inspect),emptySet(),tools,ChatPermissions(),emptyList(),false,true,fail,snapshot)
        val success=simulate(enabled,plan)
        assertEquals(listOf(SimulationState.Eligible,SimulationState.Eligible),success.steps.map { it.state })
        assertTrue(success.steps.first().reasons.any { it.contains("fresh exact approval") })
        assertEquals(listOf(SimulationState.HypotheticalFailure,SimulationState.Blocked),simulate(enabled,plan,1).steps.map { it.state })
        assertEquals(SimulationState.Blocked,simulate(enabled-ChatTool.WEB,plan).steps.first().state)
        assertEquals(SimulationState.Blocked,simulate(enabled,null).steps.first().state)
        val many=org.json.JSONArray(List(12){org.json.JSONObject(raw.removePrefix("[").removeSuffix("]"))}).toString()
        val largeCfg=cfg+("requests" to many)
        val large=requireNotNull(savedApiWorkflowPlan(largeCfg))
        assertTrue(runCatching { checkedApiWorkflowPlan(List(3){large.node(emptySet())},largeCfg) }.isFailure)
    }
}
