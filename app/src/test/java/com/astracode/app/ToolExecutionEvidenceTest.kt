package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ToolExecutionEvidenceTest {
    @Test fun verifiedPermissionDenialEmitsNoExecutionButAcceptedToolReportsActualOutcome() = runBlocking {
        val events = mutableListOf<com.astracode.connectors.MessageActivity>()
        val read = ToolCall(ChatTool.READ,"sample.kt")
        var allow = false
        var invoked = 0
        val session = ToolSession(setOf(ChatTool.READ),"Test",ChatAccess(null,"fixture",{ invoked++; "val value = 1" },{}),
            approve = { _, _, _ -> allow },record = { events += it },permissions = ChatPermissions(),progress = {})
        assertNull(session.run(read))
        assertEquals(0, invoked)
        assertTrue(events.isEmpty())
        allow = true
        assertTrue(requireNotNull(session.run(read)).ok)
        assertEquals(1, invoked)
        assertTrue(events.single().succeeded)
        assertEquals(read.input,events.single().detail)
    }
}
