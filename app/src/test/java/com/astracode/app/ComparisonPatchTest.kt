package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ComparisonPatchTest {
    private fun patch(value:String)=validateComparisonPatch("""diff --git a/file.txt b/file.txt
--- a/file.txt
+++ b/file.txt
@@ -1 +1 @@
-base
+$value
""")
    @Test fun actualDetachedWorktreesTestBothPatchesWithoutTouchingCurrentProject() {
        val root=java.nio.file.Files.createTempDirectory("comparison-patch-fixture").toFile()
        fun run(vararg args:String):String {
            val proc=ProcessBuilder(*args).directory(root).redirectErrorStream(true).start()
            val output=proc.inputStream.bufferedReader().use { it.readText() }
            assertEquals(output,0,proc.waitFor())
            return output
        }
        try {
            run("git","init","-q")
            run("git","config","user.email","fixture@example.invalid")
            run("git","config","user.name","Fixture")
            root.resolve("file.txt").writeText("base\n")
            run("git","add","file.txt")
            run("git","commit","-qm","fixture")
            val base=run("git","rev-parse","HEAD").trim()
            val left=patch("good");val right=patch("bad")
            val output=run("bash","-c",comparisonTestScript(base,left,right,"grep -qx good file.txt"))
            val result=requireNotNull(parseLocalComparisonTest(output,base))
            assertEquals(1,result.baselineExit)
            assertEquals("0",result.left)
            assertEquals("1",result.right)
            assertEquals("base\n",root.resolve("file.txt").readText())
            assertEquals(base,run("git","rev-parse","HEAD").trim())
            assertTrue(run("git","status","--porcelain").isBlank())
            assertEquals(1,run("git","worktree","list","--porcelain").lineSequence().count { it.startsWith("worktree ") })
        } finally { root.deleteRecursively() }
    }
    @Test fun rejectsUnsafeAndUnsupportedPatchesAndIncompleteEvidence() {
        val good=patch("good").text
        assertTrue(runCatching { validateComparisonPatch(good.replace("file.txt","../outside")) }.isFailure)
        assertTrue(runCatching { validateComparisonPatch(good.replace("file.txt",".git/config")) }.isFailure)
        assertTrue(runCatching { validateComparisonPatch(good.replace("--- a/file.txt","--- a/other.txt")) }.isFailure)
        assertTrue(runCatching { validateComparisonPatch(good.replace("--- a/file.txt","new file mode 120000\n--- a/file.txt")) }.isFailure)
        assertTrue(runCatching { validateComparisonPatch(good.replace("+good","+[REDACTED]")) }.isFailure)
        assertNull(parseLocalComparisonTest("ASTRA_COMPARE:DONE","a".repeat(40)))
        assertNull(parseLocalComparisonTest("ASTRA_COMPARE:BASE:"+"a".repeat(40)+":0\nASTRA_COMPARE:PATCH:left:0\nASTRA_COMPARE:PATCH:right:1\nASTRA_COMPARE:DONE\nASTRA_COMPARE:CLEANUP_REQUIRED","a".repeat(40)))
    }
}
