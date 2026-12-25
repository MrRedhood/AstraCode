package com.astracode.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNull
import java.nio.charset.StandardCharsets.UTF_8

class PieceTableTest {
    @Test
    fun insertsAndDeletesAcrossPieceBoundaries() {
        val table = PieceTable("abcdef")
        table.insert(3, "XYZ")
        assertEquals("abcXYZdef", table.toString())
        assertEquals("cXY", table.delete(2, 5))
        assertEquals("abZdef", table.toString())
    }

    @Test
    fun byteOffsetsCountHindiAndEmojiByTheirUtf8Size() {
        val table = PieceTable("Aह😀B")
        assertEquals(1 + 3 + 4 + 1, table.byteLength)
        table.insert(8, "!")
        assertEquals("Aह😀!B", table.toString())
        assertEquals("😀!", table.substring(4, 9))
        assertEquals(0, table.lineOfOffset(8))
    }

    @Test
    fun rejectsOffsetsInsideUtf8Sequences() {
        val table = PieceTable("a😀b")
        assertFailsWith<IllegalArgumentException> { table.insert(2, "!") }
        assertFailsWith<IllegalArgumentException> { table.delete(1, 4) }
        table.insert(5, "!")
        assertEquals("a😀!b", table.toString())
    }

    @Test
    fun replacesMiddleAndKeepsPrefixAndSuffix() {
        val table = PieceTable("fun main() {}")
        table.replace(4, 8, "launch")
        assertEquals("fun launch() {}", table.toString())
    }

    @Test
    fun undoAndRedoRestoreExactContent() {
        val table = PieceTable("one")
        table.insert(3, " two")
        table.replace(0, 3, "ONE")
        assertEquals("ONE two", table.toString())
        assertTrue(table.undo())
        assertEquals("one two", table.toString())
        assertTrue(table.undo())
        assertEquals("one", table.toString())
        assertTrue(table.redo())
        assertTrue(table.redo())
        assertEquals("ONE two", table.toString())
        assertFalse(table.canRedo)
    }

    @Test
    fun textFieldSnapshotsDiffAtUtf8Boundaries() {
        val table = PieceTable("A😀B")
        table.replaceDocumentText("A😁B")
        assertEquals("A😁B", table.toString())
        table.undo()
        assertEquals("A😀B", table.toString())
        table.replaceDocumentText("ह😀B")
        assertEquals("ह😀B", table.toString())
    }

    @Test
    fun lineCountAndLineOffsetsUseBytePositions() {
        val table = PieceTable("ह😀\nB\n")
        assertEquals(3, table.lineCount())
        assertEquals(0, table.lineOfOffset(7))
        assertEquals(1, table.lineOfOffset(8))
        assertEquals(2, table.lineOfOffset(table.byteLength))
    }

    @Test
    fun automaticCompactionPreservesUndoAndRedoHistory() {
        val largeInsert = "x".repeat(256 * 1024 + 1)
        val table = PieceTable("A", historyLimit = 4)

        table.insert(1, largeInsert)
        table.delete(1, table.byteLength)
        assertEquals("A", table.toString())

        // Deleting the large append buffer triggers automatic compaction.
        // Undo/redo must still replay both edits after the storage is rebuilt.
        assertTrue(table.canUndo)
        assertTrue(table.undo())
        assertEquals("A$largeInsert", table.toString())
        assertTrue(table.undo())
        assertEquals("A", table.toString())
        assertTrue(table.canRedo)

        assertTrue(table.redo())
        assertEquals("A$largeInsert", table.toString())
        assertTrue(table.redo())
        assertEquals("A", table.toString())
    }

    @Test
    fun compactPreservesBytesAndClearsHistory() {
        val table = PieceTable("ह")
        table.insert(3, "😀")
        table.compact()
        assertEquals("ह😀", table.toString())
        assertFalse(table.canUndo)
        assertEquals(1, table.pieceCount)
        assertEquals("ह😀".toByteArray(UTF_8).size, table.byteLength)
    }

    @Test
    fun lineOffsetsRemainCorrectAcrossManyPiecesAndUnicodeText() {
        val table = PieceTable("alphaomega")
        table.insert(5, "\n")
        table.insert(6, "β\n")
        table.insert(0, "head\n")
        table.insert(table.byteLength, "\nlast")

        assertEquals("head\nalpha\nβ\nomega\nlast", table.toString())
        val bytes = table.toByteArray()
        for (offset in 0..bytes.size) {
            val isBoundary = offset == bytes.size || (bytes[offset].toInt() and 0xC0) != 0x80
            if (isBoundary) {
                val expected = bytes.take(offset).count { it == 0x0A.toByte() }
                assertEquals(expected, table.lineOfOffset(offset), "Unexpected line at byte offset $offset")
            }
        }
    }

    @Test
    fun lineOffsetValidationRejectsNegativePastEndAndSplitUtf8Positions() {
        val table = PieceTable("Aह\nB")
        assertFailsWith<IllegalArgumentException> { table.lineOfOffset(-1) }
        assertFailsWith<IllegalArgumentException> { table.lineOfOffset(table.byteLength + 1) }
        assertFailsWith<IllegalArgumentException> { table.lineOfOffset(2) }
        assertEquals(1, table.lineOfOffset(table.byteLength))
    }


