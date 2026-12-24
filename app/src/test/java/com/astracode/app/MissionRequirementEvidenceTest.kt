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

    @Test fun missingPartialDuplicateOrUnresolvedExplicitReceiptsCannotVerifyHistoricalMission(){
        val criteria="@build\n@file Main.kt\n@contains Main.kt | marker"
        val spec=MissionSpec(target=GoalTarget.CUSTOM,criteria=criteria)
        val checks=MissionCheckEvidence(true,true)
        val state=MissionState(spec,"Goal","identity",phase=MissionPhase.DONE,running=false,checks=checks)
        val legacyMissing=requireNotNull(MissionState.restore(state.snapshot()-"requirements"))
        assertFalse(missionCompletionVerified(legacyMissing))
        assertTrue("Explicit acceptance checks" in legacyMissing.verificationCoverage().missing)
        val observed=evaluateMissionRequirements(criteria,mapOf("Main.kt" to "// marker"),checks,spec)
        assertTrue(observed.all{it.result==RequirementResult.PASSED&&it.criterionId!=null})
        assertTrue(missionCompletionVerified(state.copy(requirements=observed)))
        assertTrue(missionCompletionVerified(requireNotNull(MissionState.restore(state.copy(requirements=observed).snapshot()))))
        val legacyShort=observed.map{it.copy(criterionId=null)}
        assertTrue(missionCompletionVerified(state.copy(requirements=legacyShort)))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.dropLast(1))))
        assertFalse(missionCompletionVerified(state.copy(requirements=listOf(observed[0],observed[0],observed[2]))))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.reversed())))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.mapIndexed{i,row->
            if(i==1)row.copy(criterion="@file Other.kt")else row
        })))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.mapIndexed{i,row->
            if(i==1)row.copy(criterionId=observed[0].criterionId)else row
        })))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.mapIndexed{i,row->
            if(i==1)row.copy(result=RequirementResult.REVIEW_ONLY)else row
        })))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.mapIndexed{i,row->
            if(i==1)row.copy(detail="")else row
        })))
        val mixedSpec=spec.copy(criteria=criteria+"\nImprove perceived usability")
        val mixed=evaluateMissionRequirements(mixedSpec.criteria,mapOf("Main.kt" to "// marker"),checks,mixedSpec)
        assertTrue(explicitMissionRequirementCoverageSatisfied(mixedSpec.criteria,mixed))
        assertFalse(missionCompletionVerified(state.copy(spec=mixedSpec,requirements=mixed))) // NL assessment still required.
        assertFalse("Explicit acceptance checks" in state.copy(spec=mixedSpec,requirements=mixed).verificationCoverage().missing)
    }
    @Test fun longCriterionReceiptIdentityPreventsTruncatedLegacyOrDuplicateEvidence(){
        val path="src/"+"x".repeat(140)+".kt"
        val marker="y".repeat(180)
        val criteria="@contains $path | ${marker}A\n@contains $path | ${marker}B"
        val spec=MissionSpec(target=GoalTarget.CUSTOM,criteria=criteria)
        val checks=MissionCheckEvidence(true,true)
        val observed=evaluateMissionRequirements(criteria,mapOf(path to "$marker"+"A "+marker+"B"),checks,spec)
        assertEquals(observed[0].criterion,observed[1].criterion) // historical display alone is ambiguous.
        assertNotEquals(observed[0].criterionId,observed[1].criterionId)
        assertTrue(observed.all{it.result==RequirementResult.PASSED})
        val state=MissionState(spec,"Goal","identity",phase=MissionPhase.DONE,running=false,checks=checks,requirements=observed)
        assertTrue(missionCompletionVerified(state))
        assertFalse(missionCompletionVerified(state.copy(requirements=observed.map{it.copy(criterionId=null)})))
        assertFalse(missionCompletionVerified(state.copy(requirements=listOf(observed[0],observed[0]))))
        assertEquals(state,MissionState.restore(state.snapshot()))
    }
}
