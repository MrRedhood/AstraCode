package com.astracode.app

import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*

class OfflineRuntimePackTest {
    private val baseline="a".repeat(64)
    private val manifest="b".repeat(64)
    private val id="c".repeat(32)
    private val plan=mapOf("python" to "3.12.1","libdep" to "1:2.0")
    @Test fun completePlanIncludesDependenciesButRejectsChanges(){
        val text="""0 upgraded, 2 newly installed, 0 to remove and 0 not upgraded.
Inst python (3.12.1 repo [aarch64])
Inst libdep (1:2.0 repo [aarch64])"""
        assertEquals(plan,parseOfflinePlan(setOf("python"),text))
        assertTrue(runCatching{parseOfflinePlan(setOf("python"),text.replace("0 upgraded","1 upgraded"))}.isFailure)
        assertTrue(runCatching{parseOfflinePlan(setOf("python"),text.replace("2 newly installed","3 newly installed"))}.isFailure)
        assertTrue(runCatching{parseOfflinePlan(setOf("python"),text+"\nRemv important")}.isFailure)
        assertTrue(runCatching{parseOfflinePlan(setOf("other"),text)}.isFailure)
    }
    @Test fun boundedScriptsRequireBaselineExactPackagesAndOfflineInstall(){
        val pack=OfflineRuntimePack(id,baseline,manifest,plan)
        val download=offlineDownload(id,baseline,plan)
        assertTrue(download.contains("apt-get download"))
        assertTrue(download.contains("dpkg-deb -f"))
        assertTrue(download.contains("sha256sum ./*.deb"))
        assertTrue(download.contains(baseline))
        val install=offlineInstall(pack,false)
        assertTrue(install.contains("--no-download --no-upgrade --no-remove install ./*.deb"))
        assertTrue(install.contains("sha256sum -c manifest.sha256"))
        assertTrue(install.contains(manifest))
        assertFalse(install.contains("apt-get download"))
        assertFalse(install.contains("apt-get update"))
        assertTrue(offlineInstall(pack,true).contains("apt-get -s --no-download"))
        assertTrue(runCatching{offlineDownload("../bad",baseline,plan)}.isFailure)
        assertTrue(runCatching{offlineDownload(id,baseline,mapOf("x" to "1';bad"))}.isFailure)
    }
    @Test fun packagePackPublicationDoesNotOverwriteExistingCache(){
        val root=Files.createTempDirectory("astra-offline-pack-publication").toFile()
        try{
            val destination=File(root,id).apply{mkdir()}
            File(destination,"receipt").writeText("first")
            val tmp=File(root,"candidate").apply{mkdir()}
            File(tmp,"receipt").writeText("second")
            val lines=offlineDownload(id,baseline,plan).lines()
            val start=lines.indexOfFirst{it.startsWith("mv -T -n --")}
            val script="set -eu\n"+lines.subList(start,start+3).joinToString("\n")
            val p=ProcessBuilder("bash","-c",script).apply{
                environment()["tmp"]=tmp.path
                environment()["root"]=root.path
            }.start()
            assertTrue(p.waitFor(10,TimeUnit.SECONDS));assertNotEquals(0,p.exitValue())
            assertTrue(tmp.isDirectory)
            assertEquals("first",File(destination,"receipt").readText())
            assertEquals(listOf("receipt"),destination.list()!!.toList())
        }finally{root.deleteRecursively()}
    }
    @Test fun generatedShellParsesWithoutExecuting(){
        val pack=OfflineRuntimePack(id,baseline,manifest,plan)
        listOf(offlineProbe(setOf("python")),offlineDownload(id,baseline,plan),offlineInstall(pack,true),offlineInstall(pack,false)).forEach{script->
            val process=ProcessBuilder("bash","-n").redirectErrorStream(true).start()
            process.outputStream.use{it.write(script.toByteArray())}
            val output=process.inputStream.bufferedReader().readText()
            assertEquals(output,0,process.waitFor())
        }
    }
}
