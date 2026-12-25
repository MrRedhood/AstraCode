package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ThreadMemoryStorageTest {
    @Test fun archivedRawAssistantToolFramesAreOmittedInMemoryNotInDatabase() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="legacy-frame-"+UUID.randomUUID()
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Legacy conversation")
        try {
            val raw="Before action.\nASTRA_TOOL {\"name\":\"CREATE\",\"input\":\"Demo.kt\",\"replacement\":\"hiddenLegacyBody\"}"
            val example="```kotlin\n// ASTRA_TOOL {inertExample}\n```"
            store.appendMessage(thread.id,AiConversationRole.USER,raw)
            store.appendMessage(thread.id,AiConversationRole.ASSISTANT,raw)
            store.appendMessage(thread.id,AiConversationRole.ASSISTANT,example)
            val rows=store.loadMessages(thread.id)
            assertEquals(listOf(raw,raw,example),rows.map { it.content })
            val cache=ThreadMemory(thread.id)
            cache.sync(rows,null)
            assertTrue(cache.recall("#"+rows[0].id).endsWith(raw))
            val legacy=cache.recall("#"+rows[1].id)
            assertTrue(legacy.contains("no action inferred"))
            assertFalse(legacy.contains("hiddenLegacyBody"))
            assertTrue(cache.recall("#"+rows[2].id).endsWith(example))
            assertEquals(listOf(raw,raw,example),store.loadMessages(thread.id).map { it.content })
        } finally {
            store.deleteThread(thread.id)
            store.close()
        }
    }
}
