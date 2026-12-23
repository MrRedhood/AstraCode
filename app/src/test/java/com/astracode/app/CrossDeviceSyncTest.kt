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
        val packet=CrossDeviceSyncPacket("demo",hashes,remote,sourceRemovalsDeclared=true,removedSources=setOf("source:Delete.kt"))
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
    // Produce a standards-valid RGB PNG using only Android/JVM portable APIs.
    // The two colors yield distinct actual image payloads and CRC-checked chunks.
    private fun png(color:Int):String{
        val bytes=java.io.ByteArrayOutputStream()
        val out=java.io.DataOutputStream(bytes)
        out.write(byteArrayOf(0x89.toByte(),0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a))
        fun chunk(type:String,data:ByteArray){
            val name=type.toByteArray(Charsets.US_ASCII)
            val crc=java.util.zip.CRC32().apply{update(name);update(data)}
            out.writeInt(data.size);out.write(name);out.write(data);out.writeInt(crc.value.toInt())
        }
        val header=java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(header).use{h->h.writeInt(3);h.writeInt(3);h.writeByte(8);h.writeByte(2);h.writeByte(0);h.writeByte(0);h.writeByte(0)}
        chunk("IHDR",header.toByteArray())
        val compressed=java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(compressed).use{z->
            repeat(3){z.write(0);repeat(3){z.write((color ushr 16) and 255);z.write((color ushr 8) and 255);z.write(color and 255)}}
        }
        chunk("IDAT",compressed.toByteArray());chunk("IEND",byteArrayOf())
        out.flush()
        return java.util.Base64.getEncoder().encodeToString(bytes.toByteArray())
    }
    @Test fun binaryReconciliationRequiresExplicitAbsenceAndPreservesLocalAsset(){
        val key="asset:assets/logo.png";val original=png(0xff0000);val changed=png(0x00ff00)
        val initial=meta()+mapOf(key to original)
        val base=syncHashes(initial)
        val omitted=CrossDeviceSyncPacket("demo",base,meta(),true)
        assertEquals(SyncDecision.KEEP_LOCAL,crossDeviceSyncDiff(initial,base,omitted).single{it.key==key}.decision)
        val deleted=omitted.copy(removedAssets=setOf(key))
        assertEquals(SyncDecision.TAKE_REMOTE,crossDeviceSyncDiff(initial,base,deleted).single{it.key==key}.decision)
        assertEquals(SyncDecision.CONFLICT,crossDeviceSyncDiff(initial+mapOf(key to changed),base,deleted).single{it.key==key}.decision)
        val exact=CrossDeviceSyncPacket("demo",base,meta()+mapOf(key to changed),true)
        assertEquals(exact,CrossDeviceSyncPacket.decode(exact.encode()))
        assertEquals(SyncDecision.TAKE_REMOTE,crossDeviceSyncDiff(initial,base,exact).single{it.key==key}.decision)
        val legacy=CrossDeviceSyncPacket("demo",syncHashes(meta()),meta())
        assertTrue(crossDeviceSyncDiff(initial,base,legacy).none{it.key==key})
        assertTrue(runCatching{exact.copy(current=meta()+mapOf(key to "YQ==")).validate()}.isFailure)
        assertTrue(runCatching{exact.copy(assetsIncluded=false).validate()}.isFailure)
    }
    @Test fun binaryAssetWriteUndoAndExactTrashGuard(){
        val folder=java.nio.file.Files.createTempDirectory("sync-assets")
        val path="assets/logo.png";val red=png(0xff0000);val green=png(0x00ff00)
        try{
            com.astracode.filesystem.FileManagementSystem(folder).use{storage->
                storage.writeBytes(path,syncAssetBytes(path,red))
                val change=SyncAssetJournal(path,red,green)
                assertEquals(change,SyncAssetJournal.restore(change.encode()))
                applySyncAsset(storage,change)
                assertArrayEquals(syncAssetBytes(path,green),storage.readBytes(path))
                applySyncAsset(storage,change,true)
                assertArrayEquals(syncAssetBytes(path,red),storage.readBytes(path))
                val remove=SyncAssetJournal(path,red,null)
                storage.writeBytes(path,syncAssetBytes(path,green))
                assertTrue(runCatching{applySyncAsset(storage,remove)}.isFailure)
                assertArrayEquals(syncAssetBytes(path,green),storage.readBytes(path))
                storage.writeBytes(path,syncAssetBytes(path,red))
                applySyncAsset(storage,remove)
                assertFalse(storage.exists(path))
                assertTrue(com.astracode.app.storage.WorkspaceSafety.listTrash(storage).any{it.originalPath==path})
                applySyncAsset(storage,remove,true)
                assertArrayEquals(syncAssetBytes(path,red),storage.readBytes(path))
            }
        }finally{folder.toFile().deleteRecursively()}
    }
    @Test fun omittedLegacyOrProtectedSourceNeverBecomesDeletionWithoutExplicitPrivateAbsence(){
        val initial=meta()+mapOf("source:Private.kt" to "val old=1","source:Removed.kt" to "val old=2")
        val base=syncHashes(initial)
        val omitted=CrossDeviceSyncPacket("demo",base,meta())
        assertTrue(crossDeviceSyncDiff(initial,base,omitted).filter{it.key.startsWith("source:")}.all{it.decision==SyncDecision.KEEP_LOCAL})
        val root=java.nio.file.Files.createTempDirectory("sync-omission")
        try{
            com.astracode.filesystem.FileManagementSystem(root).use{storage->
                storage.writeText("Private.kt","val changed=3")
                val confirmed=confirmedSyncSourceRemovals(storage,base,meta())
                assertEquals(setOf("source:Removed.kt"),confirmed)
                val safe=CrossDeviceSyncPacket("demo",base,meta(),sourceRemovalsDeclared=true,removedSources=confirmed)
                val decoded=CrossDeviceSyncPacket.decode(safe.encode())
                assertEquals(safe,decoded)
                val rows=crossDeviceSyncDiff(initial,base,decoded).associateBy{it.key}
                assertEquals(SyncDecision.KEEP_LOCAL,rows.getValue("source:Private.kt").decision)
                assertEquals(SyncDecision.TAKE_REMOTE,rows.getValue("source:Removed.kt").decision)
                assertEquals(SyncDecision.CONFLICT,crossDeviceSyncDiff(initial+mapOf("source:Removed.kt" to "val changed=4"),base,decoded).single{it.key=="source:Removed.kt"}.decision)
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
