package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RegressionBisectorTest {
    @Test fun findsActualAdjacentRegressionInFreshDetachedWorktreesAndPreservesMain() {
        val root = java.nio.file.Files.createTempDirectory("bisect-fixture").toFile()
        fun run(vararg args:String): String {
            val process = ProcessBuilder(*args).directory(root).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().use { it.readText() }
            check(process.waitFor()==0) { text }
            return text.trim()
        }
        try {
            run("git","init","-b","main")
            run("git","config","user.email","fixture@example.invalid")
            run("git","config","user.name","Fixture")
            fun commit(value:String,message:String): String {
                File(root,"value.txt").writeText(value)
                File(root,"commit-marker.txt").writeText(message)
                run("git","add","value.txt","commit-marker.txt")
                run("git","commit","-m",message)
                return run("git","rev-parse","HEAD")
            }
            val good=commit("pass","one")
            val parent=commit("pass","two")
            val firstBad=commit("fail","three")
            val bad=commit("fail","four")
            val report=regressionBisectReport(run("bash","-c",regressionBisectScript(good,bad,"grep -qx pass value.txt")))
            assertTrue(report.contains(firstBad))
            assertTrue(report.contains(parent))
            assertEquals(bad,run("git","rev-parse","HEAD"))
            assertEquals("main",run("git","branch","--show-current"))
            assertEquals("fail",File(root,"value.txt").readText())
            assertEquals("",run("git","status","--porcelain"))
            assertEquals(1,run("git","worktree","list","--porcelain").lineSequence().count{it.startsWith("worktree ")})
        } finally { root.deleteRecursively() }
    }
    @Test fun refusesInvalidHashesAndIncompleteEvidence() {
        assertTrue(runCatching { regressionBisectScript("main","HEAD","true") }.isFailure)
        assertTrue(regressionBisectReport("ASTRA_BISECT:INDETERMINATE:timeout").contains("No verified"))
    }
}
