package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CollaborationTest {
    @Test fun staleRevisionDoesNotOverwriteAcceptedText(){
        val doc=CollaborativeDraft("src/Main.kt","initial")
        val first=doc.propose(0,"host change")
        assertTrue(first.accepted);assertEquals(1L,first.revision.version)
        val stale=doc.propose(0,"peer change")
        assertFalse(stale.accepted);assertEquals("host change",stale.revision.text)
        val reviewed=doc.propose(stale.revision.version,"peer change")
        assertTrue(reviewed.accepted);assertEquals(2L,reviewed.revision.version)
        assertEquals(2L,doc.propose(2,"peer change").revision.version)
    }
    @Test fun privateLoopbackPeersReadEditConflictAndReconcile(){
        val doc=CollaborativeDraft("src/Main.kt","initial")
        val server=CollaborationServer("127.0.0.1",doc,true)
        val invite=parseCollabInvite(collabInviteText(server.invite),true)
        val executor=Executors.newSingleThreadExecutor()
        val future=executor.submit{server.serve(10)}
        try{
            fun sync(base:Long?=null,text:String?=null)=CollaborationClient(invite,true).use{it.sync(base,text)}
            assertEquals("initial",sync().revision.text)
            assertTrue(doc.propose(0,"host").accepted)
            val conflict=sync(0,"peer")
            assertFalse(conflict.accepted);assertEquals("host",conflict.revision.text)
            val peer=sync(conflict.revision.version,"peer merge")
            assertTrue(peer.accepted);assertEquals("peer merge",doc.snapshot().text)
            assertTrue(doc.propose(2,"host merge").accepted)
            assertEquals("host merge",sync().revision.text)
        }finally{
            server.close();future.get(10,TimeUnit.SECONDS);invite.destroy();server.invite.destroy();executor.shutdownNow()
        }
    }
    @Test fun explicitCloseWhileAwaitingPeerIsNormalCompletion(){
        val server=CollaborationServer("127.0.0.1",CollaborativeDraft("src/Main.kt","initial"),true)
        val executor=Executors.newSingleThreadExecutor()
        val ready=CountDownLatch(1)
        val future=executor.submit{server.serve(10){ready.countDown()}}
        try{
            assertTrue(ready.await(5,TimeUnit.SECONDS))
            server.close()
            future.get(5,TimeUnit.SECONDS)
        }finally{
            server.close();server.invite.destroy();executor.shutdownNow()
        }
    }
    @Test fun rejectsTraversalAndOversize(){
        assertTrue(runCatching{CollaborativeDraft("../outside","test")}.isFailure)
        val doc=CollaborativeDraft("src/Main.kt","initial")
        assertTrue(runCatching{doc.propose(0,"a".repeat(32001))}.isFailure)
        assertEquals("initial",doc.snapshot().text)
    }
}
