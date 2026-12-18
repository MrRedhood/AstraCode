package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.Base64
import java.security.MessageDigest

class EditorCopyTest {
    private val project = "project-abc_123"

    @Test fun decodedCopyChecksIntegrityAndPreservesExactText() {
        fun packet(bytes: ByteArray): String {
            val hex = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            return hex + ":" + Base64.getEncoder().encodeToString(bytes)
        }
        for (text in listOf("first\r\n🪐 सूत्र\n", "", "x".repeat(32768))) {
            assertEquals(text, EditorCopyIndex.decode(packet(text.toByteArray()) + "\n"))
        }
        val valid = packet("after".toByteArray())
        val invalid = listOf(valid.dropLast(3), valid.take(65) + "YWJj", packet(byteArrayOf(-1)),
            packet(byteArrayOf(0)), packet("x".repeat(32769).toByteArray()))
        invalid.forEach { assertTrue(runCatching { EditorCopyIndex.decode(it) }.isFailure) }
    }

    @Test fun reviewPreservesLineNumbersAndTrailingLineRemoval() {
        val file = CopyTarget("src/Test.kt", "same\nold\nalso same\n")
        val edit = CopyChange(project, file, "same\nnew\nalso same\n")
        assertEquals("2  old" to "2  new", edit.review())
        assertEquals("4  " to "—", edit.copy(edited = file.text.trimEnd()).review())
        assertEquals("—" to "2  more", edit.copy(edited = "same\nmore\nold\nalso same\n").review())
    }

    @Test fun changedOrUnexportedOriginalsCannotBeReplaced() {
        val cache = Files.createTempDirectory("copy-review").toFile()
        val file = CopyTarget("src/Test.kt", "val x = 1")
        val change = CopyChange(project, file, "val x = 2")
        try {
            FileManagementSystem(cache.resolve("workspace").toPath()).use { storage ->
                storage.writeText(file.path, file.text)
                val index = EditorCopyIndex()
                index.add("README.md", "intro".toByteArray())
                index.add(file.path, file.text.toByteArray())
                index.save(cache, project)
                fun valid(target: CopyTarget) = runCatching { EditorCopyIndex.verify(cache, project, target, storage) }.isSuccess
                assertTrue(valid(file))
                storage.writeText("new.kt", file.text)
                assertFalse(valid(file.copy(path = "new.kt")))
                val local = file.copy(text = "val x = 3")
                storage.writeText(file.path, local.text)
                assertFalse(valid(file))
                assertFalse(valid(local))
                assertEquals(local.text, storage.readText(file.path).text)
                storage.writeText(file.path, change.edited)
                assertFalse(valid(file.copy(text = change.edited)))
                EditorCopyIndex.advance(cache, change)
                assertTrue(valid(file.copy(text = change.edited)))
                assertFalse(valid(file))
                assertTrue(EditorCopyIndex.indexFile(cache, project).delete())
                assertFalse(valid(file.copy(text = change.edited)))
            }
        } finally { cache.deleteRecursively() }
    }
}
