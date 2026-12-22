package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ConsensusReviewTest {
    @Test fun providerReceiptRedactsAndRepresentsEverySuccessfulWorker() {
        val roles = (1..4).map { "Worker $it" to "First $it " + "x".repeat(6000) + " Last $it" }
        val excerpt = comparisonReviewExcerpt("Header: Bearer abcdefghijklmnopqrstuvwxyz",roles)
        assertTrue(excerpt.contains("[REDACTED]"))
        assertFalse(excerpt.contains("abcdefghijklmnopqrstuvwxyz"))
        assertTrue(excerpt.length < 12_300)
        roles.indices.forEach { index ->
            val n = index+1
            assertTrue(excerpt.contains("Worker $n"))
            assertTrue(excerpt.contains("First $n"))
            assertTrue(excerpt.contains("Last $n"))
        }
    }

    @Test fun rejectingSingleReplyPreventsFalseConsensus() {
        assertTrue(runCatching { comparisonReviewExcerpt("Question",listOf("One" to "Only reply")) }.isFailure)
    }
}
