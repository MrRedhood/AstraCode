package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectAiRulesTest {
    @Test fun typedRulesShareOnlyWhenOptedInAndProtectExactPathsOrSubtrees() {
        val rules=ProjectAiRules("Keep modules layered","Prefer Kotlin","Run unit tests",listOf("app/build.gradle.kts","app/src/secure/"),false)
        assertEquals("",rules.context())
        assertTrue(rules.blocks("app/build.gradle.kts"))
        assertTrue(rules.blocks("app/src/secure/Logic.kt"))
        assertFalse(rules.blocks("app/src/secureOther/Logic.kt"))
        assertTrue(runCatching { rules.checkMutation(listOf("safe.kt","app/src/secure/Secret.kt")) }.isFailure)
        val shared=rules.copy(share=true)
        assertTrue(shared.context().contains("Architecture: Keep modules layered"))
        assertTrue(shared.context().contains("Coding: Prefer Kotlin"))
        assertTrue(shared.context().contains("Testing: Run unit tests"))
        assertFalse(shared.context().contains("app/src/secure"))
        assertEquals(shared,ProjectAiRules.restore(shared.record()))
    }
    @Test fun rejectsEscapeAndCredentialRules() {
        assertTrue(runCatching { ProjectAiRules(protectedPaths=listOf("../outside")) }.isFailure)
        assertTrue(runCatching { ProjectAiRules(coding="sk-"+"A".repeat(25)) }.isFailure)
    }
}
