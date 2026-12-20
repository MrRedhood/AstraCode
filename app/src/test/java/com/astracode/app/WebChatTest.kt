package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.io.File

class WebChatTest {
    @Test fun webOriginsAreExact() {
        for (chat in WebChat.entries) {
            assertTrue(chat.allowed(chat.url))
            for (invalid in listOf("http://${chat.host}", "file:///data/data", "javascript:alert(1)",
                "https://${chat.host}.example.org", "https://attacker@${chat.host}", "https://${chat.host}:8443"))
                assertFalse(chat.allowed(invalid))
        }
    }
    @Test fun selectsOnlyOneRelease() {
        val root = Files.createTempDirectory("bundle").toFile()
        try {
            val dir = File(root,"app/build/outputs/bundle/freeRelease").apply { mkdirs() }
            val file = File(dir,"app-free-release.aab").apply { writeText("sample") }
            assertEquals(file, releaseOutput(root,"app","freeRelease",true))
            assertThrows(IllegalArgumentException::class.java) { releaseOutput(root,"../outside","release",true) }
            assertThrows(IllegalArgumentException::class.java) { releaseOutput(root,"app","debug",true) }
            File(dir,"second.aab").writeText("other")
            assertThrows(IllegalStateException::class.java) { releaseOutput(root,"app","freeRelease",true) }
        } finally { root.deleteRecursively() }
    }
}
