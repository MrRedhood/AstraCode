package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionUsageJournalTest{
    private val id="a".repeat(32)
    private fun checkpoint(calls:Int=0,commands:Int=0,tokens:Long=0)=MissionState(
        MissionSpec(GoalTarget.CUSTOM,resume=true),"goal","identity",phase=MissionPhase.IMPLEMENT,
        calls=calls,commands=commands,tokens=tokens,authorProvenanceId=id,usageJournalRequired=true)

    @Test fun knownAndInterruptedTextUsageIsCountedExactlyOnce(){
        assertEquals(1L,missionTextEstimate("界"))
        val first=MissionUsageJournal(id).reserveRequest(missionTextEstimate("abcd"),8,24,100)
        assertEquals(1,first.calls);assertEquals(1L,first.tokens);assertEquals(8L,first.provisionalTokens)
        val settled=first.settleRequest(1,missionTextEstimate("12345678"))
        assertEquals(3L,settled.tokens)
        assertTrue(settled.pending.isEmpty())
        assertTrue(runCatching{settled.settleRequest(1,1)}.isFailure)
        val interrupted=settled.reserveRequest(missionTextEstimate("界"),7,24,100).reserveCommand(3)
        val restored=restoreMissionUsage(checkpoint(1,0,3),interrupted.encode())
        assertEquals(2,restored.calls);assertEquals(1,restored.commands);assertEquals(11L,restored.tokens)
        assertTrue(restored.pending.isEmpty())
        assertEquals(restored,restoreMissionUsage(checkpoint(2,1,11),restored.encode()))
        val next=restored.reserveRequest(1,7,24,100).settleRequest(3,1)
        assertEquals(3,next.calls);assertEquals(13L,next.tokens)
    }

    @Test fun observedInitialRejectionHasNoReturnedTextButStillConsumesAttemptAndInput(){
        val request=MissionUsageJournal(id).reserveRequest(5,10,2,30)
        val rejected=request.settleRequest(1,0)
        assertEquals(1,rejected.calls);assertEquals(5L,rejected.tokens)
        assertTrue(rejected.pending.isEmpty())
        val fallback=rejected.reserveRequest(5,15,2,30,true)
        assertEquals(2,fallback.calls);assertEquals(15L,fallback.provisionalTokens)
        assertTrue(runCatching{fallback.reserveRequest(1,1,2,30)}.isFailure)
    }

    @Test fun concurrentReservationsAreIndependentAndLimitsFailClosed(){
        val one=MissionUsageJournal(id).reserveRequest(3,10,3,30,true)
        val two=one.reserveRequest(4,8,3,30,true)
        assertEquals(7L,two.tokens);assertEquals(18L,two.provisionalTokens)
        assertTrue(runCatching{two.reserveRequest(4,2,3,30,true)}.isFailure)
        val reverse=two.settleRequest(2,2)
        assertEquals(mapOf(1 to 10),reverse.pending)
        assertEquals(9L,reverse.tokens)
        val unknown=reverse.settleRequest(1,null)
        assertEquals(19L,unknown.tokens)
        val last=unknown.reserveRequest(2,20,3,30)
        assertEquals(9,last.pending.getValue(3)) // bounded remaining local estimate, not billed token count
        assertTrue(runCatching{last.reserveRequest(1,1,3,30)}.isFailure)
        assertTrue(runCatching{MissionUsageJournal(id).reserveCommand(1).reserveCommand(1)}.isFailure)
    }

    @Test fun missingWrongOrRolledBackRecordsCannotResume(){
        val state=checkpoint(2,1,7)
        val advanced=MissionUsageJournal(id,2,1,7)
        assertTrue(runCatching{restoreMissionUsage(state,emptyMap())}.isFailure)
        assertTrue(runCatching{restoreMissionUsage(state,advanced.copy(id="b".repeat(32)).encode())}.isFailure)
        assertTrue(runCatching{restoreMissionUsage(state,advanced.copy(calls=1).encode())}.isFailure)
        assertTrue(runCatching{restoreMissionUsage(state,advanced.copy(commands=0).encode())}.isFailure)
        assertTrue(runCatching{restoreMissionUsage(state,advanced.copy(tokens=6).encode())}.isFailure)
        assertTrue(runCatching{restoreMissionUsage(state.copy(usageJournalRequired=false),advanced.encode())}.isFailure)
        assertTrue(runCatching{MissionUsageJournal.decode(advanced.encode()+("pending" to "1:2,1:3"))}.isFailure)
        assertEquals(state,MissionState.restore(state.snapshot()))
        assertFalse(MissionState.restore(state.snapshot()-"usageJournalRequired")!!.canResumeAutomatically)
        assertTrue(state.canResumeAutomatically)
    }
}
