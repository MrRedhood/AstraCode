package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkflowEditingTest {
    private val graph = listOf(
        FlowNode("Navigator","",emptySet(),true),
        FlowNode("Debugger","",emptySet(),true),
        FlowNode("Dependencies","",setOf(1),true),
    )

    @Test fun reorderRenumbersExistingEdgesWithoutChangingActionOrApproval() {
        val next = moveWorkflowStep(graph, 1, 0)
        assertEquals(listOf("Debugger","Navigator","Dependencies"), next.map { it.agent })
        assertEquals(setOf(2), next.last().after)
        assertTrue(next.all { it.confirm })
        assertEquals(next,parseFlow(flowText(next)))
        assertTrue(runCatching { moveWorkflowStep(graph, 2, 0) }.isFailure)
    }

    @Test fun deleteCannotSilentlyRemovePrerequisites() {
        assertTrue(runCatching { removeWorkflowStep(graph,0) }.isFailure)
        val next = removeWorkflowStep(graph,1)
        assertEquals(listOf("Navigator","Dependencies"), next.map { it.agent })
        assertEquals(setOf(1), next.last().after)
    }
}
