package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkflowGraphLayoutTest {
    @Test fun graphLayersReflectDependencyEdgesAndPreserveStepPermission() {
        val nodes = listOf(FlowNode("A", "", emptySet(), true), FlowNode("B", "", emptySet(), true),
            FlowNode("C", "", setOf(1, 2), true), FlowNode("D", "", setOf(3), false))
        assertEquals(listOf(
            WorkflowGraphPosition(1, 0, 0), WorkflowGraphPosition(2, 0, 1),
            WorkflowGraphPosition(3, 1, 0), WorkflowGraphPosition(4, 2, 0),
        ), workflowGraphPositions(nodes))
        val changed = editWorkflowPrerequisites(nodes, 3, setOf(1))
        assertEquals(setOf(1), changed[2].after)
        assertEquals(nodes.map { it.confirm }, changed.map { it.confirm })
        assertTrue(runCatching { editWorkflowPrerequisites(nodes, 3, setOf(4)) }.isFailure)
    }
}
