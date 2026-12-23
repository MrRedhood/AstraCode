package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test

class ChatMutationPreviewTest {
    @Test fun actualCreateAndWriteProduceBoundedRedactedDiffsOnlyAfterSuccess() {
        val root=java.nio.file.Files.createTempDirectory("chat-preview")
        try {
            FileManagementSystem(root).use { storage ->
                val previews=mutableListOf<String>()
                changeChatFile(storage,ToolCall(ChatTool.CREATE,"Main.kt","val value = 1")) { previews += it }
                assertTrue(previews.single().contains("+ val value = 1"))
                changeChatFile(storage,ToolCall(ChatTool.WRITE,"Main.kt","val value = 2")) { previews += it }
                assertTrue(previews.last().contains("− val value = 1"))
                assertTrue(previews.last().contains("+ val value = 2"))
                assertEquals("val value = 2",storage.readTextFresh("Main.kt").text)
                val token="sk-"+"A".repeat(25)
                changeChatFile(storage,ToolCall(ChatTool.WRITE,"Main.kt","val value = \"$token\"")) { previews += it }
                assertFalse(previews.last().contains(token))
                val size=previews.size
                assertTrue(runCatching { changeChatFile(storage,ToolCall(ChatTool.WRITE,"Main.kt","replacement")) { previews += it } }.isFailure)
                assertEquals(size,previews.size)
            }
        } finally { root.toFile().deleteRecursively() }
    }
    @Test fun distinguishesBufferAndRejectsOversizedOrUnchangedPreview() {
        assertTrue(chatMutationPreview("X.kt","a","b",true)!!.contains("not a saved-file claim"))
        assertNull(chatMutationPreview("X.kt","a","a"))
        assertNull(chatMutationPreview("X.kt",null,"z".repeat(131_073)))
    }
}
