package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class RecoveryCopyInventoryTest {
    private val first = ".astracode-backup-aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.txt"
    private val second = ".astracode-backup-bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    private val third = ".astracode-backup-cccccccc-cccc-cccc-cccc-cccccccccccc.bin"
    private fun file(id: String, name: String, bytes: Long? = null) =
        RecoveryInventoryRow(id, name, FileEntryType.FILE, bytes)
    private fun folder(id: String, name: String) =
        RecoveryInventoryRow(id, name, FileEntryType.DIRECTORY, null)

    @Test fun seesOnlyBackupShapedRegularFilesAndUnknownSizesWithoutTraversingReservedData() {
        val traversed = mutableListOf<String>()
        val inventory = inventoryRecoveryCopies("root") { id, _ ->
            traversed += id
            RecoveryInventoryPage(when (id) {
                "root" -> listOf(file("a", first, 12), folder("folder", "src"),
                    folder("internal", ".astracode-operations"), file("not-copy", ".astracode-tmp-aaaa", 23),
                    file("not-generated", ".astracode-backup-unrelated", 40))
                "folder" -> listOf(file("b", second), file("c", third, 3))
                else -> error("unexpected folder")
            }, true)
        }
        assertEquals(listOf("root", "folder"), traversed)
        assertTrue(inventory.complete)
        assertEquals(listOf(first, "src/$second", "src/$third"), inventory.copies.map { it.path })
        assertEquals(15L, inventory.knownReportedBytes ?: -1L)
        assertEquals(1, inventory.unknownSizeCount)
    }

    @Test fun rowAndFolderCapsDoNotReportCutoffAsComplete() {
        val rootRows = listOf(file("a", first, 3), folder("folder", "src"))
        val truncated = inventoryRecoveryCopies("root", maxRows = 1) { _, remaining ->
            RecoveryInventoryPage(rootRows.take(remaining), false)
        }
        assertFalse(truncated.complete)
        assertTrue(truncated.copies.isEmpty())
        val folderLimit = inventoryRecoveryCopies("root", maxFolders = 1) { id, _ ->
            assertEquals("root", id)
            RecoveryInventoryPage(rootRows, true)
        }
        assertFalse(folderLimit.complete)
        assertEquals(listOf(first), folderLimit.copies.map { it.path })
    }

    @Test fun duplicatePathsAndAliasesAreNotReportedAsCertainLocations() {
        val result = inventoryRecoveryCopies("root") { id, _ ->
            RecoveryInventoryPage(when (id) {
                "root" -> listOf(file("same", first, 6), folder("one", "one"), folder("two", "two"),
                    file("dupe1", second), file("dupe2", second))
                "one" -> listOf(file("nested", third, 5))
                "two" -> listOf(file("same", first, 7), folder("one", "alias"))
                else -> error("unexpected")
            }, true)
        }
        assertFalse(result.complete)
        assertTrue(result.copies.isEmpty())
    }

    @Test fun unavailableRootFailsButUnreadableNestedFolderKeepsRootObservations() {
        assertTrue(runCatching {
            inventoryRecoveryCopies("root") { _, _ -> throw IOException("Unavailable") }
        }.exceptionOrNull() is IOException)
        val partial = inventoryRecoveryCopies("root") { id, _ ->
            if (id != "root") throw IOException("Unreadable")
            RecoveryInventoryPage(listOf(file("a", first), folder("folder", "src")), true)
        }
        assertFalse(partial.complete)
        assertEquals(listOf(first), partial.copies.map { it.path })
        assertEquals(1, partial.unknownSizeCount)
    }

    @Test fun cannotOverflowProviderReportedTotal() {
        val inventory = inventoryRecoveryCopies("root") { _, _ ->
            RecoveryInventoryPage(listOf(file("a", first, Long.MAX_VALUE), file("b", second, 1)), true)
        }
        assertTrue(inventory.complete)
        assertNull(inventory.knownReportedBytes)
        assertEquals(2, inventory.copies.size)
    }
}
