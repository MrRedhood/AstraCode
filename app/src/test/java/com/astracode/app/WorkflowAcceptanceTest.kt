package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkflowAcceptanceTest {
    @Test fun markerNeverTurnsFailureIntoPassAndSuccessfulMissingMarkerBlocks() {
        val failed = ToolOutcome("TEST READY", false)
        assertEquals(failed, applyWorkflowAcceptance(failed, "TEST READY"))
        val success = ToolOutcome("Exit 0\nActual output")
        assertFalse(requireNotNull(applyWorkflowAcceptance(success, "TEST READY")).ok)
        assertTrue(requireNotNull(applyWorkflowAcceptance(success, "Actual output")).ok)
        assertEquals(success, applyWorkflowAcceptance(success, ""))
    }

    @Test fun savedAndReorderedStepsKeepAcceptanceAndOldDraftsRemainCompatible() {
        val older = parseFlow("""[{"agent":"Tester","input":"","after":[],"confirm":true}]""")
        assertEquals("", older.single().expectedOutput)
        val newer = older + FlowNode("Dependencies","",emptySet(),true,expectedOutput = "expected")
        val reordered = moveWorkflowStep(newer,1,0)
        assertEquals("expected",parseFlow(flowText(reordered)).first().expectedOutput)
        assertTrue(runCatching { validateWorkflow(listOf(newer[1].copy(expectedOutput = "multi\nline"))) }.isFailure)
    }
}
