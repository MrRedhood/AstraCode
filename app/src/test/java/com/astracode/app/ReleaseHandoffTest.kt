package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class ReleaseHandoffTest{
    @Test fun actualHandoffContainsOnlyVerifiedArtifactNotesAndReceipt(){
        val root=Files.createTempDirectory("release-handoff").toFile()
        try{
            val signed=File(root,"app-release.apk").apply{writeText("fixture artifact bytes")}
            val hash=signed.inputStream().use{cacheDigest(it)}
            val commands=releaseAssistantCommands("app","release",false)
            assertTrue(commands.first.contains(":app:assembleRelease"))
            assertTrue(commands.second.contains(":app:testReleaseUnitTest"))
            assertTrue(commands.second.contains(":app:lintRelease"))
            val offline=releaseAssistantCommands("app","release",false,"8.14.3")
            assertTrue(offline.first.contains("--offline"))
            assertTrue(offline.first.contains("ASTRA_LOCAL_GRADLE:"))
            assertFalse(offline.first.contains("sh gradlew"))
            assertFalse(offline.second.contains("sh gradlew"))
            assertTrue(offline.second.contains(":app:testReleaseUnitTest"))
            val receipt=ReleaseHandoffReceipt("a".repeat(40),"b".repeat(64),"app-release.apk",hash,signed.length(),"c".repeat(64),commands.first,commands.second,1,3,"test compatibility")
            val notes=localReleaseNotes("abcdef1\tFix crash\nabcdef2\tImprove design")
            val target=File(root,"handoff.zip")
            buildReleaseHandoff(signed,target,receipt,notes)
            ZipFile(target).use{zip->
                assertEquals(setOf("app-release.apk","release-notes.md","release-receipt.json"),zip.entries().asSequence().map{it.name}.toSet())
                assertEquals(hash,zip.getInputStream(zip.getEntry("app-release.apk")).use{cacheDigest(it)})
                assertTrue(zip.getInputStream(zip.getEntry("release-receipt.json")).bufferedReader().readText().contains("passingReleaseUnitTests"))
            }
            assertTrue(runCatching{releaseAssistantCommands("../bad","release",false)}.isFailure)
        }finally{root.deleteRecursively()}
    }
    @Test fun requiresFreshActualPassingReleaseTestReports(){
        val root=Files.createTempDirectory("release-unit-count").toFile()
        try{
            val folder=File(root,"app/build/test-results/testReleaseUnitTest").apply{mkdirs()}
            val time=System.currentTimeMillis()
            val report=File(folder,"TEST-example.xml").apply{writeText("<testsuite tests=\"4\" skipped=\"1\" failures=\"0\" errors=\"0\"></testsuite>")}
            assertEquals(3,releaseUnitTestCount(root,"app","release",time))
            report.writeText("<testsuite tests=\"4\" skipped=\"1\" failures=\"1\" errors=\"0\"></testsuite>")
            assertTrue(runCatching{releaseUnitTestCount(root,"app","release",time)}.isFailure)
        }finally{root.deleteRecursively()}
    }
}
