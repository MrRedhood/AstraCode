package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LiveAgentRegistryTest {
    @Test fun multipleWorkspacesCoexistWithoutRawPathsAndFinishIndependently() {
        val registry=LiveAgentRegistry()
        val one=WorkspaceAgentLedger("private/one",registry) { "/secret/path/Alpha" }
        val two=WorkspaceAgentLedger("private/two",registry) { "/secret/path/Beta" }
        one.startWorkflow(listOf("Reviewer","Tester"))
        two.comparisonProgress(listOf(ComparisonAgentProgress("Builder",ComparisonAgentStage.Assigned)))
        val active=registry.state.value.activities
        assertEquals(setOf("Alpha","Beta"),active.map { it.projectLabel }.toSet())
        assertEquals(2,active.map { it.workspaceId }.distinct().size)
        assertFalse(active.toString().contains("/secret/path"))
        assertFalse(active.toString().contains("private/one"))
        one.workflowPhase(0,DashboardPhase.Waiting)
        assertTrue(registry.state.value.activities.first { it.lane=="Workflow" }.rows.any { it.status=="Waiting for approval" })
        one.finishWorkflow()
        assertEquals(listOf("Chat comparison"),registry.state.value.activities.map { it.lane })
        two.finishComparison()
        assertTrue(registry.state.value.activities.isEmpty())
    }
    @Test fun missionDoesNotClaimRunOrBuildSuccessBeforeActualAssignmentEvidence() {
        val registry=LiveAgentRegistry()
        val ledger=WorkspaceAgentLedger("mission",registry) { "/projects/Mission" }
        val task=MissionGraphTask(0,"private requirement","Test specialist",emptyList(),0,1)
        val state=MissionState(MissionSpec(),"private goal","identity",phase=MissionPhase.IMPLEMENT,assignmentGraph=listOf(task))
        ledger.missionProgress(state,true)
        val first=registry.state.value.activities.single()
        assertEquals("Current wave",first.rows.last().status)
        assertFalse(first.toString().contains("private requirement"))
        assertFalse(first.toString().contains("private goal"))
        ledger.missionAssignmentStarted(0)
        assertEquals("Preparing or running assignment",registry.state.value.activities.single().rows.last().status)
        ledger.missionProgress(state.copy(validatedWorkers=setOf(0)),true)
        assertEquals("Validated proposal",registry.state.value.activities.single().rows.last().status)
        ledger.missionProgress(state.copy(phase=MissionPhase.BUILD,validatedWorkers=setOf(0)),true)
        assertEquals("Build",registry.state.value.activities.single().rows.first().status.take(5))
        ledger.finishMission()
        assertTrue(registry.state.value.activities.isEmpty())
    }
}
