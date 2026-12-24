package com.astracode.app

import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiWorker
import org.junit.Assert.*
import org.junit.Test

class MissionAuthorProvenanceTest{
    private val primary=reviewerRouteKey("openai","primary")
    private val alternateWorker=AiWorker("Independent reviewer",AiProvider.ANTHROPIC,"actual-author")
    private val alternate=reviewerRouteKey(alternateWorker.provider.id,alternateWorker.model)
    private val independent=AiWorker("Reviewer",AiProvider.GOOGLE_GEMINI,"independent")
    private fun state(proof:MissionAuthorProvenance)=MissionState(MissionSpec(GoalTarget.CUSTOM,consensusReview=true),
        "goal","identity",phase=MissionPhase.IMPLEMENT,authorRoutes=proof.routes,authorProvenanceId=proof.id)

    @Test fun durableReservationSupersetRestoresActualAuthorAfterCrashBeforeCheckpoint(){
        val first=prepareMissionAuthorProof(null,primary)
        val checkpoint=state(first)
        val reserved=first.reserve(alternate)
        // Simulated loss of process memory: the old mission checkpoint does not
        // contain the author that was reserved before the provider call.
        val restoredCheckpoint=requireNotNull(MissionState.restore(checkpoint.snapshot()))
        assertEquals(setOf(primary),restoredCheckpoint.authorRoutes)
        val resumed=prepareMissionAuthorProof(restoredCheckpoint,primary,reserved.encode())
        assertEquals(setOf(primary,alternate),resumed.routes)
        assertEquals(listOf(independent),selectConsensusReviewers(listOf(alternateWorker,independent),resumed.routes))
        assertFalse(resumed.encode().values.any{it.contains("actual-author")||it.contains("anthropic")})
    }
    @Test fun newlyStartedMissionCannotInheritOrAcceptAnotherMissionsReservations(){
        val first=prepareMissionAuthorProof(null,primary).reserve(alternate)
        val next=prepareMissionAuthorProof(null,primary)
        assertNotEquals(first.id,next.id)
        assertNotEquals(missionAuthorProvenanceSlot(first.id),missionAuthorProvenanceSlot(next.id))
        assertEquals(setOf(primary),next.routes)
        assertEquals(listOf(alternateWorker,independent),selectConsensusReviewers(listOf(alternateWorker,independent),next.routes))
        assertTrue(runCatching{prepareMissionAuthorProof(state(next),primary,first.encode())}.isFailure)
    }
    @Test fun strictLegacyMissingOrRolledBackProvenanceFailsClosed(){
        val old=MissionState(MissionSpec(GoalTarget.CUSTOM,resume=true,consensusReview=true),"goal","identity",
            phase=MissionPhase.PLAN,authorRoutes=setOf(primary))
        assertFalse(old.canResumeAutomatically)
        assertTrue(runCatching{prepareMissionAuthorProof(old,primary)}.isFailure)
        val fresh=prepareMissionAuthorProof(null,primary)
        val advanced=fresh.reserve(alternate)
        assertTrue(runCatching{prepareMissionAuthorProof(state(advanced),primary,fresh.encode())}.isFailure)
        assertTrue(runCatching{prepareMissionAuthorProof(state(fresh),primary,emptyMap())}.isFailure)
        assertTrue(runCatching{verifyMissionAuthorProof(state(fresh),fresh.encode(),setOf(alternate))}.isFailure)
        assertTrue(runCatching{MissionAuthorProvenance.decode(fresh.encode()+("routes" to "plain-provider-model"))}.isFailure)
        assertTrue(runCatching{MissionAuthorProvenance.decode(fresh.encode()+("routes" to "$primary,$primary"))}.isFailure)
        val oldNonStrict=old.copy(spec=old.spec.copy(consensusReview=false))
        val migrated=prepareMissionAuthorProof(oldNonStrict,primary)
        assertEquals(setOf(primary),migrated.routes)
        assertTrue(validMissionAuthorProvenanceId(migrated.id))
    }
}
