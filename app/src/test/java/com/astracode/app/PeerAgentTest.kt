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
}
