package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionRecoveryTest {
    @Test fun repairsOnlyRecognizedSourceOrAcceptanceFailure() {
        val examples=listOf("Build failed\ne: Main.kt: Unresolved reference: X",
            "Tests failed\njava.lang.AssertionError: mismatch",
            "Output verification failed · No passing unit tests found.",
            "Independent acceptance checks not satisfied:\nSource contains expected literal",
            "Review did not pass · Missing implementation of the requested setting.")
        examples.forEach { assertEquals(it,MissionRecoveryKind.RepairSource,recoveryDecision(it).kind) }
    }
    @Test fun environmentOrInvalidEvidenceNeverTriggerSpeculativeEdit() {
        val examples=listOf("Build failed\nCould not resolve all dependencies: HTTP 429",
            "Build failed\nCompilation error: no space left on device",
            "Tests failed\nAuthentication failed","Device test failed · device unauthorized")
        examples.forEach { assertEquals(it,MissionRecoveryKind.PauseEnvironment,recoveryDecision(it).kind) }
        assertEquals(MissionRecoveryKind.PauseEvidence,recoveryDecision("Output verification failed · Missing or stale output").kind)
        assertEquals(MissionRecoveryKind.PauseEvidence,recoveryDecision("Independent acceptance checks not satisfied:\nDevice check unverified").kind)
        assertEquals(MissionRecoveryKind.PauseEvidence,recoveryDecision("Reviewer evidence missing").kind)
        val missing=MissionConsensusEvidence("key","Reviewer",ConsensusVerdict.UNAVAILABLE,"No response.")
        assertEquals(MissionRecoveryKind.PauseEvidence,recoveryDecision("Review did not pass",listOf(missing)).kind)
        assertEquals(MissionRecoveryKind.PauseUnknown,recoveryDecision("Build failed\nProcess exited 42").kind)
        assertNull(dependencyRetry("gradle build","Could not download: no space left on device"))
        assertNull(dependencyRetry("gradle build","Could not resolve cache: permission denied"))
    }
}