    @Test
    fun utf8ByteBudgetEvictsOldestUndoAndPreservesBothStacks() {
        val table = PieceTable("A", historyLimit = 20, historyByteLimit = 7L)
        table.insert(table.byteLength, "ह")
        table.insert(table.byteLength, "😀")
        assertEquals(7L, table.retainedHistoryBytes)
        assertNull(table.consumeHistoryBudgetNotice())
        table.insert(table.byteLength, "x")
        assertEquals("Aह😀x", table.toString())
        assertEquals(5L, table.retainedHistoryBytes)
        assertEquals(UndoHistoryBudgetNotice.OLDER_EDITS_EVICTED, table.consumeHistoryBudgetNotice())
        assertNull(table.consumeHistoryBudgetNotice())

        assertTrue(table.undo())
        assertEquals("Aह😀", table.toString())
        assertEquals(5L, table.retainedHistoryBytes) // Undo moved bytes into redo.
        assertTrue(table.undo())
        assertEquals("Aह", table.toString())
        assertFalse(table.undo()) // The oldest Hindi insertion was evicted.
        assertTrue(table.canRedo)
        assertEquals(5L, table.retainedHistoryBytes)
        assertTrue(table.redo())
        assertTrue(table.redo())
        assertEquals("Aह😀x", table.toString())
        assertEquals(5L, table.retainedHistoryBytes)

        table.insert(table.byteLength, "zz")
        table.insert(table.byteLength, "q")
        assertEquals(4L, table.retainedHistoryBytes)
        assertEquals("Aह😀xzzq", table.toString())
        // Older-history status is nonintrusive: one notice per buffer,
        // not an alert on each keystroke after the budget is reached.
        assertNull(table.consumeHistoryBudgetNotice())
    }

    @Test
    fun branchingAfterUndoReleasesRedoBytesWithoutLosingValidUndo() {
        val table = PieceTable("one", historyByteLimit = 7L)
        table.insert(table.byteLength, "x")
        table.insert(table.byteLength, "😀")
        assertTrue(table.undo())
        assertEquals(5L, table.retainedHistoryBytes)
        assertTrue(table.canRedo)
        table.replace(3, 4, "ह")
        assertFalse(table.canRedo)
        assertEquals(5L, table.retainedHistoryBytes)
        assertEquals("oneह", table.toString())
        assertTrue(table.undo())
        assertEquals("onex", table.toString())
        assertTrue(table.undo())
        assertEquals("one", table.toString())
        assertTrue(table.redo())
        assertTrue(table.redo())
        assertEquals("oneह", table.toString())
        assertNull(table.consumeHistoryBudgetNotice())
    }

    @Test
    fun oversizedEditKeepsItsDocumentAndStartsANewCompatibleHistoryChain() {
        val table = PieceTable("a", historyByteLimit = 6L)
        table.insert(1, "b")
        table.insert(2, "c")
        assertTrue(table.undo())
        assertTrue(table.canRedo)
        table.replace(0, table.byteLength, "😀😀")
        assertEquals("😀😀", table.toString())
        assertEquals(8, table.byteLength)
        assertEquals(0L, table.retainedHistoryBytes)
        assertFalse(table.canUndo)
        assertFalse(table.canRedo)
        assertEquals(UndoHistoryBudgetNotice.EDIT_TOO_LARGE, table.consumeHistoryBudgetNotice())
        assertNull(table.consumeHistoryBudgetNotice())
        table.insert(table.byteLength, "x")
        assertTrue(table.undo())
        assertEquals("😀😀", table.toString())
        assertFalse(table.undo())
        assertTrue(table.redo())
        assertEquals("😀😀x", table.toString())
        assertEquals(1L, table.retainedHistoryBytes)
    }

    @Test
    fun defaultHistoryByteLimitBoundsRepeatedLargeReplacements() {
        // Six one-MiB replacements cost twelve MiB of retained undo payload
        // without the new limit, even though the live source is only one MiB.
        val size = 1024 * 1024
        val a = "a".repeat(size)
        val b = "b".repeat(size)
        val table = PieceTable(a)
        repeat(6) { index ->
            table.replaceDocumentText(if(index % 2 == 0) b else a)
            assertTrue(table.retainedHistoryBytes <= DEFAULT_UNDO_HISTORY_BYTE_LIMIT)
            assertEquals(size, table.byteLength)
        }
        assertEquals(DEFAULT_UNDO_HISTORY_BYTE_LIMIT, table.retainedHistoryBytes)
        assertEquals(UndoHistoryBudgetNotice.OLDER_EDITS_EVICTED, table.consumeHistoryBudgetNotice())
        repeat(4) { index ->
            assertTrue(table.undo())
            assertTrue(table.toString() == if(index % 2 == 0) b else a)
        }
        assertFalse(table.undo())
        assertEquals(DEFAULT_UNDO_HISTORY_BYTE_LIMIT, table.retainedHistoryBytes)
        repeat(4) { index ->
            assertTrue(table.redo())
            assertTrue(table.toString() == if(index % 2 == 0) b else a)
        }
        assertFalse(table.canRedo)
        table.compact()
        assertTrue(table.toString() == a)
        assertEquals(0L, table.retainedHistoryBytes)
        assertFalse(table.canUndo)
        assertFalse(table.canRedo)
    }

    @Test
    fun legacyCountLimitAndDisabledHistoryRemainUnchanged() {
        val table = PieceTable(historyLimit = 2, historyByteLimit = 100L)
        table.insert(0, "a")
        table.insert(1, "b")
        table.insert(2, "c")
        assertEquals(2L, table.retainedHistoryBytes)
        assertNull(table.consumeHistoryBudgetNotice())
        assertTrue(table.undo())
        assertTrue(table.undo())
        assertEquals("a", table.toString())
        assertFalse(table.undo())

        val disabled = PieceTable("A", historyLimit = 0)
        disabled.insert(1, "ह")
        assertEquals("Aह", disabled.toString())
        assertEquals(0L, disabled.retainedHistoryBytes)
        assertFalse(disabled.canUndo)
        assertNull(disabled.consumeHistoryBudgetNotice())
    }
}
