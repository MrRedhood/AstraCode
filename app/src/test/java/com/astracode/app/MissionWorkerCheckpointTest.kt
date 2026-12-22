package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionWorkerCheckpointTest {
    @Test fun aParallelCheckpointCanOnlyClaimWorkersInCompletedOrCurrentWaves() {
        val work = listOf(Assignment("A",listOf("A.kt"),emptySet()),Assignment("B",listOf("B.kt"),emptySet()),
            Assignment("C",listOf("C.kt"),setOf(1,2)))
        val waves = assignmentWaves(work,2)
        assertEquals(setOf(1),validateMissionWorkerCheckpoint(work,waves,0,setOf(1)))
        assertTrue(runCatching { validateMissionWorkerCheckpoint(work,waves,0,setOf(2)) }.isFailure)
        assertEquals(setOf(0,1),validateMissionWorkerCheckpoint(work,waves,1,emptySet()))
        assertEquals(setOf(0,1,2),validateMissionWorkerCheckpoint(work,waves,1,setOf(2)))
    }

    @Test fun checkpointPersistsExactWorkerIndicesAndReadsLegacyMissionWithNone() {
        val state = MissionState(MissionSpec(),"Goal","id",phase = MissionPhase.IMPLEMENT,validatedWorkers = setOf(1))
        assertEquals(state.validatedWorkers,MissionState.restore(state.snapshot())?.validatedWorkers)
        assertEquals(emptySet<Int>(),MissionState.restore(state.snapshot() - "validatedWorkers")?.validatedWorkers)
    }
}
