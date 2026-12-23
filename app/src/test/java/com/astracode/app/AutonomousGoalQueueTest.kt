package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class AutonomousGoalQueueTest{
    @Test fun exactGoalDeduplicatesBySourceAndPinnedIdentityAndRequiresVerifiedMission(){
        val spec=MissionSpec(target=GoalTarget.CUSTOM,adaptiveBudget=true,consensusReview=true,capabilityRouter=true,criteria="Build and test")
        val source="a".repeat(64);val identity="b".repeat(64)
        val id=autonomousGoalKey("Goal",spec,"build","test","",source,identity)
        assertEquals(id,autonomousGoalKey("Goal",spec,"build","test","",source,identity))
        assertNotEquals(id,autonomousGoalKey("Goal",spec,"build","test","","c".repeat(64),identity))
        val item=AutonomousGoal(id,"Goal",spec,"build","test","",source,identity,AutonomousQueuePhase.RUNNING)
        assertEquals(item,decodeAutonomousQueue(encodeAutonomousQueue(listOf(item))).single())
        assertTrue(runCatching{encodeAutonomousQueue(listOf(item,item))}.isFailure)
        assertEquals(AutonomousQueuePhase.BLOCKED,autonomousPhaseFor(item,null,false))
        val state=MissionState(spec,"Goal",identity,phase=MissionPhase.IMPLEMENT,running=false,sourceId=source)
        assertEquals(AutonomousQueuePhase.PAUSED,autonomousPhaseFor(item,state,false))
        assertEquals(AutonomousQueuePhase.BLOCKED,autonomousPhaseFor(item,state.copy(phase=MissionPhase.DONE),false))
    }
}
