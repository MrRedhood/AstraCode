package com.astracode.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualizedCodeEditorTest {
    @Test
    fun physicalKeyEditCaretIsNotClampedUntilAcceptedNewTextExists() {
        val before=TextFieldValue("end",selection=TextRange(3))
        // This was the old keyboard callback: composing a new selection on
        // the old buffer clamps it to the old EOF and loses the intended caret.
        assertEquals(TextRange(3),before.copy(selection=TextRange(7),composition=null).selection)
        val tab=virtualKeyboardEditValue("end    ",TextRange(7))
        assertEquals(TextRange(7),tab.selection)
        assertEquals("end    ",tab.text)
        val pasted=virtualKeyboardEditValue(tab.text+"XY",TextRange(9))
        assertEquals(TextRange(9),pasted.selection)
        val replaced=virtualKeyboardEditValue("end    Z😀",TextRange(10))
        assertEquals(TextRange(10),replaced.selection)
        assertEquals(TextRange(7,10),virtualKeyboardEditValue(replaced.text,TextRange(7,10)).selection)
        assertEquals(null,replaced.composition)
    }

    @Test
    fun lineIndexFindsLogicalLinesIncludingTrailingEmptyLine() {
        val index = VirtualLineIndex("one\ntwo\n")

        assertEquals(3, index.lineCount)
        assertEquals(0, index.lineStart(0))
        assertEquals(4, index.lineStart(1))
        assertEquals(8, index.lineStart(2))
        assertEquals(3, index.lineEnd(0))
        assertEquals(7, index.lineEnd(1))
        assertEquals(8, index.lineEnd(2))
        assertEquals(2, index.lineForOffset(8))
    }

    @Test
    fun lineIndexHandlesWindowsLineEndingsWithoutShowingCarriageReturns() {
        val index = VirtualLineIndex("first\r\nsecond\r\n")

        assertEquals(3, index.lineCount)
        assertEquals("first", "first\r\nsecond\r\n".substring(index.lineStart(0), index.lineEnd(0)))
        assertEquals("second", "first\r\nsecond\r\n".substring(index.lineStart(1), index.lineEnd(1)))
    }

    @Test
    fun incrementalLineIndexUpdateHandlesInsertedAndRemovedNewlines() {
        val original = "one\ntwo\nthree"
        val index = VirtualLineIndex(original)

        val inserted = original.replaceRange(5, 5, "x\n")
        index.update(inserted, editStart = 5, oldEditEnd = 5, newEditEnd = 7)
        assertEquals(4, index.lineCount)
        assertEquals(listOf("one", "tx", "wo", "three"), (0 until index.lineCount).map {
            inserted.substring(index.lineStart(it), index.lineEnd(it))
        })

        val joined = inserted.replaceRange(6, 7, "")
        index.update(joined, editStart = 6, oldEditEnd = 7, newEditEnd = 6)
        assertEquals(3, index.lineCount)
        assertEquals(listOf("one", "txwo", "three"), (0 until index.lineCount).map {
            joined.substring(index.lineStart(it), index.lineEnd(it))
        })
    }

    @Test
    fun lineIndexFallsBackSafelyForProgrammaticWholeDocumentChanges() {
        val index = VirtualLineIndex("old\ntext")
        val replacement = "new\ncontent\nwith\nlines\n"

        index.update(replacement)

        assertEquals(5, index.lineCount)
        assertEquals(listOf("new", "content", "with", "lines", ""), (0 until index.lineCount).map {
            replacement.substring(index.lineStart(it), index.lineEnd(it))
        })
    }

    @Test
    fun multilineSelectionReplacementExtractsOnlyInsertedText() {
        assertEquals("X", insertedTextFromLineChange("abcde", "abXde"))
        assertEquals("", insertedTextFromLineChange("abcde", "ab"))
        assertEquals("\nnext", insertedTextFromLineChange("line", "line\nnext"))
    }

    @Test
    fun incrementalIndexMatchesFullRebuildAcrossRandomEdits() {
        val random = java.util.Random(7L)
        var source = buildString {
            repeat(100) {
                append(listOf('a', 'b', '\n', '\r')[random.nextInt(4)])
            }
        }
        val index = VirtualLineIndex(source)

        repeat(250) {
            val start = random.nextInt(source.length + 1)
            val oldEnd = start + random.nextInt(source.length - start + 1)
            val inserted = buildString {
                repeat(random.nextInt(5)) {
                    append(listOf('x', 'y', '\n', '\r')[random.nextInt(4)])
                }
            }
            val updated = source.replaceRange(start, oldEnd, inserted)
            index.update(
                updated,
                editStart = start,
                oldEditEnd = oldEnd,
                newEditEnd = start + inserted.length,
            )
            source = updated
            val rebuilt = VirtualLineIndex(source)

            assertEquals(rebuilt.lineCount, index.lineCount)
            assertEquals(
                (0 until rebuilt.lineCount).map { rebuilt.lineStart(it) },
                (0 until index.lineCount).map { index.lineStart(it) },
            )
            assertEquals(
                (0 until rebuilt.lineCount).map { rebuilt.lineEnd(it) },
                (0 until index.lineCount).map { index.lineEnd(it) },
            )
        }
    }

    @Test
    fun primitiveLineIndexHandlesHundredsOfThousandsOfLines() {
        val source = buildString {
            repeat(200_000) {
                append("x\n")
            }
        }
        val index = VirtualLineIndex(source)

        assertEquals(200_001, index.lineCount)
        assertEquals(source.length, index.lineStart(200_000))
        assertEquals("x", source.substring(index.lineStart(199_999), index.lineEnd(199_999)))
    }

    @Test
    fun largeDocumentThresholdLeavesShortFilesOnExistingEditor() {
        assertFalse(shouldUseVirtualizedEditor(VIRTUALIZED_EDITOR_THRESHOLD_CHARS - 1))
        assertTrue(shouldUseVirtualizedEditor(VIRTUALIZED_EDITOR_THRESHOLD_CHARS))
    }
}
