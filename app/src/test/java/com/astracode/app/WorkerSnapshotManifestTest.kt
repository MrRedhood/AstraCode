package com.astracode.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WorkerSnapshotManifestTest{
    @Test fun exactStageMatchesAndDetectsNewInputBinaryChangeAndMode(){
        val root=Files.createTempDirectory("worker-source").toFile().canonicalFile
        val stage=Files.createTempDirectory("worker-stage").toFile().canonicalFile
        try{
            File(root,"Main.kt").writeText("val a=1")
            val asset=File(root,"assets/logo.png")
            require(asset.parentFile!!.mkdir());asset.writeBytes(byteArrayOf(1,2,3))
            val wrapper=File(root,"gradlew");wrapper.writeText("#!/bin/sh\ntrue\n")
            assertTrue(wrapper.setExecutable(true,true))
            val output=File(root,"build/out.apk");require(output.parentFile!!.mkdir());output.writeBytes(byteArrayOf(9))
            val snapshot=workerSnapshotManifest(root,stage)
            assertEquals(snapshot,workerSnapshotManifest(stage))
            assertTrue("gradlew" in snapshot.executable)
            assertEquals(setOf("Main.kt","assets/logo.png","gradlew"),snapshot.digests.keys)
            File(root,"New.kt").writeText("val added=1")
            assertNotEquals(snapshot,workerSnapshotManifest(root))
            File(root,"New.kt").delete()
            assertEquals(snapshot,workerSnapshotManifest(root))
            asset.writeBytes(byteArrayOf(1,2,4))
            assertNotEquals(snapshot.fingerprint,workerSnapshotManifest(root).fingerprint)
            asset.writeBytes(byteArrayOf(1,2,3))
            assertTrue(wrapper.setExecutable(false,false))
            assertNotEquals(snapshot,workerSnapshotManifest(root))
            assertEquals(snapshot,workerSnapshotManifest(stage))
        }finally{root.deleteRecursively();stage.deleteRecursively()}
    }
    @Test fun noSymbolicEligibleInputsAndNoSameHostDisguisedAsTwoWorkers(){
        val root=Files.createTempDirectory("worker-symlink")
        val outside=Files.createTempFile("worker-private",".kt")
        try{
            Files.write(outside,"val privateValue=1".toByteArray())
            Files.createSymbolicLink(root.resolve("Alias.kt"),outside)
            assertTrue(runCatching{workerSnapshotManifest(root.toFile())}.isFailure)
            val a=BuildWorkerDestination("dev@known.example","image-a","docker")
            val b=BuildWorkerDestination("other@known.example","image-b","podman")
            val c=BuildWorkerDestination("dev@second.example","","docker")
            assertEquals(workerExclusiveKey(a),workerExclusiveKey(b))
            assertNotEquals(workerExclusiveKey(a),workerExclusiveKey(c))
        }finally{root.toFile().deleteRecursively();Files.deleteIfExists(outside)}
    }
}
