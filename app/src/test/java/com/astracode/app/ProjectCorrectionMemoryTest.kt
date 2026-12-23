package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectCorrectionMemoryTest {
    @Test fun retrievesOnlyExplicitMatchingTopicCorrectionsNotUnrelatedHistory() {
        val entries=listOf(ProjectCorrection("a","Gradle Kotlin","Keep the wrapper version pinned.",1L),
            ProjectCorrection("b","Database schema","Keep migration forward-only.",2L))
        val context=projectCorrectionContext(entries,"Fix Gradle wrapper")
        assertTrue(context.contains("Keep the wrapper version pinned"))
        assertFalse(context.contains("Database schema"))
        assertEquals("",projectCorrectionContext(entries,"Tell me a joke"))
        assertTrue(context.contains("current request takes precedence"))
        assertNotEquals(correctionShareKey("one"),correctionShareKey("two"))
    }
}
