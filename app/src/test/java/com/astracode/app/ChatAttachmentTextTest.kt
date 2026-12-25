package com.astracode.app

import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ChatAttachmentTextTest {
    @Test fun excerptsNeverInventReplacementCharactersAtUtf8Boundaries() {
        val source = "A😀界Z".toByteArray(Charsets.UTF_8)
        val expected = listOf("A", "A", "A", "A", "A😀", "A😀", "A😀", "A😀界")
        expected.forEachIndexed { index, text ->
            assertEquals("$text\n[Excerpt ends here]", readExcerpt(source.inputStream(), index + 1))
        }
        assertEquals("A😀界Z", readExcerpt(source.inputStream(), source.size))
        assertEquals("valid � text", readExcerpt("valid � text".byteInputStream(), 80))
    }

    @Test fun malformedAndIncompleteFullSourceAreNotSentAsText() {
        val malformed = byteArrayOf(65, 0xc3.toByte(), 40, 66)
        reject { readExcerpt(malformed.inputStream(), 3) }
        reject { readExcerpt(malformed.inputStream(), 8) }
        reject { TextUploadBudget().read(malformed.inputStream()) }
        val incomplete = byteArrayOf(65, 0xf0.toByte(), 0x9f.toByte())
        reject { readExcerpt(incomplete.inputStream(), 8) }
        reject { TextUploadBudget().read(incomplete.inputStream()) }
        reject { TextUploadBudget().read(byteArrayOf(65, 0, 66).inputStream()) }
        assertEquals("real �", TextUploadBudget().read("real �".byteInputStream()))
    }

    @Test fun actualCombinedBudgetAndPrefixInspectionStayBounded() {
        val budget = TextUploadBudget(7)
        assertEquals("界", budget.read("界".byteInputStream()))
        assertEquals("😀", budget.read("😀".byteInputStream()))
        reject { budget.read("A".byteInputStream()) }
        var bytes = 0
        val oversized = object : InputStream() {
            override fun read(): Int { bytes++; return 'a'.code }
        }
        assertEquals("aaaaa\n[Excerpt ends here]", readExcerpt(oversized, 5))
        assertEquals(6, bytes)
        bytes = 0
        reject { TextUploadBudget(5).read(oversized) }
        assertEquals(6, bytes)
        val stalled = object : InputStream() {
            override fun read(): Int = error("Unexpected single byte read")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
        }
        reject { readExcerpt(stalled, 8) }
        reject { TextUploadBudget(8).read(stalled) }
    }

    @Test fun credentialLabelsAndIncompletePrivateKeyBlocksAreProtected() {
        val token = "sk-" + "A".repeat(30)
        val file = "x".repeat(137) + "-" + token + ".txt"
        assertTrue(attachmentLabel(file).contains("[REDACTED]"))
        assertFalse(attachmentLabel(file).contains("sk-"))
        assertFalse(textAttachmentReference(file, "source").contains("sk-"))
        assertEquals(attachmentLabel(file), attachmentLabel(attachmentLabel(file)))
        assertEquals("hello.txt", attachmentLabel("hello\u202e.txt"))
        assertEquals("x".repeat(149), attachmentLabel("x".repeat(149) + "😀"))
        val key = "-----BEGIN PRIVATE KEY-----\nSYNTHETIC_CONTENT\n-----END PRIVATE KEY-----"
        reject { readExcerpt(key.byteInputStream(), 40) }
        reject { TextUploadBudget().read(key.substringBefore("-----END").byteInputStream()) }
        assertEquals("[REDACTED PRIVATE KEY]", TextUploadBudget().read(key.byteInputStream()))
    }

    @Test fun recognizedExtensionDoesNotDependOnTheVisibleLabel() {
        val raw = "source-sk-" + "A".repeat(30) + "." + "x".repeat(160) + ".KT"
        assertTrue(attachmentNameHasTextExtension(raw))
        val safe = attachmentLabel(raw)
        assertFalse(attachmentNameHasTextExtension(safe))
        assertTrue(safe.contains("[REDACTED]"))
        assertFalse(safe.contains("sk-"))
        assertEquals(safe, attachmentLabel(safe))
        assertTrue(attachmentNameHasTextExtension("data.JsOn"))
        assertFalse(attachmentNameHasTextExtension("data.bin"))
        assertFalse(attachmentNameHasTextExtension("kt"))
    }

    private fun reject(block: () -> Unit) {
        try { block(); fail("The attachment must be rejected") }
        catch (_: IllegalArgumentException) { /* expected */ }
    }
}
