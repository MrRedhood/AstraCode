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
}
