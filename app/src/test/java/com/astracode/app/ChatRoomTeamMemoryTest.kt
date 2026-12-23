package com.astracode.app

import com.astracode.connectors.AiProvider
import org.junit.Assert.*
import org.junit.Test

class ChatRoomTeamMemoryTest {
    @Test fun restoresExactRoutesOnlyAndNeverChangesOrPartiallyRestoresMembers() {
        val first=ChatAgent("Review",ChatRoute(AiProvider.GROQ,"model-a"),"https://example.invalid/v1")
        val second=ChatAgent("Test",ChatRoute(AiProvider.GROQ,"model-b"))
        val saved=SavedRoomTeam(listOf(roomAgentIdentity(first),roomAgentIdentity(second)),true)
        assertEquals(listOf(first,second),saved.resolve(listOf(second,first)))
        assertNull(saved.resolve(listOf(first)))
        assertNull(saved.resolve(listOf(first.copy(baseUrl="https://other.invalid/v1"),second)))
        assertNull(saved.resolve(listOf(first.copy(role="Changed"),second)))
        assertFalse(saved.fingerprints.any { it.contains("example.invalid") || it.contains("model") })
        assertTrue(runCatching { roomAgentIdentity(first.copy(route=first.route.copy(cli=LocalAgent.CODEX))) }.isFailure)
    }
}
