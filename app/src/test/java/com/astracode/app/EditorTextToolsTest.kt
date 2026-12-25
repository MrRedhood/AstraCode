package com.astracode.app

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTextToolsTest {
    @Test
    fun minimalEditorTextEditReturnsOnlyChangedUtf16Range() {
        val edit = minimalEditorTextEdit(
            "fun main() { println(1) }",
            "fun main() { println(2) }",
        )
        assertEquals(EditorTextEdit(21, 22, "2"), edit)
    }

    @Test
    fun minimalEditorTextEditHandlesInsertionAndDeletion() {
        assertEquals(EditorTextEdit(3, 3, "XYZ"), minimalEditorTextEdit("abc", "abcXYZ"))
        assertEquals(EditorTextEdit(1, 3, ""), minimalEditorTextEdit("abcd", "ad"))
    }

    @Test
    fun minimalEditorTextEditNeverSplitsAnEmojiSurrogatePair() {
        val oldText = "A😀B"
        val newText = "A😁B"
        val edit = minimalEditorTextEdit(oldText, newText)!!

        assertEquals(1, edit.start)
        assertEquals(3, edit.end)
        assertEquals("😁", edit.replacement)
        assertTrue(!splitsSurrogatePair(oldText, edit.start))
        assertTrue(!splitsSurrogatePair(oldText, edit.end))
        assertTrue(!splitsSurrogatePair(newText, edit.start))
        assertTrue(!splitsSurrogatePair(newText, edit.start + edit.replacement.length))
        assertEquals(newText, oldText.replaceRange(edit.start, edit.end, edit.replacement))
    }

    @Test
    fun minimalEditorTextEditWidensSharedSurrogateAtPrefixAndSuffix() {
        val oldPrefix = "A😀B"
        val newPrefix = "A😁B"
        val prefixEdit = minimalEditorTextEdit(oldPrefix, newPrefix)!!
        assertEquals(1, prefixEdit.start)
        assertEquals(3, prefixEdit.end)
        assertEquals(newPrefix, oldPrefix.replaceRange(prefixEdit.start, prefixEdit.end, prefixEdit.replacement))

        val oldSuffix = "A😀B"
        val newSuffix = "A😂B"
        val suffixEdit = minimalEditorTextEdit(oldSuffix, newSuffix)!!
        assertEquals(1, suffixEdit.start)
        assertEquals(3, suffixEdit.end)
        assertEquals(newSuffix, oldSuffix.replaceRange(suffixEdit.start, suffixEdit.end, suffixEdit.replacement))
    }

    @Test
    fun minimalEditorTextEditReturnsNullWhenTextIsUnchanged() {
        assertEquals(null, minimalEditorTextEdit("Aह😀B", "Aह😀B"))
    }

    @Test
    fun lineNumbersOnlyCoverLogicalLinesInTheBuffer() {
        val transformed = lineNumberVisualTransformation().filter(AnnotatedString("alpha\nbeta\n"))
        assertEquals("1 │ ", lineNumberVisualTransformation().filter(AnnotatedString("")).text.text)

        assertEquals("1 │ alpha\n2 │ beta\n3 │ ", transformed.text.text)
        assertEquals(4, transformed.offsetMapping.originalToTransformed(0))
        assertEquals(14, transformed.offsetMapping.originalToTransformed(6))
        assertEquals(7, transformed.offsetMapping.transformedToOriginal(15))
    }

    @Test
    fun braceFoldingIgnoresBracesInsideStringsAndComments() {
        val source = "fun main() {\n    val marker = \"{ text }\"\n    /* } is not a block end */\n}\n"
        val regions = findCodeFoldRegions(source)

        assertEquals(1, regions.size)
        assertEquals(1, regions.single().startLine)
        assertEquals(4, regions.single().endLine)
        assertEquals("fun main() {", regions.single().label)

        val folded = codeFoldingVisualTransformation(regions, setOf(1)).filter(AnnotatedString(source))
        assertEquals("1 │ fun main() { … 3 lines folded …\n5 │ ", folded.text.text)
        assertEquals(4, folded.offsetMapping.originalToTransformed(0))
        for (offset in 0..source.length) {
            assertTrue(folded.offsetMapping.originalToTransformed(offset) in 0..folded.text.length)
        }
        for (offset in 0..folded.text.length) {
            assertTrue(folded.offsetMapping.transformedToOriginal(offset) in 0..source.length)
        }
    }

    @Test
    fun braceFoldingFindsNestedRegionsAndKeepsLogicalLineNumbers() {
        val source = "fun outer() {\n    if (true) {\n        println(\"ok\")\n    }\n}\n"
        val regions = findCodeFoldRegions(source)

        assertEquals(2, regions.size)
        assertEquals(1, regions[0].startLine)
        assertEquals(5, regions[0].endLine)
        assertEquals(2, regions[1].startLine)
        assertEquals(4, regions[1].endLine)
        val folded = codeFoldingVisualTransformation(regions, setOf(1)).filter(AnnotatedString(source))
        assertEquals("1 │ fun outer() { … 4 lines folded …\n6 │ ", folded.text.text)
    }

    @Test
    fun findNextAndPreviousWrapAndSelectLiteralMatches() {
        val value = TextFieldValue("x + y\nx + z\n", selection = TextRange(0))

        val first = findNextMatch(value, "x +")
        assertEquals(TextRange(0, 3), first.selection)

        val second = findNextMatch(first, "x +")
        assertEquals(TextRange(6, 9), second.selection)

        val wrapped = findNextMatch(second, "x +")
        assertEquals(TextRange(0, 3), wrapped.selection)

        val previous = findPreviousMatch(wrapped.copy(selection = TextRange(10)), "x +")
        assertEquals(TextRange(6, 9), previous.selection)
    }

    @Test
    fun findCyclesOnlyThroughCountedNonOverlappingLiteralMatches() {
        val source="aaaaa"
        assertEquals(2,countMatches(source,"aa"))
        val empty=TextFieldValue(source,selection=TextRange(0))
        val first=findNextMatch(empty,"aa")
        val second=findNextMatch(first,"aa")
        assertEquals(TextRange(0,2),first.selection)
        assertEquals(TextRange(2,4),second.selection)
        assertEquals(first.selection,findNextMatch(second,"aa").selection)
        assertEquals(second.selection,findPreviousMatch(first,"aa").selection)
        assertEquals(first.selection,findPreviousMatch(second,"aa").selection)
        assertEquals(second.selection,findNextMatch(empty.copy(selection=TextRange(1)),"aa").selection)
        assertEquals(first.selection,findPreviousMatch(empty.copy(selection=TextRange(2)),"aa").selection)

        val (replacement,count)=replaceAllMatches(first,"aa","X")
        assertEquals(2,count)
        assertEquals("XXa",replacement.text)
        val (fromCaret,didReplace)=replaceOneMatch(empty.copy(selection=TextRange(1)),"aa","X")
        assertTrue(didReplace)
        assertEquals("aaXa",fromCaret.text)
        // A literal range deliberately selected by the user may still be
        // replaced on request, even if it is not a count/navigation match.
        val (manual,manualReplaced)=replaceOneMatch(empty.copy(selection=TextRange(1,3)),"aa","X")
        assertTrue(manualReplaced)
        assertEquals("aXaa",manual.text)
    }

    @Test
    fun countedMatchNavigationAgreesWithLiteralReplaceAllAtEveryCaretBoundary() {
        for(source in listOf("","aaaaa","abababa","banana","AaAAaa","x+x+x","😀😀😀","a\na\na\n")){
            for(query in listOf("","aa","a","Aa","aba","ana","+","x+x","😀😀","a\na")){
                // Regex with an escaped literal independently enumerates
                // non-overlapping, case-sensitive match starts.
                val expected=if(query.isEmpty())emptyList() else Regex(Regex.escape(query)).findAll(source).map{it.range.first}.toList()
                assertEquals(expected.size,countMatches(source,query))
                for(caret in 0..source.length){
                    val value=TextFieldValue(source,selection=TextRange(caret))
                    val next=expected.firstOrNull{it>=caret}?:expected.firstOrNull()
                    val previous=expected.lastOrNull{it<caret}?:expected.lastOrNull()
                    assertEquals(next?.let{TextRange(it,it+query.length)}?:value.selection,findNextMatch(value,query).selection)
                    assertEquals(previous?.let{TextRange(it,it+query.length)}?:value.selection,findPreviousMatch(value,query).selection)
                }
            }
        }
    }

    @Test
    fun longOverlappingNeedleUsesTheSameCanonicalWrapWithoutAStoredMatchList() {
        val query="a".repeat(65)
        val source="a".repeat(131)
        val initial=TextFieldValue(source,selection=TextRange(0))
        assertEquals(2,countMatches(source,query))
        val first=findNextMatch(initial,query)
        val second=findNextMatch(first,query)
        assertEquals(TextRange(0,65),first.selection)
        assertEquals(TextRange(65,130),second.selection)
        assertEquals(second.selection,findPreviousMatch(first,query).selection)
        assertEquals(first.selection,findNextMatch(second,query).selection)
    }

    @Test
    fun replaceOneThenReplaceAllSupportsWordsSymbolsAndLineBreaks() {
        val initial = TextFieldValue("val target = 1\nval target = 2\n", selection = TextRange(0))
        val firstMatch = findNextMatch(initial, "target")
        val (oneReplaced, didReplace) = replaceOneMatch(firstMatch, "target", "answer")

        assertTrue(didReplace)
        assertEquals("val answer = 1\nval target = 2\n", oneReplaced.text)

        val (allReplaced, count) = replaceAllMatches(oneReplaced, "target", "item")
        assertEquals(1, count)
        assertEquals("val answer = 1\nval item = 2\n", allReplaced.text)

        val multiline = TextFieldValue("first line\nsecond line", selection = TextRange(0))
        val (joined, multilineCount) = replaceAllMatches(multiline, "first line\nsecond line", "joined")
        assertEquals(1, multilineCount)
        assertEquals("joined", joined.text)
    }

    @Test
    fun replaceAllReplacesEveryOccurrenceAndKeepsUnrelatedTextAndCaret() {
        val source = "keep target; keep target; untouched"
        val value = TextFieldValue(source, selection = TextRange(source.indexOf("untouched")))

        val (replaced, count) = replaceAllMatches(value, "target", "answer")

        assertEquals(2, count)
        assertEquals("keep answer; keep answer; untouched", replaced.text)
        assertEquals(TextRange(replaced.text.indexOf("untouched")), replaced.selection)
    }

    @Test
    fun replaceAllKeepsCaretInsideShortenedReplacementAtItsEnd() {
        val source = "left target right"
        val matchStart = source.indexOf("target")
        val value = TextFieldValue(source, selection = TextRange(matchStart + 5))

        val (updated, count) = replaceAllMatches(value, "target", "x")

        assertEquals(1, count)
        assertEquals("left x right", updated.text)
        assertEquals(TextRange(matchStart + 1), updated.selection)
    }

    @Test
    fun emptySearchNeverMatchesOrChangesText() {
        val value = TextFieldValue("keep me")
        assertEquals(0, countMatches(value.text, ""))
        val (result, replaced) = replaceOneMatch(value, "", "bad")
        assertFalse(replaced)
        assertEquals(value.text, result.text)
    }
    @Test
    fun syntaxHighlighterRecognizesMoreThan150LanguageNamesAndCommonTypes() {
        assertTrue(supportedSyntaxLanguageCount() >= 150)
        assertEquals("Kotlin", detectSyntaxLanguage("src/Main.kt")?.name)
        assertEquals("Python", detectSyntaxLanguage("script.py")?.name)
        assertEquals("HTML", detectSyntaxLanguage("view.html")?.name)
        assertEquals("SQL", detectSyntaxLanguage("query.sql")?.name)

        val source = "fun greet(name: String) {\n  // note\n  println(\"hello\")\n  val n = 42\n}"
        val spans = findSyntaxHighlightSpans(source, "Main.kt")
        assertTrue(spans.any { source.substring(it.start, it.end) == "fun" && it.style.color == SyntaxPalette.Keyword })
        assertTrue(spans.any { source.substring(it.start, it.end) == "String" && it.style.color == SyntaxPalette.Type })
        assertTrue(spans.any { source.substring(it.start, it.end) == "// note" && it.style.color == SyntaxPalette.Comment })
        assertTrue(spans.any { source.substring(it.start, it.end) == "\"hello\"" && it.style.color == SyntaxPalette.String })
        assertTrue(spans.any { source.substring(it.start, it.end) == "42" && it.style.color == SyntaxPalette.Number })
    }

    @Test
    fun syntaxHighlightWindowAddsExactlyFifteenLinesAndClampsToFileEdges() {
        assertEquals(1..35, syntaxHighlightWindow(1, 20, 1_000))
        assertEquals(85..135, syntaxHighlightWindow(100, 120, 1_000))
        assertEquals(5..30, syntaxHighlightWindow(20, 30, 30))
        assertEquals(1..1, syntaxHighlightWindow(1, 1, 1))
    }

    @Test
    fun largeFilesOnlyTokenizeTheRequestedLineWindow() {
        val source = buildString {
            repeat(40_000) { line -> append("val token$line = $line\n") }
        }
        assertTrue(source.length > 512 * 1024)
        val spans = findSyntaxHighlightSpans(
            source,
            "Large.kt",
            101..110,
            syntaxSourceLineStarts(source),
        )
        assertTrue(spans.isNotEmpty())
        fun offsetAfterLines(lineCount: Int): Int {
            var offset = 0
            repeat(lineCount) {
                val newline = source.indexOf('\n', offset)
                if (newline < 0) return source.length
                offset = newline + 1
            }
            return offset
        }
        val windowStart = offsetAfterLines(100)
        val windowEnd = offsetAfterLines(110)
        assertTrue(spans.all { it.start >= windowStart && it.end <= windowEnd })
        assertTrue(spans.any { source.substring(it.start, it.end) == "val" })
        assertTrue(spans.none { source.substring(it.start, it.end) == "token99" })
    }

    @Test
    fun syntaxHighlightingPreservesEditorTextAndComposesWithLineNumbers() {
        val source = "fun answer() = 42\n"
        val transformed = codeFoldingVisualTransformation(emptyList(), emptySet(), "Answer.kt")
            .filter(AnnotatedString(source))

        assertEquals("1 │ fun answer() = 42\n2 │ ", transformed.text.text)
        val keywordStart = transformed.text.text.indexOf("fun")
        assertTrue(transformed.text.spanStyles.any {
            it.start == keywordStart && it.end == keywordStart + 3 &&
                it.item.color == SyntaxPalette.Keyword
        })
        for (offset in 0..source.length) {
            assertTrue(transformed.offsetMapping.originalToTransformed(offset) in 0..transformed.text.length)
        }
    }

    @Test
    fun unknownAndOversizedFilesSkipHighlightingSafely() {
        assertTrue(findSyntaxHighlightSpans("val x = 1", "notes.unknownext").isEmpty())
        assertTrue(findSyntaxHighlightSpans("x".repeat(512 * 1024 + 1), "main.kt").isEmpty())
    }




    @Test
    fun floatingToolsDuplicateMoveIndentAndCommentLinesSafely() {
        val original = TextFieldValue("alpha\nbeta", selection = TextRange(2))
        val duplicate = applyEditorTool(EditorToolAction.DUPLICATE_LINE, original, "Main.kt")
        assertEquals("alpha\nalpha\nbeta", duplicate.value.text)

        val moved = applyEditorTool(EditorToolAction.MOVE_LINE_DOWN, original, "Main.kt")
        assertEquals("beta\nalpha", moved.value.text)

        val indented = applyEditorTool(EditorToolAction.INDENT, original, "Main.kt")
        assertEquals("    alpha\nbeta", indented.value.text)

        val commented = applyEditorTool(
            EditorToolAction.TOGGLE_COMMENT,
            TextFieldValue("  val n = 1", selection = TextRange(8)),
            "Main.kt",
        )
        assertEquals("  // val n = 1", commented.value.text)
        val uncommented = applyEditorTool(EditorToolAction.TOGGLE_COMMENT, commented.value, "Main.kt")
        assertEquals("  val n = 1", uncommented.value.text)
    }

    @Test
    fun advancedAndAstraCodeToolsTransformTextAndBuildContextCapsules() {
        val trimmed = applyEditorTool(
            EditorToolAction.TRIM_TRAILING_WHITESPACE,
            TextFieldValue("val answer = 42   \n"),
            "Main.kt",
        )
        assertEquals("val answer = 42\n", trimmed.value.text)

        val source = "before\nval answer = 42\nafter"
        val selected = TextFieldValue(source, selection = TextRange(7, 22))
        val capsule = applyEditorTool(EditorToolAction.CONTEXT_CAPSULE, selected, "src/Main.kt")
        assertEquals(source, capsule.value.text)
        assertTrue(capsule.clipboardText!!.contains("File: src/Main.kt"))
        assertTrue(capsule.clipboardText.contains("<<< SELECTED CODE START >>>"))
        assertTrue(capsule.clipboardText.contains("val answer = 42"))

        val pulse = applyEditorTool(EditorToolAction.SELECTION_PULSE, selected, "src/Main.kt")
        assertTrue(pulse.message.contains("15 chars"))
        assertTrue(pulse.message.contains("3 words"))
    }
}
