package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LocalMutationExecutionTest{
    @Test fun actualMutationCommandsRejectOneAndLeaveOtherSurviving(){
        val root=java.nio.file.Files.createTempDirectory("local-mutation-fixture").toFile()
        fun run(vararg args:String):String{
            val process=ProcessBuilder(*args).directory(root).redirectErrorStream(true).start()
            val output=process.inputStream.bufferedReader().use{it.readText()}
            assertEquals(output,0,process.waitFor())
            return output
        }
        try{
            run("git","init","-q")
            run("git","config","user.email","fixture@example.invalid")
            run("git","config","user.name","Fixture")
            val path="logic.py"
            val source="def enabled():\n    return True\n\ndef count():\n    return 1\n"
            root.resolve(path).writeText(source)
            run("git","add",path);run("git","commit","-qm","fixture")
            val base=run("git","rev-parse","HEAD").trim()
            val candidates=localMutationCandidates(path,source)
            assertEquals(2,candidates.size)
            val left=localMutationPatch(path,source,candidates.first())
            val right=localMutationPatch(path,source,candidates.last())
            val output=run("bash","-c",comparisonTestScript(base,left,right,"python3 -c 'import logic; assert logic.enabled() is True'"))
            val evidence=requireNotNull(parseLocalComparisonTest(output,base))
            assertEquals(0,evidence.baselineExit)
            assertEquals("1",evidence.left)
            assertEquals("0",evidence.right)
            assertTrue(localMutationSummary(evidence).contains("Survived"))
            assertEquals(source,root.resolve(path).readText())
            assertEquals(base,run("git","rev-parse","HEAD").trim())
            assertTrue(run("git","status","--porcelain").isBlank())
            assertEquals(1,run("git","worktree","list","--porcelain").lineSequence().count{it.startsWith("worktree ")})
        }finally{root.deleteRecursively()}
    }
}
