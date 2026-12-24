package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.buildengine.*
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

/** Actual Android runtime proof; no host adb, Gradle dependency fetch or user project. */
class BuildProcessSessionUiTest {
    @Test fun androidBuildProcessPreservesExitAndCleansOwnedGroup(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.canonicalFile.toPath(),"build-runtime-proof").toFile()
        fun run(command:String,timeout:Long=5000)=BuildProcessRunner().run(BuildExecutionProfile(
            "Android local build session fixture",BuildTaskKind.TEST,root,root,
            listOf("/system/bin/sh","-c",command),timeoutMillis=timeout))
        try{
            val result=run("printf verified; exit 7")
            assertNull(result.failureMessage)
            assertEquals(7,result.exitCode)
            assertTrue(result.output.contains("verified"))
            val timed=run("(sleep 2; printf orphan > orphan-marker) & wait",300)
            assertNull(timed.failureMessage)
            assertTrue(timed.timedOut)
            Thread.sleep(2200)
            assertFalse(File(root,"orphan-marker").exists())
        }finally{root.deleteRecursively()}
    }

    @Test fun androidBuildWorkerReceivesLoaderPathWithoutSupervisorControlVariables(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.canonicalFile.toPath(),"build-worker-environment").toFile()
        try{
            val workerLib=File(root,"worker-libs").apply{mkdir()}.absolutePath
            val result=BuildProcessRunner().run(BuildExecutionProfile("Android worker environment fixture",
                BuildTaskKind.TEST,root,root,listOf("/system/bin/sh","-c",
                    "printf '%s|%s' \"\$LD_LIBRARY_PATH\" \"\${ASTRACODE_BUILD_ACTIVATE-unset}\""),
                environment=mapOf("LD_LIBRARY_PATH" to workerLib,"ASTRACODE_BUILD_ACTIVATE" to "caller-control-not-accepted"),
                timeoutMillis=5000))
            assertTrue(result.failureMessage.orEmpty(),result.succeeded)
            assertTrue(result.output.contains(workerLib+"|unset"))
        }finally{root.deleteRecursively()}
    }

    @Test fun androidBuildArchiveUsesActualZipProofAndCleansTemporaryCopy(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.canonicalFile.toPath(),"build-zip-proof").toFile()
        try{
            val apk=File(root,"fixture.apk")
            ZipOutputStream(apk.outputStream()).use{zip->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"));zip.write("manifest".toByteArray());zip.closeEntry()
            }
            val evidence=BuildArtifactScanner(inspectionDirectory=root).scan(root).single()
            assertTrue(evidence.validationMessage.orEmpty(),evidence.valid)
            assertEquals(64,evidence.sha256.length)
            assertTrue(root.listFiles().orEmpty().none{it.name.startsWith("astra-artifact-proof-")})
        }finally{root.deleteRecursively()}
    }
}
