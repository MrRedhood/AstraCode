package com.astracode.app

import com.astracode.connectors.MessageActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PrivateTerminalInspectionTest {
    @Test fun privateFailureRemainsLocalAndNeverFallsBackToPublicTerminalLogging() = runBlocking {
        var ordinaryRuns = 0
        val records = mutableListOf<MessageActivity>()
        val privateNote = "Short private file contents without a token pattern"
        val access = ChatAccess(null,"workspace",{ ordinaryRuns++; "unexpected" },{},
            command = { _,_ -> ordinaryRuns++; "unexpected" },
            privateCommand = { throw IOException(privateNote) })
        val prepared = ToolSession(setOf(ChatTool.TERMINAL),"Fixture",access,{ _,_,_ -> true },
            { records += it },ChatPermissions(AccessLevel.FULL),{})
        val result = requireNotNull(prepared.run(ToolCall(ChatTool.TERMINAL,"local read"),privateOutput = true))
        assertFalse(result.ok)
        assertTrue(result.text.contains(privateNote))
        assertEquals("Private inspection failed",records.single().detail)
        assertFalse(records.single().toString().contains(privateNote))
        assertEquals(0,ordinaryRuns)
    }

    @Test fun noPrivateExecutorRefusesToUseACommandWithRegularOutput() = runBlocking {
        var ordinaryRuns = 0
        val access = ChatAccess(null,"workspace",{ ordinaryRuns++; "unexpected" },{},
            command = { _,_ -> ordinaryRuns++; "unexpected" })
        val session = ToolSession(setOf(ChatTool.TERMINAL),"Fixture",access,{ _,_,_ -> true },
            {},ChatPermissions(AccessLevel.FULL),{})
        val result = requireNotNull(session.run(ToolCall(ChatTool.TERMINAL,"local read"),privateOutput = true))
        assertFalse(result.ok)
        assertEquals(0,ordinaryRuns)
    }
}
