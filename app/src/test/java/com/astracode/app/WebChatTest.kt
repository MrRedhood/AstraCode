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
    @Test fun browserSeparatesLinksSearchAndUnsafeInputs() {
        assertEquals("https://example.org/docs",BrowserAddress.input("example.org/docs"))
        assertEquals("https://www.google.com/search?q=android+sdk",BrowserAddress.input("android sdk"))
        assertEquals("http://127.0.0.1:8080",BrowserAddress.input("http://127.0.0.1:8080"))
        for (invalid in listOf("javascript:alert(1)", "file:///data/example", "intent://other", "data:text/html,X",
            "content://local", "http://127.0.0.1:8081", "https://trusted.example@attack.example", "http://example.org",
            "https://evil.example:66000", "https://example.org/\u202esite", "https://example.org\\@evil.example"))
            assertNull(invalid,BrowserAddress.input(invalid))
    }
    @Test fun chatDomainsAreDistinctFromOrdinaryWebNavigation() {
        assertTrue(WebChat.QWEN.allowed("https://qwen.ai/"))
        assertTrue(WebChat.DEEPSEEK.allowed("https://accounts.deepseek.com/"))
        assertFalse(WebChat.QWEN.allowed(WebChat.DEEPSEEK.url))
        assertFalse(WebChat.DEEPSEEK.allowed("https://accounts.deepseek.com.example.org"))
        assertNotNull(BrowserAddress.parse("https://accounts.example.org/signin"))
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
