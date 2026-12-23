package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class GuardedSourceReadUiTest {
    @Test fun staleMetadataCannotBypassTransactionOrCredentialGuards() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"uncached-guards")
        try {
            FileManagementSystem(root).use { storage ->
                val records = ProjectRecords(context,UUID.randomUUID().toString())
                fun externalEdit(path: String,before: String,after: String) {
                    require(before.toByteArray().size == after.toByteArray().size)
                    storage.writeText(path,before)
                    assertEquals(before,storage.readText(path).text)
                    val target = root.resolve(path)
                    val timestamp = Files.getLastModifiedTime(target)
                    Files.write(target,after.toByteArray())
                    Files.setLastModifiedTime(target,timestamp)
                }
                externalEdit("Important.kt","val value = 1","val value = 2")
                assertTrue(runCatching { applyRevisions(storage,records,listOf(
                    Revision("Important.kt","val value = 1","val value = 3"))) }.isFailure)
                assertEquals("val value = 2",root.resolve("Important.kt").toFile().readText())
                assertTrue(records.read("pending").isEmpty())
                val before = "val key = \"" + "A".repeat(28) + "\""
                val secret = "val key = \"sk-" + "B".repeat(25) + "\""
                externalEdit("Main.kt",before,secret)
                assertTrue(runCatching { changeChatFile(storage,ToolCall(ChatTool.WRITE,"Main.kt","safe replacement")) }.isFailure)
                assertEquals(secret,root.resolve("Main.kt").toFile().readText())
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
