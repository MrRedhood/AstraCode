package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceAgentLedgerTest {
    @Test fun interruptionNeverConvertsQueuedOrRunningStepsIntoSuccess() {
        val ledger = WorkspaceAgentLedger()
        ledger.startWorkflow(listOf("Review", "Build", "Tests"))
        ledger.workflowPhase(0, DashboardPhase.Passed)
        ledger.workflowPhase(1, DashboardPhase.Running)
        ledger.finishWorkflow()
        assertEquals(listOf(DashboardPhase.Passed, DashboardPhase.Interrupted, DashboardPhase.Interrupted),
            ledger.workflow.map { it.phase })
        ledger.comparisonProgress(listOf(ComparisonAgentProgress("Coder", ComparisonAgentStage.Replied),
            ComparisonAgentProgress("Review", ComparisonAgentStage.Assigned)))
        ledger.finishComparison()
        assertEquals(listOf(DashboardPhase.Passed, DashboardPhase.Interrupted), ledger.comparison.map { it.phase })
        assertEquals(emptyList<DashboardStep>(), WorkspaceAgentLedger().comparison)
    }
}
