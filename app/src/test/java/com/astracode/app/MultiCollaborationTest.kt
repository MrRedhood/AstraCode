package com.astracode.app

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MultiCollaborationTest{
    @Test fun actualPrivateSocketSynchronizesIndependentFilesAndRetainsSameFileConflict(){
        val draft=MultiCollaborationDraft(mapOf("A.kt" to "val a=1","B.kt" to "val b=1"))
        val server=MultiCollaborationServer("127.0.0.1",draft,true)
        val a=parseMultiCollabInvite(multiCollabInvite(server.invite),true)
        val b=parseMultiCollabInvite(multiCollabInvite(server.invite),true)
        val executor=Executors.newSingleThreadExecutor()
        try{
            val task=executor.submit{server.serve(15)}
            assertEquals(listOf("A.kt","B.kt"),MultiCollaborationClient(a,true).list().map{it.path})
            assertEquals(0L,MultiCollaborationClient(a,true).read("A.kt").version)
            assertEquals(0,MultiCollaborationClient(b,true).read("B.kt").version)
            val editA=MultiCollaborationClient(a,true).edit("A.kt",0,"val a=2")
            val editB=MultiCollaborationClient(b,true).edit("B.kt",0,"val b=2")
            assertTrue(editA.accepted&&editB.accepted)
            val stale=MultiCollaborationClient(b,true).edit("A.kt",0,"val a=3")
            assertFalse(stale.accepted);assertEquals("val a=2",stale.revision.text)
            val reviewed=MultiCollaborationClient(b,true).edit("A.kt",stale.revision.version,"val a=3")
            assertTrue(reviewed.accepted);assertEquals(2L,reviewed.revision.version)
            assertEquals("val b=2",draft.read("B.kt").text)
            assertTrue(runCatching{MultiCollaborationClient(a,true).read("unselected.kt")}.isFailure)
            server.close();task.get(5,TimeUnit.SECONDS)
        }finally{server.close();a.destroy();b.destroy();server.invite.destroy();executor.shutdownNow()}
    }
}
