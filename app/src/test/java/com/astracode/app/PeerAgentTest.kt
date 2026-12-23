package com.astracode.app

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class PeerAgentTest {
    @Test fun authenticatedEncryptedTaskAndReplyAcrossTwoActualConnections() {
        val controller=PeerAgentController("127.0.0.1",true)
        val invite=parsePeerInvite(peerInviteText(controller.invite),true)
        val task=PeerAdvisoryTask("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb","Review fixture",mapOf("src/A.kt" to "val x=1"))
        val executor=Executors.newSingleThreadExecutor()
        try {
            val future=executor.submit<PeerAdvisoryResult>{controller.exchange(task,12)}
            assertEquals(task,PeerAgentConnection(invite,true).fetch())
            val wrong=PeerAdvisoryResult("bbbbbbbb-1111-2222-3333-aaaaaaaaaaaa","completed","Worker","Wrong task")
            assertTrue(runCatching{PeerAgentConnection(invite,true).submit(wrong)}.isFailure)
            val result=PeerAdvisoryResult(task.id,"completed","Worker","Observed suggestion")
            assertTrue(PeerAgentConnection(invite,true).submit(result))
            assertEquals(result,future.get(5,TimeUnit.SECONDS))
        }finally{controller.close();controller.invite.destroy();invite.destroy();executor.shutdownNow()}
    }
    @Test fun encryptedFramesRejectDirectionalReplayAndCorruptedCiphertext() {
        val invite=parsePeerInvite("astra-agent-1:127.0.0.1:12345:"+"ab".repeat(32),true)
        try {
            val nonce=ByteArray(32){7};val plaintext="private source".toByteArray()
            val sealed=sealPeerMessage(invite,nonce,"task",plaintext)
            assertArrayEquals(plaintext,openPeerMessage(invite,nonce,"task",sealed))
            assertFalse(sealed.contentEquals(plaintext))
            assertTrue(runCatching{openPeerMessage(invite,nonce,"result",sealed)}.isFailure)
            assertTrue(runCatching{openPeerMessage(invite,nonce,"task",sealed.copyOf().apply{this[lastIndex]=(last().toInt() xor 1).toByte()})}.isFailure)
        }finally{invite.destroy()}
    }
    @Test fun authenticatedPatchTaskReturnsOnlyAssignedChangesAndActualIsolatedTests(){
        val task=PeerAdvisoryTask("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb","Increment stat",mapOf("src/A.kt" to "val x=1\n"),PeerTaskMode.PATCH)
        val diff="diff --git a/src/A.kt b/src/A.kt\n--- a/src/A.kt\n+++ b/src/A.kt\n@@ -1 +1 @@\n-val x=1\n+val x=2\n"
        val expected=peerScopedPatch(task,diff)
        assertTrue(runCatching{peerScopedPatch(task,diff.replace("src/A.kt","src/B.kt"))}.isFailure)
        assertTrue(runCatching{peerScopedPatch(task,diff.replace("--- a/src/A.kt","--- /dev/null"))}.isFailure)
        val controller=PeerAgentController("127.0.0.1",true)
        val invite=parsePeerInvite(peerInviteText(controller.invite),true)
        val executor=Executors.newSingleThreadExecutor()
        val root=java.nio.file.Files.createTempDirectory("peer-patch-check").toFile()
        try{
            val future=executor.submit<PeerAdvisoryResult>{controller.exchange(task,15)}
            assertEquals(task,PeerAgentConnection(invite,true).fetch())
            assertTrue(PeerAgentConnection(invite,true).submit(PeerAdvisoryResult(task.id,"completed","Worker",expected.text)))
            val received=peerScopedPatch(task,future.get(15,TimeUnit.SECONDS).response)
            assertEquals(expected,received)
            fun shell(vararg args:String):String{
                val p=ProcessBuilder(*args).directory(root).redirectErrorStream(true).start()
                val text=p.inputStream.bufferedReader().readText()
                assertEquals(text,0,p.waitFor())
                return text
            }
            shell("git","init","-q");shell("git","config","user.name","Fixture");shell("git","config","user.email","fixture@example.test")
            val source=java.io.File(root,"src/A.kt");source.parentFile.mkdirs();source.writeText(task.sources.getValue("src/A.kt"))
            shell("git","add","src/A.kt");shell("git","commit","-qm","Fixture")
            val base=shell("git","rev-parse","HEAD").trim()
            val output=shell("bash","-c",comparisonTestScript(base,received,received,"grep -qx 'val x=2' src/A.kt"))
            val proof=requireNotNull(parseLocalComparisonTest(output,base))
            assertEquals(1,proof.baselineExit);assertEquals("0",proof.left);assertEquals("0",proof.right)
            assertEquals(task.sources.getValue("src/A.kt"),source.readText())
            assertTrue(shell("git","status","--porcelain").isBlank())
        }finally{controller.close();controller.invite.destroy();invite.destroy();executor.shutdownNow();root.deleteRecursively()}
    }
}
