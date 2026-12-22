package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComparisonReviewTest {
    @Test fun listsOnlyCompleteDiffFencesWithoutTreatingTestClaimsAsEvidence() {
        val fence = "```"
        val reply = reviewedComparisonReply("Coder", "Tests all passed\n${fence}diff\n-old\n+new\n${fence}\n" +
            "${fence}patch\nnever closed")
        assertEquals(listOf("-old\n+new"), reply.patches)
        assertTrue(reply.response.contains("Tests all passed"))
    }

    @Test fun clipsLongModelResponsesWithAnExplicitFlag() {
        val reply = reviewedComparisonReply("Coder", "x".repeat(19_999))
        assertTrue(reply.responseClipped)
        assertTrue(reply.response.length <= 18_000)
    }
}
