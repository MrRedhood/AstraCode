package com.astracode.app

import com.astracode.connectors.MessageActivity
import com.astracode.connectors.ToolPolicyDecision
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AstraCorePermissionAuditTest {
    @Test fun declinedWriteProducesAuditEvidenceWithoutRecordingPrivateInputOrExecuting() = runBlocking {
        val audits = mutableListOf<MessageActivity>()
        var executions = 0
        val access = ChatAccess(null,"project",{ executions++; "invalid" },{})
        val session = ToolSession(setOf(ChatTool.WRITE),"Fixture",access,{ _,_,_ -> false },{ fail("Execution evidence") },
            ChatPermissions(),{},recordPolicy = { audits += it })
        assertNull(session.run(ToolCall(ChatTool.WRITE,"secret-name.kt","private replacement content")))
        assertEquals(0,executions)
        val audit = audits.single()
        assertEquals(ToolPolicyDecision.Declined,audit.policyDecision)
        assertFalse(audit.succeeded)
        assertFalse(audit.toString().contains("secret-name"))
        assertFalse(audit.toString().contains("private replacement"))
        assertNull(recordedActionPath(audit))
    }

    @Test fun outOfScopeToolCannotRequestApprovalOrWriteToDisk() = runBlocking {
        val audits = mutableListOf<MessageActivity>()
        val result = toolTurn("compare",setOf(ChatTool.READ),"Fixture",
            ChatAccess(null,"project",{ error("Executed outside scope") },{}),
            { _,_,_ -> error("Unexpected approval") },{ fail("Execution evidence") },
            permissions = ChatPermissions(AccessLevel.FULL),readOnlyReason = "Read-only comparison",
            recordPolicy = { audits += it }) {
            """ASTRA_TOOL {"name":"DELETE","input":"private.txt"}"""
        }
        assertTrue(result.contains("Read-only comparison"))
        assertEquals(ToolPolicyDecision.OutsideScope,audits.single().policyDecision)
        assertFalse(audits.single().detail.contains("private.txt"))
    }
}
