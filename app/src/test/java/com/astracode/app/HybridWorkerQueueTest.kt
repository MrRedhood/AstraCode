package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class HybridWorkerQueueTest{
    @Test fun realShellTransferReturnsVerifiedArtifactAndRemoteVersionFrame(){
        val root=Files.createTempDirectory("worker-receiver").toFile().canonicalFile
        val stage=Files.createTempDirectory("worker-source").toFile().canonicalFile
        val bin=Files.createTempDirectory("worker-fixture-bin").toFile().canonicalFile
        try{
            val text="val fixture = 7\n";File(stage,"a.kt").writeText(text)
            // Execute the actual remote shell body locally using an SSH argv fixture. No external host is contacted.
            File(bin,"ssh").apply{writeText("#!/bin/sh\nfor last; do :; done\nexec sh -c \""+'$'+"last\"\n");setExecutable(true)}
            val script=workerScript("fixture","", "podman",listOf("a.kt"),"mkdir -p build && cp a.kt build/out.bin","build/out.bin","0123456789ab",stage.absolutePath)
            assertTrue(script.contains("StrictHostKeyChecking=yes"))
            val proc=ProcessBuilder("bash","-c",script).directory(root).redirectErrorStream(true).apply{
                environment()["PATH"]=bin.absolutePath+":"+environment()["PATH"]
            }.start()
            val reader=java.util.concurrent.Executors.newSingleThreadExecutor()
            try{
                val future=reader.submit(java.util.concurrent.Callable{proc.inputStream.bufferedReader().readText()})
                assertTrue(proc.waitFor(60,TimeUnit.SECONDS));val log=future.get(5,TimeUnit.SECONDS)
                assertEquals(log,0,proc.exitValue())
                val result=parseWorkerResult(log)
                assertEquals(cacheDigest(text.byteInputStream()),result.sha256)
                assertEquals(text,File(root,result.path).readText())
                assertTrue(result.versions.contains("SDK"))
            }finally{proc.destroyForcibly();reader.shutdownNow()}
        }finally{eraseCanvasPreview(root);eraseCanvasPreview(stage);eraseCanvasPreview(bin)}
    }
    @Test fun durableQueueRecoversInterruptedWithoutReexecutionAndDistributesCompatibleWorkers(){
        val workers=parseBuildWorkerList("build@a | podman | image:v1\nbuild@b | docker | image:v1")
        assertEquals(workers.reversed(),orderedBuildWorkers(workers,listOf(workers[0].label)))
        assertTrue(workerProbeCompatible("ASTRA-PROBE-DONE\n"))
        assertFalse(workerProbeCompatible("MISSING-java\nASTRA-PROBE-DONE\n"))
        val job=HybridBuildTask("0123456789ab",DevProfile.NATIVE,mapOf("compile" to "sh gradlew","verify" to "sh gradlew test","output" to "build/out.apk"),workers,"a".repeat(64),false,HybridBuildPhase.RUNNING,workers[0].label)
        val recovered=recoverHybridQueue(decodeHybridQueue(encodeHybridQueue(listOf(job)))).single()
        assertEquals(HybridBuildPhase.INTERRUPTED,recovered.phase)
        assertEquals(job.source,recovered.source)
        assertEquals(job.workers,recovered.workers)
        assertTrue(runCatching{encodeHybridQueue(listOf(job,job))}.isFailure)
    }
}
