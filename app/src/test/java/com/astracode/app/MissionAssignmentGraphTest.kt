package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionAssignmentGraphTest {
    @Test fun persistedGraphExplainsActualDependenciesBeforeAndAfterValidation() {
        val tasks = listOf(Assignment("Build data",listOf("Data.kt")),Assignment("Build UI",listOf("Ui.kt"),setOf(1)))
        val graph = missionAssignmentGraph(tasks,assignmentWaves(tasks,2))
        val initial = MissionState(MissionSpec(),"Goal","id",phase = MissionPhase.IMPLEMENT,assignmentGraph = graph)
        assertEquals("Current wave",missionGraphStatus(graph[0],initial,true))
        assertEquals("Waiting for prerequisites",missionGraphStatus(graph[1],initial,true))
        val staged = initial.copy(wave = 1,validatedWorkers = setOf(0))
        val restored = requireNotNull(MissionState.restore(staged.snapshot()))
        assertEquals(graph,restored.assignmentGraph)
        assertEquals("Validated proposal",missionGraphStatus(graph[0],restored,false))
        assertEquals("Ready to resume",missionGraphStatus(graph[1],restored,false))
        assertTrue(requireNotNull(MissionState.restore(initial.snapshot() - "assignmentGraph")).assignmentGraph.isEmpty())
    }

    @Test fun handoffShowsOnlyActualPrerequisiteAndValidatedDependentStates() {
        val tasks = listOf(Assignment("Build data",listOf("Data.kt")),Assignment("Build UI",listOf("Ui.kt"),setOf(1)))
        val graph = missionAssignmentGraph(tasks,assignmentWaves(tasks,2))
        val initial = MissionState(MissionSpec(),"Goal","id",phase = MissionPhase.IMPLEMENT,assignmentGraph = graph)
        val edge = missionHandoffs(initial).single()
        assertEquals(0,edge.source.ordinal)
        assertEquals(1,edge.target.ordinal)
        assertEquals(MissionHandoffStage.Waiting,edge.stage)
        assertEquals(MissionHandoffStage.Available,missionHandoffs(initial.copy(validatedWorkers=setOf(0))).single().stage)
        assertEquals(MissionHandoffStage.DependentValidated,missionHandoffs(initial.copy(validatedWorkers=setOf(0,1))).single().stage)
        assertEquals(MissionHandoffStage.Waiting,missionHandoffs(initial.copy(validatedWorkers=setOf(1))).single().stage)
        assertTrue(missionHandoffs(initial.copy(assignmentGraph=emptyList())).isEmpty())
    }

    @Test fun statusDescribesReadinessAndDoesNotTreatProposalsAsVerifiedBuild() {
        val tasks = listOf(Assignment("Build data", listOf("Data.kt")), Assignment("Build UI", listOf("Ui.kt"), setOf(1)))
        val graph = missionAssignmentGraph(tasks, assignmentWaves(tasks, 2))
        val initial = MissionState(MissionSpec(), "Goal", "id", phase = MissionPhase.IMPLEMENT, assignmentGraph = graph)
        assertEquals(MissionAgentActivity(MissionAgentStage.RunningWave, "0 / 2 proposals validated · current wave: 1"), missionAgentActivity(initial, true))
        val paused = initial.copy(wave = 1, validatedWorkers = setOf(0))
        assertEquals(MissionAgentStage.WaitingToResume, missionAgentActivity(paused, false)?.stage)
        val legacy = initial.copy(phase = MissionPhase.DONE, validatedWorkers = setOf(0, 1))
        assertEquals(MissionAgentStage.Other, missionAgentActivity(legacy, false)?.stage)
        assertEquals("Completed · review evidence", missionPanelLabel(legacy, false))
    }
}
