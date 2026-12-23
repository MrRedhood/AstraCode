package com.astracode.app

import com.astracode.terminal.TerminalCommandRunner
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ReviewedWorkerLauncherTest{
    @Test fun largeReviewedDispatchUsesRealBoundedRunnerAndRejectsTamperedScript(){
        val base=Files.createTempDirectory("worker-launcher-test").toFile().canonicalFile
        try{
            val root=File(base,"workspace").apply{mkdir()}
            val subdir=File(root,"subdir").apply{mkdir()}
            val scratch=File(base,"scratch").apply{mkdir()}
            val script=(1..1500).joinToString("\n"){"# reviewed source path "+it}+"\nprintf 'worker result\\n' > evidence.txt\n"
            val runner=TerminalCommandRunner(root)
            assertTrue(script.length>8192)
            assertTrue(runCatching{runner.execute(script,subdir)}.isFailure)
            val launch=reviewedWorkerLauncher(root,scratch,script)
            assertTrue(launch.length<8192)
            assertEquals(0,runner.execute(launch,subdir).exitCode)
            assertEquals("worker result\n",File(root,"evidence.txt").readText())
            assertFalse(File(subdir,"evidence.txt").exists())
            scratch.listFiles()!!.single().appendText("\ntouch unauthorized.txt\n")
            assertNotEquals(0,runner.execute(launch,subdir).exitCode)
            assertFalse(File(root,"unauthorized.txt").exists())
        }finally{base.deleteRecursively()}
    }
}
