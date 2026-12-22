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

    @Test fun requestedJourneyAndBundleCannotBeReplacedByLaunchOnlyOrSparseArtifacts() {
        val base = MissionState(MissionSpec(target = GoalTarget.BUNDLE, device = true, journey = "Expect Home"),
            "Build", "id", phase = MissionPhase.DONE, running = false, artifacts = mapOf("app-debug.apk" to "hash"),
            checks = MissionCheckEvidence(true, true, 2, MissionDeviceEvidence.SignedLaunch))
        assertFalse(missionCompletionVerified(base))
        assertEquals(listOf("Bundle evidence", "Matching-APK UI checks"), base.verificationCoverage().missing)
        val complete = base.copy(artifacts = base.artifacts + ("app-debug.aab" to "hash"),
            checks = base.checks.copy(device = MissionDeviceEvidence.SignedJourney))
        assertTrue(missionCompletionVerified(complete))
        assertFalse(missionCompletionVerified(complete.copy(running = true)))
        assertEquals("Configured checks and device journey passed", complete.verificationCoverage().label)
    }

    @Test fun customSuccessfulCommandsDoNotImplyKnownTestCount() {
        val state = MissionState(MissionSpec(target = GoalTarget.CUSTOM), "Test", "id",
            phase = MissionPhase.DONE, running = false, checks = MissionCheckEvidence(true, true))
        assertTrue(state.verificationCoverage().missing.isEmpty())
        assertEquals("Configured commands passed · test count unknown", state.verificationCoverage().label)
    }
}
