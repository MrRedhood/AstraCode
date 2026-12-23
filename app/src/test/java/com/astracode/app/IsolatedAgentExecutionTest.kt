package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File
import java.util.concurrent.TimeUnit

class IsolatedAgentExecutionTest{
    private fun execute(root:File,vararg args:String):String{
        val p=ProcessBuilder(*args).directory(root).redirectErrorStream(true).start()
        val output=p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(60,TimeUnit.SECONDS));assertEquals(output,0,p.exitValue())
        return output
    }
    @Test fun realDetachedWorktreesProduceDisjointPatchesAndExactMergeTexts(){
        val root=Files.createTempDirectory("astra-isolated-agents").toFile()
        try{
            execute(root,"git","init","-q")
            execute(root,"git","config","user.name","Fixture")
            execute(root,"git","config","user.email","fixture@example.invalid")
            File(root,"A.kt").writeText("// before A\n");File(root,"B.kt").writeText("// before B\n")
            execute(root,"git","add",".");execute(root,"git","commit","-qm","fixture")
            val base=execute(root,"git","rev-parse","HEAD").trim()
            val left=IsolatedAgentWork("A","printf '// proposed A\\n' > A.kt",setOf("A.kt"))
            val right=IsolatedAgentWork("B","printf '// proposed B\\n' > B.kt",setOf("B.kt"))
            val output=execute(root,"bash","-c",isolatedAgentScript(base,left,right))
            val receipt=parseIsolatedWork(output,base,left,right)
            val patch=combinedIsolatedPatch(receipt)
            assertEquals(setOf("A.kt","B.kt"),patch.paths)
            assertEquals("// before A\n",File(root,"A.kt").readText())
            assertEquals("// before B\n",File(root,"B.kt").readText())
            val merged=execute(root,"bash","-c",isolatedMergeScript(base,patch))
            val revisions=parseIsolatedMerge(merged,patch).associateBy{it.path}
            assertEquals("// before A\n",revisions.getValue("A.kt").before)
            assertEquals("// proposed A\n",revisions.getValue("A.kt").after)
            assertEquals("// proposed B\n",revisions.getValue("B.kt").after)
            assertEquals("",execute(root,"git","status","--porcelain").trim())
            assertEquals(1,execute(root,"git","worktree","list","--porcelain").lines().count{it.startsWith("worktree ")})
            assertTrue(runCatching{isolatedAgentScript(base,left,IsolatedAgentWork("bad","true",setOf("A.kt")))}.isFailure)
        }finally{root.deleteRecursively()}
    }
}
