package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectDecisionMemoryTest {
    @Test fun choosesOnlyMatchingUserDecisionsWithinBudget() {
        val decisions = listOf(
            ProjectDecision("a", 1, "Preserve Kotlin Gradle wrapper."),
            ProjectDecision("b", 2, "Use Gradle only for Kotlin builds."),
            ProjectDecision("c", 3, "Use Python for assistant tooling."),
            ProjectDecision("d", 4, "Gradle " + "detail ".repeat(90)),
        )
        val matched = matchingProjectDecisions(decisions, "Kotlin Gradle")
        assertEquals(listOf(decisions[1].text, decisions[0].text), matched)
        assertTrue(matchingProjectDecisions(decisions, "No relevant data").isEmpty())
        val context = projectDecisionContext(decisions, "Gradle")
        assertTrue(context.length < 850)
        assertFalse(context.contains("Python"))
    }
}
