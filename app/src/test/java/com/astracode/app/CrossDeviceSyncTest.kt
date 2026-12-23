package com.astracode.app

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class CrossDeviceSyncTest{
    private fun meta()=mapOf("settings:architecture" to "Layers","settings:coding" to "Formatting","settings:testing" to "Tests","settings:quality" to "",
        "progress:goal" to "Build demo","progress:build" to "build","progress:tests" to "test","progress:notes" to "Draft","progress:phase" to "Draft")
    @Test fun threeWayReconciliationPreservesLocalChangesAndFlagsConflicts(){
        val base=meta()+mapOf("source:A.kt" to "val a=1","source:B.kt" to "val b=1","source:C.kt" to "val c=1","source:Delete.kt" to "val x=1")
        val hashes=syncHashes(base)
        val local=base+mapOf("source:A.kt" to "val a=2","source:C.kt" to "val c=3","settings:coding" to "Local style")
        val remote=base.filterKeys{it!="source:Delete.kt"}+mapOf("source:B.kt" to "val b=2","source:C.kt" to "val c=4","progress:notes" to "Peer update")
        val packet=CrossDeviceSyncPacket("demo",hashes,remote)
        val cases=crossDeviceSyncDiff(local,hashes,packet).associateBy{it.key}
        assertEquals(SyncDecision.KEEP_LOCAL,cases.getValue("source:A.kt").decision)
        assertEquals(SyncDecision.TAKE_REMOTE,cases.getValue("source:B.kt").decision)
        assertEquals(SyncDecision.CONFLICT,cases.getValue("source:C.kt").decision)
        assertNull(cases.getValue("source:Delete.kt").remote)
        assertEquals(SyncDecision.TAKE_REMOTE,cases.getValue("source:Delete.kt").decision)
        assertEquals(SyncDecision.KEEP_LOCAL,cases.getValue("settings:coding").decision)
        assertEquals(SyncDecision.TAKE_REMOTE,cases.getValue("progress:notes").decision)
        assertEquals(SyncDecision.CONFLICT,crossDeviceSyncDiff(local,hashes+("source:B.kt" to "f".repeat(64)),packet).single{it.key=="source:B.kt"}.decision)
    }
    @Test fun actualPrivateSocketAndAuthenticatedEncryptedSnapshotRejectTampering(){
        val current=meta()+mapOf("source:Main.kt" to "val sample=42")
        val exact=CrossDeviceSyncPacket("demo",syncHashes(current),current)
        val server=ProjectTransferServer("127.0.0.1",true)
        val client=parseCrossSyncInvite(crossSyncInvite(server.invite),true)
        val payload=sealCrossDeviceSync(server.invite,exact)
        val executor=Executors.newSingleThreadExecutor()
        try{
            val transfer=executor.submit{server.serve(payload,15)}
            val received=ProjectTransferReceiver(client,true).receive()
            transfer.get(15,TimeUnit.SECONDS)
            assertEquals(exact,openCrossDeviceSync(client,received))
            val corrupted=received.copyOf();corrupted[corrupted.lastIndex]=(corrupted.last().toInt() xor 1).toByte()
            assertTrue(runCatching{openCrossDeviceSync(client,corrupted)}.isFailure)
            assertFalse(received.toString(Charsets.ISO_8859_1).contains("val sample=42"))
            assertTrue(runCatching{CrossDeviceSyncPacket("demo",syncHashes(current),current+("source:../escape.kt" to "bad")).validate()}.isFailure)
            assertTrue(runCatching{CrossDeviceSyncPacket("demo",syncHashes(current),current+("settings:permissions" to "Full access")).validate()}.isFailure)
        }finally{payload.fill(0);client.destroy();server.invite.destroy();server.close();executor.shutdownNow()}
    }
}
