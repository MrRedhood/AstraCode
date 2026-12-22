package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionVerificationEvidenceTest {
    @Test fun signedLaunchIsNotReportedAsVerifiedUiJourney() {
        val state = MissionState(MissionSpec(device = true),"Build test","test",
            phase = MissionPhase.DONE, checks = MissionCheckEvidence(true,true,4,MissionDeviceEvidence.SignedLaunch))
        val restored = requireNotNull(MissionState.restore(state.snapshot()))
        assertEquals(state.checks,restored.checks)
        assertTrue(restored.verificationLabels().any { it.contains("4 passing unit tests") })
        assertTrue(restored.verificationLabels().any { it.contains("launched") })
        assertFalse(restored.verificationLabels().any { it.contains("passed the UI checks") })
    }

    @Test fun savedNarrativeAndExitStatusAreNotTestProof() {
        val state = MissionState(MissionSpec(target = GoalTarget.CUSTOM),"Test","test", phase = MissionPhase.DONE,
            evidence = listOf("99 unit tests passed"), checks = MissionCheckEvidence(true,true))
        assertTrue(state.verificationLabels().any { it.contains("exit code does not prove") })
        assertFalse(state.verificationLabels().any { it.contains("99") })
        val old = requireNotNull(MissionState.restore(state.snapshot().filterKeys { !it.startsWith("check") }))
        assertEquals(MissionCheckEvidence(),old.checks)
        assertTrue(old.verificationLabels().single().contains("older run"))
    }
}
