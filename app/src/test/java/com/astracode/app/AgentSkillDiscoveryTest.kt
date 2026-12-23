package com.astracode.app

import com.astracode.connectors.DeveloperExtension
import org.junit.Assert.*
import org.junit.Test

class AgentSkillDiscoveryTest {
    @Test fun preparedReferenceReceiptDistinguishesInstructionsFromCatalogOnly() {
        val a = DeveloperExtension("Android alpha","1","a",skill="a".repeat(8000))
        val b = DeveloperExtension("Build beta","1","b",skill="b".repeat(8000))
        val c = DeveloperExtension("Database gamma","1","c",skill="c".repeat(8000))
        val result = prepareSkillContext("Android alpha",listOf(c,b,a))
        assertTrue(result.references.contains("Selected skill instructions · Android alpha"))
        assertTrue(result.references.contains("Selected skill instructions · Build beta"))
        assertTrue(result.references.contains("Selected skill catalog only · Database gamma"))
        assertTrue(result.text.contains("Other selected skills"))
        assertFalse(result.references.any { it.contains("a".repeat(100)) })
    }
    @Test fun ranksNameMatchesAndKeepsUnrelatedCatalogDiscoverableWithoutSelectingIt() {
        val tests = DeveloperExtension("Android test","1","test123",skill="Run regression checks")
        val generic = DeveloperExtension("Build guide","1","build123",skill="Android test with compiler")
        val other = DeveloperExtension("Database migration","1","db123",skill="Review SQL schema")
        val ranked = rankTaskSkills("please Android test",listOf(other,generic,tests))
        assertEquals(tests,ranked.first().extension)
        assertEquals(setOf("android","test"),ranked.first().matchingWords)
        assertEquals(0,ranked.last().score)
        val context = skillContext("Android test",listOf(generic,tests))
        assertTrue(context.indexOf("[Android test]") < context.indexOf("[Build guide]"))
        assertFalse(context.contains("Database migration"))
        assertTrue(rankTaskSkills("please make the app",listOf(tests)).single().matchingWords.isEmpty())
    }
}
