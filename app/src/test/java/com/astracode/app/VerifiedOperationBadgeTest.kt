package com.astracode.app

import com.astracode.buildengine.BuildExecutionResult
import org.junit.Assert.*
import org.junit.Test

class VerifiedOperationBadgeTest {
    @Test fun aSuccessfulExitNotThePrintedMessageTriggersTheBuildBadge() {
        val result = BuildExecutionResult("testDebug",0,false,false,10L,"Success",false)
        assertEquals(42L,buildAchievementTimestamp(result,42L))
        assertNull(buildAchievementTimestamp(result.copy(exitCode = 1),42L))
        assertNull(buildAchievementTimestamp(result.copy(exitCode = null),42L))
        assertNull(buildAchievementTimestamp(result.copy(cancelled = true),42L))
        assertNull(buildAchievementTimestamp(result.copy(timedOut = true),42L))
        assertNull(buildAchievementTimestamp(result.copy(failureMessage = "Not verified"),42L))
    }

    @Test fun aMissionNeedsRunEvidenceAndRequestedDeviceResult() {
        val state = MissionState(MissionSpec(device = true),"Fix settings","id",
            phase = MissionPhase.DONE,running = false, artifacts = mapOf("debug.apk" to "recorded"),
            checks = MissionCheckEvidence(true,true,3,MissionDeviceEvidence.SignedJourney))
        assertTrue(missionCompletionVerified(state))
        assertFalse(missionCompletionVerified(state.copy(running = true)))
        assertFalse(missionCompletionVerified(state.copy(phase = MissionPhase.REVIEW)))
        assertFalse(missionCompletionVerified(state.copy(checks = state.checks.copy(unitCount = null))))
        assertFalse(missionCompletionVerified(state.copy(checks = state.checks.copy(device = MissionDeviceEvidence.NotRecorded))))
    }
}
