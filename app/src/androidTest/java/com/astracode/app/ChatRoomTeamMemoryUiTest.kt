package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ChatRoomTeamMemoryUiTest {
    @Test fun persistedRoomRestoresOnlyExactConfiguredAgentsAndCanBeRemoved() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val thread=UUID.randomUUID().toString()
        val first=ChatAgent("Review",ChatRoute(AiProvider.GROQ,"model-a"),"https://example.invalid/v1")
        val second=ChatAgent("Test",ChatRoute(AiProvider.GROQ,"model-b"))
        val memory=ChatRoomTeamMemory(context,workspace)
        memory.save(thread,listOf(first,second),true)
        val restored=ChatRoomTeamMemory(context,workspace).read(thread)!!
        assertEquals(listOf(first,second),restored.resolve(listOf(second,first)))
        assertTrue(restored.synthesis)
        assertNull(restored.resolve(listOf(first.copy(baseUrl="https://other.invalid/v1"),second)))
        assertNull(ChatRoomTeamMemory(context,workspace+"other").read(thread))
        val persisted=ProjectRecords(context,workspace).read("chat-room-teams").values.joinToString()
        assertFalse(persisted.contains("example.invalid"))
        assertFalse(persisted.contains("model-a"))
        memory.remove(thread)
        assertNull(ChatRoomTeamMemory(context,workspace).read(thread))
    }
}
