package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class MissionRequirementEvidenceTest {
    @Test fun deterministicChecksUseOnlyRecordedStructuredEvidence() {
        val spec=MissionSpec(device=true,journey="Tap Settings\nExpect Preferences")
        val checks=MissionCheckEvidence(true,true,5,MissionDeviceEvidence.SignedJourney)
        val requirements=evaluateMissionRequirements(
            "@build\n@test-exit\n@tests 4\n@file app/Main.kt\n@contains app/Main.kt | fun main\n@device-launch\n@journey Expect Preferences\nApp is easy to use",
            mapOf("app/Main.kt" to "fun main() = Unit"),checks,spec)
        assertEquals(7,requirements.count { it.result == RequirementResult.PASSED })
        assertEquals(RequirementResult.REVIEW_ONLY,requirements.last().result)
        assertTrue(unmetExplicitRequirements(requirements).isEmpty())
        assertEquals(requirements,decodeMissionRequirements(encodeMissionRequirements(requirements)))
    }
    @Test fun missingEvidenceAndUnsafeCriteriaNeverPass() {
        val spec=MissionSpec(device=true,suggestChecks=true)
        val checks=MissionCheckEvidence(true,true,null,MissionDeviceEvidence.SignedLaunch)
        val requirements=evaluateMissionRequirements(
            "@tests 1\n@file ../../outside\n@contains app/Main.kt | fake marker\n@journey Expect Preferences\n@unsupported\n@file missing.txt",
            mapOf("app/Main.kt" to "fun main() = Unit"),checks,spec)
        assertEquals(6,unmetExplicitRequirements(requirements).size)
        assertEquals(RequirementResult.UNVERIFIED,requirements[0].result)
        assertEquals(RequirementResult.FAILED,requirements[1].result)
        assertEquals(RequirementResult.FAILED,requirements[2].result)
        assertEquals(RequirementResult.UNVERIFIED,requirements[3].result)
        assertEquals(RequirementResult.UNVERIFIED,requirements[5].result)
    }
    @Test fun noSilentTruncationAndOlderSnapshotStillReadable() {
        val rows=evaluateMissionRequirements((1..41).joinToString("\n") { "@build" },emptyMap(),
            MissionCheckEvidence(true,true),MissionSpec())
        assertEquals(RequirementResult.FAILED,rows.single().result)
        assertTrue(decodeMissionRequirements(null).isEmpty())
        val old=MissionState(MissionSpec(),"Goal","identity")
        assertEquals(old,MissionState.restore(old.snapshot()-"requirements"))
    }
    @Test fun unmetExplicitRequirementPreventsVerificationBadgeEvenOnDoneState() {
        val state=MissionState(MissionSpec(target=GoalTarget.CUSTOM),"Goal","identity",
            phase=MissionPhase.DONE,running=false,checks=MissionCheckEvidence(true,true),
            requirements=listOf(MissionRequirementEvidence("@file missing",RequirementResult.UNVERIFIED,"Not found")))
        assertTrue("Explicit acceptance checks" in state.verificationCoverage().missing)
        assertFalse(missionCompletionVerified(state))
    }
}
