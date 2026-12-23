package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionVisualEvidenceTest{
    private val baseline="a".repeat(64)
    private val spec=MissionSpec(device=true,visualBaselineSha=baseline,visualChannelTolerance=12,visualChangedBps=200)
    private val visual=MissionVisualEvidence(baseline,"b".repeat(64),"emulator-5554","com.example.demo",1080,1920,100,10,12,200)
    private val evidence=MissionCheckEvidence(true,true,3,MissionDeviceEvidence.SignedLaunch,visual=visual)
    private val state=MissionState(spec,"Goal","identity",phase=MissionPhase.DONE,running=false,artifacts=mapOf("app/build/outputs/apk/debug/app-debug.apk" to "c".repeat(64)),checks=evidence)
    @Test fun exactPinnedVisualReceiptIsRequiredBeforeMissionVerified(){
        assertTrue(missionVisualSatisfied(spec,evidence))
        assertTrue(missionCompletionVerified(state))
        assertEquals(state,MissionState.restore(state.snapshot()))
        assertEquals(visual,MissionVisualEvidence.decode(visual.encode()))
        assertFalse(missionCompletionVerified(state.copy(checks=evidence.copy(visual=null))))
        assertFalse(missionCompletionVerified(state.copy(checks=evidence.copy(visual=visual.copy(changedBasisPoints=201)))))
        assertFalse(missionCompletionVerified(state.copy(checks=evidence.copy(visual=visual.copy(baselineSha="f".repeat(64))))))
        assertFalse(missionCompletionVerified(state.copy(checks=evidence.copy(visual=visual.copy(tolerance=13)))))
        assertFalse(missionCompletionVerified(state.copy(checks=evidence.copy(device=MissionDeviceEvidence.NotRecorded))))
    }
    @Test fun deterministicVisualRequirementCannotBeClaimedFromOtherChecks(){
        assertEquals(RequirementResult.PASSED,evaluateMissionRequirements("@visual",emptyMap(),evidence,spec).single().result)
        assertEquals(RequirementResult.FAILED,evaluateMissionRequirements("@visual",emptyMap(),evidence.copy(visual=null),spec).single().result)
        assertEquals(RequirementResult.UNVERIFIED,evaluateMissionRequirements("@visual",emptyMap(),evidence,MissionSpec()).single().result)
        assertTrue(runCatching{spec.copy(device=false).validate()}.isFailure)
        assertTrue(runCatching{spec.copy(visualChangedBps=10001).validate()}.isFailure)
    }
    @Test fun autonomousQueuePinsSelectedVisualBaselineInGoalIdentity(){
        val ready=spec.copy(adaptiveBudget=true,capabilityRouter=true,consensusReview=true)
        val source="c".repeat(64);val identity="d".repeat(64)
        val key=autonomousGoalKey("Goal",ready,"build","tests","",source,identity)
        assertNotEquals(key,autonomousGoalKey("Goal",ready.copy(visualBaselineSha="e".repeat(64)),"build","tests","",source,identity))
        val item=AutonomousGoal(key,"Goal",ready,"build","tests","",source,identity)
        assertEquals(item,decodeAutonomousQueue(encodeAutonomousQueue(listOf(item))).single())
    }
}
