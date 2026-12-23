package com.astracode.app

import com.astracode.connectors.DeveloperExtension
import org.junit.Assert.*
import org.junit.Test

class AgentSkillDiscoveryTest {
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
