package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectSymbolOccurrencesTest {
    @Test
    fun classifiesResultsAndSkipsCommentsQuotedStringsAndLargerIdentifiers() {
        val files = linkedMapOf(
            "src/B.kt" to listOf(
                "import sample.Dial",
                "/* outer /* inner Dial */ still Dial */",
                "val ignored = \"Dial\" // Dial",
                "val here = Dial(DialExtra)",
                "val raw = \"\"\"",
                "Dial",
                "\"\"\"",
                "val another = Dial()",
            ).joinToString("\n"),
            "src/A.kt" to "class Dial\n",
            "error.txt" to "Dial",
        )
        val result = ProjectLens(files).occurrences("Dial")
        assertEquals(listOf(
            SymbolOccurrence("src/A.kt", 1, 7, SymbolOccurrenceKind.DECLARATION),
            SymbolOccurrence("src/B.kt", 1, 15, SymbolOccurrenceKind.IMPORT),
            SymbolOccurrence("src/B.kt", 4, 12, SymbolOccurrenceKind.REFERENCE),
            SymbolOccurrence("src/B.kt", 8, 15, SymbolOccurrenceKind.REFERENCE),
        ), result.occurrences)
        assertFalse(result.truncated)
    }

    @Test
    fun matchesSameCaseOnlyAndStopsAtExactCap() {
        val files = mapOf("sample.ts" to "// Dial\nDial dial Dial Dial\n")
        val bounded = findSymbolOccurrences(files, "Dial", emptyList(), limit = 2)
        assertEquals(listOf(1, 11), bounded.occurrences.map { it.column })
        assertTrue(bounded.truncated)
        assertFalse(findSymbolOccurrences(files, "dial", emptyList(), limit = 1).truncated)
        assertTrue(findSymbolOccurrences(files, "Dial()", emptyList()).occurrences.isEmpty())
    }
}
