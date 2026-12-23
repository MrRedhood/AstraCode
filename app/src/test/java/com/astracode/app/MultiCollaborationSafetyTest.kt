package com.astracode.app

import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class MultiCollaborationSafetyTest{
    @Test fun remoteConflictsAndRegressionsPreserveDraft(){
        val base=CollaborativeRevision(2,"A.kt","val a=1")
        assertEquals(MultiCollabDisposition.UNCHANGED,multiCollabDisposition(base,"val a=2",null,base))
        val next=base.copy(version=3,text="val a=3")
        assertEquals(MultiCollabDisposition.CONFLICT,multiCollabDisposition(base,"val a=2",null,next))
        assertEquals(MultiCollabDisposition.REFRESH,multiCollabDisposition(base,base.text,null,next))
        assertTrue(runCatching{multiCollabDisposition(base,"val a=2",next,base)}.isFailure)
        assertTrue(runCatching{multiCollabDisposition(base,"val a=2",null,base.copy(text="val a=9"))}.isFailure)
        assertTrue(runCatching{multiCollabDisposition(base,"val a=2",null,base.copy(version=1))}.isFailure)
    }
    @Test fun actualSessionIdentityAndRevokedScopeBlockPeerEdits(){
        val draft=MultiCollaborationDraft(mapOf("A.kt" to "val a=1","B.kt" to "val b=1"))
        val server=MultiCollaborationServer("127.0.0.1",draft,true)
        val peer=parseMultiCollabInvite(multiCollabInvite(server.invite),true)
        val other=MultiCollaborationServer("127.0.0.1",draft,true)
        val executor=Executors.newSingleThreadExecutor()
        val allowed=AtomicBoolean(true)
        try{
            assertEquals(multiCollabSessionId(server.invite),multiCollabSessionId(peer))
            assertNotEquals(multiCollabSessionId(server.invite),multiCollabSessionId(other.invite))
            assertFalse(multiCollabSessionId(peer).contains(peer.host))
            val task=executor.submit{server.serve(10){check(allowed.get()){"Scope revoked."}}}
            assertEquals(2,MultiCollaborationClient(peer,true).list().size)
            allowed.set(false)
            assertTrue(runCatching{MultiCollaborationClient(peer,true).edit("A.kt",0,"val a=2")}.isFailure)
            assertEquals("val a=1",draft.read("A.kt").text)
            runCatching{task.get(4,TimeUnit.SECONDS)}
        }finally{server.close();other.close();peer.destroy();server.invite.destroy();other.invite.destroy();executor.shutdownNow()}
    }
    @Test fun stalledSocketCannotOutliveAbsoluteSessionDeadline(){
        val draft=MultiCollaborationDraft(mapOf("A.kt" to "val a=1","B.kt" to "val b=1"))
        val server=MultiCollaborationServer("127.0.0.1",draft,true)
        val executor=Executors.newSingleThreadExecutor()
        try{
            val task=executor.submit{server.serve(1)}
            Socket("127.0.0.1",server.invite.port).use{socket->
                socket.soTimeout=4000
                val bytes=ByteArray(40)
                java.io.DataInputStream(socket.getInputStream()).readFully(bytes)
                // Never answer/authenticate. Wall timer must interrupt the pending read.
                assertEquals(-1,socket.getInputStream().read())
            }
            task.get(4,TimeUnit.SECONDS)
        }finally{server.close();server.invite.destroy();executor.shutdownNow()}
    }
}
