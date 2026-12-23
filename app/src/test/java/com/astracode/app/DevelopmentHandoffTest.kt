package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DevelopmentHandoffTest{
    private val files=mapOf("src/Main.kt" to "class Main")
    private val transfer=DevelopmentHandoff(sourceFingerprint(files),files.size,"Finish app","sh gradlew assembleDebug","sh gradlew test","Keep local data","Build","Paused")
    @Test fun sourceBindingAndRoundTrip(){
        val decoded=DevelopmentHandoff.decode(transfer.encode())
        assertEquals(transfer,decoded)
        assertTrue(decoded.matches(files))
        assertFalse(decoded.matches(files+("src/Main.kt" to "changed")))
        assertFalse(decoded.matches(files+("src/Other.kt" to "extra")))
    }
    @Test fun authenticatedLiveLoopbackAndTamperRejection(){
        val server=ProjectTransferServer("127.0.0.1",true)
        val invite=parseHandoffInvite(handoffInvite(server.invite),true)
        val payload=sealDevelopmentHandoff(server.invite,transfer)
        val corrupt=payload.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        assertTrue(runCatching{openDevelopmentHandoff(invite,corrupt)}.isFailure)
        val executor=Executors.newSingleThreadExecutor()
        val future=executor.submit{server.serve(payload,10)}
        try{
            val bytes=ProjectTransferReceiver(invite,true).use{it.receive()}
            assertEquals(transfer,openDevelopmentHandoff(invite,bytes))
            future.get(10,TimeUnit.SECONDS)
        }finally{server.close();invite.destroy();server.invite.destroy();executor.shutdownNow()}
    }
    @Test fun portableWorkerCheckpointCarriesReviewedProposalsAndBudget(){
        val plan=org.json.JSONObject("""{"summary":"Update project","tasks":[{"role":"Developer","task":"Edit Main","files":["src/Main.kt"],"after":[]},{"role":"Tester","task":"Add checks","files":["src/Test.kt"],"after":[1]}]}""")
        val parts=assignments(plan)
        val graph=missionAssignmentGraph(parts,assignmentWaves(parts,1))
        val state=MissionState(MissionSpec(target=GoalTarget.CUSTOM,criteria="Tests pass"),"Finish app","private-identity",phase=MissionPhase.IMPLEMENT,plan=plan.toString(),
            wave=1,staged=mapOf("src/Main.kt" to "class Main { fun value() = 1 }"),sourceId=sourceFingerprint(files),running=false,calls=3,commands=1,tokens=4000,build="build script",tests="test script",validatedWorkers=setOf(0),assignmentGraph=graph)
        val exact=transfer.copy(checkpoint=portableMissionCheckpoint(state,1),slots=1)
        val server=ProjectTransferServer("127.0.0.1",true)
        val invite=parseHandoffInvite(handoffInvite(server.invite),true)
        val payload=sealDevelopmentHandoff(server.invite,exact)
        val executor=Executors.newSingleThreadExecutor()
        val future=executor.submit{server.serve(payload,10)}
        val recovered=try{val bytes=ProjectTransferReceiver(invite,true).use{it.receive()};future.get(10,TimeUnit.SECONDS);openDevelopmentHandoff(invite,bytes)}finally{server.close();invite.destroy();server.invite.destroy();executor.shutdownNow()}
        recovered.validateProposals(files)
        val resumed=requireNotNull(recovered.portableMission())
        assertEquals("portable",resumed.identity);assertEquals(state.staged,resumed.staged);assertEquals(3,resumed.calls)
        assertEquals(1,resumed.wave);assertEquals(setOf(0),resumed.validatedWorkers);assertFalse(resumed.running)
        assertEquals(MissionCheckEvidence(),resumed.checks)
        assertTrue(runCatching{recovered.validateProposals(files+("src/Main.kt" to "different"))}.isFailure)
        assertTrue(runCatching{portableMissionCheckpoint(state.copy(phase=MissionPhase.APPLY),1)}.isFailure)
        assertTrue(runCatching{exact.copy(checkpoint=portableMissionCheckpoint(state.copy(staged=mapOf("src/Test.kt" to "unexpected")),1)).validate()}.isFailure)
    }
}
