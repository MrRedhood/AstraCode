package com.astracode.app
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class RemoteMissionEvidenceTest{
    @Test fun actualRemotePackagerReturnsBoundedReportsAndPreventsOverwrite(){
        val root=Files.createTempDirectory("astra-mission-worker").toFile().canonicalFile
        val destination=Files.createTempDirectory("astra-mission-receiver").toFile().canonicalFile
        try{
            val apk=File(root,"app/build/outputs/apk/debug/app-debug.apk").apply{parentFile!!.mkdirs();writeBytes(byteArrayOf(1,2,3))}
            val report=File(root,"app/build/test-results/testDebugUnitTest/TEST-fixture.xml").apply{
                parentFile!!.mkdirs();writeText("""<testsuite tests="3" failures="0" errors="0" skipped="1"></testsuite>""")
            }
            val process=ProcessBuilder("sh","-c",remoteMissionPackageScript("app",false)).directory(root).redirectErrorStream(true).start()
            val log=process.inputStream.bufferedReader().readText();assertEquals(log,0,process.waitFor())
            val zip=File(root,"build/astracode-mission-output.zip")
            val fresh=File(destination,"verified")
            assertEquals(2,unpackRemoteMissionEvidence(zip,fresh,"app",false))
            assertArrayEquals(apk.readBytes(),File(fresh,apk.relativeTo(root).path).readBytes())
            assertEquals(report.readText(),File(fresh,report.relativeTo(root).path).readText())
            assertTrue(runCatching{unpackRemoteMissionEvidence(zip,fresh,"app",false)}.isFailure)
            val bad=File(root,"bad.zip")
            ZipOutputStream(bad.outputStream()).use{out->
                listOf("app/build/outputs/apk/debug/app-debug.apk","../escape","app/build/test-results/testDebugUnitTest/TEST-fixture.xml").forEach{name->
                    out.putNextEntry(ZipEntry(name));out.write(byteArrayOf(1));out.closeEntry()
                }
            }
            val rejected=File(destination,"rejected")
            assertTrue(runCatching{unpackRemoteMissionEvidence(bad,rejected,"app",false)}.isFailure)
            assertFalse(rejected.exists());assertFalse(File(destination,"escape").exists())
        }finally{eraseCanvasPreview(root);eraseCanvasPreview(destination)}
    }
    @Test fun missionSpecPinsRemoteWorkerAndOmitsPhoneOnlyAapt2Override(){
        val worker=BuildWorkerDestination("known-host","","podman")
        val spec=MissionSpec(remoteWorker=worker.encode().toString())
        spec.validate()
        assertTrue(spec.remoteBuild)
        assertFalse(spec.commands(true,"","").first.contains("PREFIX"))
        assertTrue(MissionSpec().commands(true,"","").first.contains("PREFIX"))
        val state=MissionState(spec,"Fixture","identity",checks=MissionCheckEvidence(buildExited=true,testsExited=true,unitCount=2,remoteWorker=worker.label))
        assertEquals(spec,MissionState.restore(state.snapshot())?.spec)
        assertEquals(worker.label,MissionState.restore(state.snapshot())?.checks?.remoteWorker)
        assertTrue(runCatching{spec.copy(setup=true).validate()}.isFailure)
    }
}
