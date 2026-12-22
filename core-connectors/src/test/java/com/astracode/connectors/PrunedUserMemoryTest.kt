package com.astracode.connectors

import org.junit.Assert.*
import org.junit.Test

class PrunedUserMemoryTest {
    @Test fun capsExcerptsPrefersCurrentInstructionsAndNeverStoresFencedCode() {
        val entries = (1L..20L).map { requireNotNull(PrunedUserMemory.excerpt(it,it,"Always keep rule $it.")) }
        val combined = PrunedUserMemory.combine(emptyList(),entries)
        assertEquals(8,combined.size)
        assertEquals("Always keep rule 20.",combined.last().text)
        assertEquals(combined,PrunedUserMemory.decode(PrunedUserMemory.encode(combined)))
        assertNull(PrunedUserMemory.excerpt(21,21,"~~~kt\nval hidden = 1\n~~~"))
        assertNull(PrunedUserMemory.excerpt(23,23,"\tval hidden = 1"))
        assertNull(PrunedUserMemory.excerpt(24,24,"x".repeat(2050) + "\n```\ncode\n```"))
        val value = requireNotNull(PrunedUserMemory.excerpt(22,22,"Always protect Bearer abcdefghijklmnopqrstuvwxyz"))
        assertFalse(value.text.contains("abcdefghijklmnopqrstuvwxyz"))
    }
}
