package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectIntegrityBaselineTest {
    @Test fun watchRequiresExplicitEnableIdleAndElapsedInterval() {
        assertFalse(integrityWatchDue(false,true,0L,100_000L))
        assertFalse(integrityWatchDue(true,false,0L,100_000L))
        assertFalse(integrityWatchDue(true,true,100_000L,159_999L))
        assertTrue(integrityWatchDue(true,true,100_000L,160_000L))
        assertTrue(integrityWatchDue(true,true,0L,100_000L))
    }
    @Test fun distinguishesChangesMissingUnreadableAndUnchangedWithoutRetainingSource() {
        val paths = integrityPaths("app/A.kt\napp/B.kt\napp/C.kt\napp/D.kt")
        val baseline = makeIntegrityBaseline(paths) { "original source" }
        assertEquals(4,baseline.size)
        assertFalse(baseline.values.any { it.contains("original") })
        val result = compareIntegrityBaseline(baseline) {
            when (it) {
                "app/A.kt" -> "original source"
                "app/B.kt" -> "changed"
                "app/C.kt" -> null
                else -> error("cannot inspect")
            }
        }
        assertEquals(listOf(IntegrityFinding.Unchanged,IntegrityFinding.Changed,IntegrityFinding.Missing,IntegrityFinding.Unreadable),result.values.toList())
    }
    @Test fun rejectsUnsafePathsMissingFilesAndCredentialSources() {
        assertTrue(runCatching { integrityPaths("../Source.kt") }.isFailure)
        assertTrue(runCatching { integrityPaths("release.keystore") }.isFailure)
        assertTrue(runCatching { makeIntegrityBaseline(listOf("Source.kt")) { null } }.isFailure)
        val fake = "sk-" + "A".repeat(25)
        assertTrue(runCatching { makeIntegrityBaseline(listOf("Source.kt")) { fake } }.isFailure)
    }
}
