package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ParallelHybridQueueTest{
    @Test fun distinctCompatibleAssignmentAvoidsGreedyCollision(){
        val east=BuildWorkerDestination("dev@east.example","","docker")
        val west=BuildWorkerDestination("dev@west.example","","docker")
        val sameEast=BuildWorkerDestination("other@east.example","trusted-image","podman")
        val a="000000000001";val b="000000000002"
        val chosen=parallelQueueAssignment(linkedMapOf(a to listOf(east,west),b to listOf(east)),emptyList())
        assertEquals(west,chosen?.get(a));assertEquals(east,chosen?.get(b))
        assertNull(parallelQueueAssignment(mapOf(a to listOf(east),b to listOf(sameEast)),emptyList()))
    }
    @Test fun actualConcurrentQueueShellKeepsSuccessAndFailureReceiptsSeparate(){
        val root=Files.createTempDirectory("parallel-hybrid-queue").toFile()
        val first=parallelQueueSlug("000000000001");val second=parallelQueueSlug("000000000002")
        try{
            fun worker(id:String,peerId:String,fail:Boolean):DistributedProductScript{
                val ready=shellQuote(File(root,"ready-"+id).absolutePath)
                val peer=shellQuote(File(root,"ready-"+peerId).absolutePath)
                val verify="touch "+ready+"; n=0; until test -f "+peer+"; do n=$((n+1)); test \"\$n\" -lt 30 || exit 1; sleep .1; done; "
                val command=if(fail)verify+"exit 7" else verify+"printf 'ASTRA_WORKER_ARTIFACT build/astracode/worker-"+id+" "+"a".repeat(64)+"\\nASTRA_WORKER_TOOLCHAIN Zml4dHVyZQ==\\n'"
                return DistributedProductScript(id,command,File(root,id+".log"))
            }
            val shell=parallelWorkerBatchScript(listOf(worker(first,second,false),worker(second,first,true)))
            val process=ProcessBuilder("bash","-c",shell).directory(root).redirectErrorStream(true).start()
            try{
                assertTrue(process.waitFor(15,TimeUnit.SECONDS))
                val result=process.inputStream.bufferedReader().readText()
                assertEquals(result,1,process.exitValue())
                val success=parseDistributedProduct(result,first);val failure=parseDistributedProduct(result,second)
                assertEquals(0,success.exit);assertEquals("build/astracode/worker-"+first,success.evidence?.path)
                assertEquals(7,failure.exit);assertNull(failure.evidence)
            }finally{process.destroyForcibly()}
        }finally{root.deleteRecursively()}
    }
}
