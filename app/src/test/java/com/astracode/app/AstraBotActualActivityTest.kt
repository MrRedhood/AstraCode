package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AstraBotActualActivityTest {
    @Test fun appRecordsReadingWritingSearchingBuildingAndTerminalAsActiveNotSuccessful() {
        assertEquals(Expression.Reading, mascotForTool(ChatTool.READ))
        assertEquals(Expression.Coding, mascotForTool(ChatTool.WRITE))
        assertEquals(Expression.Scanning, mascotForTool(ChatTool.SEARCH))
        assertEquals(Expression.Terminal, mascotForTool(ChatTool.TERMINAL))
        assertEquals(Expression.Building, mascotForProviderTool("assemble_apk"))
        assertNull(mascotForProviderTool("APK completed successfully!"))
        assertEquals(Expression.Waiting,
            activeChatMascot(MascotToolSignal.Executing(ChatTool.WRITE),null,true,false,false,false))
        assertEquals(Expression.Confused,
            activeChatMascot(MascotToolSignal.Finished(ChatTool.READ,false),null,false,false,false,false))
        assertEquals(Expression.Reading,
            activeChatMascot(MascotToolSignal.Finished(ChatTool.READ,true),null,false,false,false,false))
        assertEquals(Expression.Coding, userBotExpression(Expression.Coding,UserBotActivity.Browse))
    }

    @Test fun verifiedPermissionDenialEmitsNoExecutionButAcceptedToolReportsActualOutcome() = runBlocking {
        val events = mutableListOf<MascotToolSignal?>()
        val read = ToolCall(ChatTool.READ,"sample.kt")
        var allow = false
        var invoked = 0
        val session = ToolSession(setOf(ChatTool.READ),"Test",ChatAccess(null,"fixture",{ invoked++; "val value = 1" },{}),
            approve = { _, _, _ -> allow },record = {},permissions = ChatPermissions(),progress = {},onMascotTool = { events += it })
        assertNull(session.run(read))
        assertEquals(0, invoked)
        assertTrue(events.isEmpty())
        allow = true
        assertTrue(requireNotNull(session.run(read)).ok)
        assertEquals(1, invoked)
        assertEquals(listOf(MascotToolSignal.Executing(ChatTool.READ),MascotToolSignal.Finished(ChatTool.READ,true)),events)
    }
}
