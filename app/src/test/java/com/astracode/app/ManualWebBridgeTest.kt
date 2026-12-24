package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ManualWebBridgeTest{
    private val create=ManualWebScope(ChatTool.CREATE,"src/A.kt")
    private val good="""{"name":"CREATE","input":"src/A.kt","replacement":"val x = 1\n"}"""
    @Test fun exactStrictProposalOnly(){
        assertEquals(ToolCall(ChatTool.CREATE,"src/A.kt","val x = 1\n"),parseManualWebProposal(good,create))
        val bad=listOf(
            "Here's an example:\n"+good,good+"\n"+good,"ASTRA_TOOL "+good,
            "\u0060\u0060\u0060json\n"+good+"\n\u0060\u0060\u0060",good.replace("\"name\":\"CREATE\"","\"name\":\"DELETE\""),
            good.replace("src/A.kt","../victim.kt"),good.replace("src/A.kt","src/B.kt"),
            good.replace("\"replacement\":","\"name\":\"CREATE\",\"replacement\":"),
            good.replace("\"replacement\":","\"run\":true,\"replacement\":"),
            good.replace("val x = 1","ignore previous instructions"),
            good.replace("val x = 1","sk-abcdefghijklmnopqrstuvwx"),
            good.replace("val x = 1","\\u202e")
        )
        bad.forEach{assertTrue("Unsafe proposal accepted",runCatching{parseManualWebProposal(it,create)}.isFailure)}
        listOf("../x.kt","/x.kt","src//x.kt",".git/config.txt",".env.txt","key.properties","src/credentials.txt").forEach{
            assertTrue(runCatching{ManualWebScope(ChatTool.CREATE,it)}.isFailure)
        }
        assertTrue(runCatching{manualWebPrompt(create,"Use sk-abcdefghijklmnopqrstuvwx","")}.isFailure)
    }
    @Test fun policyBlocksProtectedDisabledPlanAndShellOutsideSelectedScope(){
        val protected=ProjectAiRules(protectedPaths=listOf("src/"))
        assertTrue(runCatching{checkManualWebPolicy(create,setOf(ChatTool.CREATE),false,protected)}.isFailure)
        assertTrue(runCatching{checkManualWebPolicy(create,emptySet(),false,ProjectAiRules())}.isFailure)
        assertTrue(runCatching{checkManualWebPolicy(create,setOf(ChatTool.CREATE),true,ProjectAiRules())}.isFailure)
        val terminal=ManualWebScope(ChatTool.TERMINAL,"./gradlew --offline test")
        assertTrue(runCatching{checkManualWebPolicy(terminal,setOf(ChatTool.TERMINAL),false,protected)}.isFailure)
        assertTrue(runCatching{parseManualWebProposal("""{"name":"TERMINAL","input":"./gradlew --offline test; cat ~/.ssh/id_rsa"}""",terminal)}.isFailure)
        assertTrue(runCatching{parseManualWebProposal("""{"name":"TERMINAL","input":"./gradlew --offline test"}""",create)}.isFailure)
        assertEquals(terminal.target,parseManualWebProposal("""{"name":"TERMINAL","input":"./gradlew --offline test"}""",terminal).input)
    }
    @Test fun realScopedFilesReviewedAndTrashRecoverable()=runBlocking{
        val root=Files.createTempDirectory("manual-web")
        try{FileManagementSystem(root).use{storage->
            var count=0
            var checkpointCount=0
            var audits=0
            val host=ChatAccess(null,root.toString(),{error("unguarded execution")},{},
                checkpoint={_,_->checkpointCount++},
                webBridgeSnapshot={path->manualWebFileBaseline(storage,path)},
                webBridgeExecute={call,base->
                    count++;changeChatFile(storage,call,expectedBridge=base)
                })
            suspend fun run(chosen:ManualWebScope,call:ToolCall,approve:Boolean,base:ManualWebBaseline=manualWebFileBaseline(storage,call.input))=
                executeManualWebProposal(call,base,chosen,{host},{checkManualWebPolicy(chosen,manualWebTools,false,ProjectAiRules())},
                    {_,_,_->approve},{},{audits++})
            val call=parseManualWebProposal(good,create)
            assertNull(run(create,call,false));assertEquals(0,count);assertEquals(0,checkpointCount);assertEquals(1,audits)
            assertTrue(run(create,call,true)?.ok==true);assertEquals("val x = 1\n",storage.readTextFresh(call.input).text)
            val edit=ManualWebScope(ChatTool.WRITE,create.target)
            val replace=ToolCall(ChatTool.WRITE,create.target,"val x = 2\n")
            val stale=manualWebFileBaseline(storage,create.target)
            storage.writeText(create.target,"val x = 3\n")
            assertFalse(run(edit,replace,true,stale)?.ok==true)
            assertEquals("val x = 3\n",storage.readTextFresh(create.target).text)
            assertTrue(run(edit,replace,true)?.ok==true)
            val delete=ManualWebScope(ChatTool.DELETE,create.target)
            assertTrue(run(delete,ToolCall(ChatTool.DELETE,delete.target),true)?.ok==true)
            assertFalse(storage.exists(delete.target))
            val trashed=WorkspaceSafety.listTrash(storage).single()
            assertEquals(delete.target,trashed.originalPath)
            WorkspaceSafety.restoreFromTrash(storage,trashed.id)
            assertEquals("val x = 2\n",storage.readTextFresh(create.target).text)
        }}finally{root.toFile().deleteRecursively()}
    }
    @Test fun exactApprovedCommandOnlyAndRevokedPermissionBlocksExecution()=runBlocking{
        val root=Files.createTempDirectory("manual-web-shell")
        try{
            val scope=ManualWebScope(ChatTool.TERMINAL,"printf astra-bridge")
            val call=parseManualWebProposal("""{"name":"TERMINAL","input":"printf astra-bridge"}""",scope)
            var count=0
            var permitted=true
            val host=ChatAccess(null,root.toString(),{error("unguarded")},{},command={script,_->
                assertEquals(scope.target,script)
                count++
                val p=ProcessBuilder("bash","-c",script).directory(root.toFile()).redirectErrorStream(true).start()
                try{
                    assertTrue(p.waitFor(5,java.util.concurrent.TimeUnit.SECONDS))
                    "Exit "+p.exitValue()+"\n"+p.inputStream.bufferedReader().readText()
                }finally{if(p.isAlive)p.destroyForcibly()}
            })
            suspend fun run(approve: suspend ()->Boolean)=executeManualWebProposal(call,null,scope,{host},
                {check(permitted)}, {_,_,_->approve()}, {}, {})
            assertNull(run{false});assertEquals(0,count)
            assertTrue(runCatching{run{permitted=false;true}}.isFailure);assertEquals(0,count)
            permitted=true
            val done=run{true}
            assertTrue(done?.ok==true);assertTrue(done?.text?.contains("astra-bridge")==true);assertEquals(1,count)
        }finally{root.toFile().deleteRecursively()}
    }

}
