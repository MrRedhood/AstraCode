package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DistributedFactoryBuildTest{
    @Test fun independentChildJobsActuallyOverlapAndReturnSeparateReceipts(){
        val root=Files.createTempDirectory("parallel-factory").toFile()
        try{
            fun job(name:String,other:String):DistributedProductScript{
                val marker=shellQuote(File(root,"ready-"+name).absolutePath)
                val peer=shellQuote(File(root,"ready-"+other).absolutePath)
                val digest="a".repeat(64)
                val command="touch "+marker+"; n=0; until test -f "+peer+"; do n=$((n+1)); test \"\$n\" -lt 30 || exit 1; sleep .1; done; printf 'ASTRA_WORKER_ARTIFACT build/astracode/worker-"+name+" "+digest+"\\nASTRA_WORKER_TOOLCHAIN Zml4dHVyZQ==\\n'"
                return DistributedProductScript(name,command,File(root,name+".log"))
            }
            val script=parallelWorkerBatchScript(listOf(job("alpha","beta"),job("beta","alpha")))
            val process=ProcessBuilder("bash","-c",script).directory(root).redirectErrorStream(true).start()
            assertTrue(process.waitFor(15,TimeUnit.SECONDS))
            val output=process.inputStream.bufferedReader().readText();assertEquals(output,0,process.exitValue())
            assertEquals("build/astracode/worker-alpha",parseDistributedProduct(output,"alpha").evidence?.path)
            assertEquals("build/astracode/worker-beta",parseDistributedProduct(output,"beta").evidence?.path)
        }finally{root.deleteRecursively()}
    }
}
