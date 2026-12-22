package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class VoiceMissionDraftTest {
    @Test fun onlyCleanBoundedTranscriptBecomesAReviewedGoal() {
        assertEquals("Build a timer",voiceMissionDraft(" Build a timer\r "))
        assertNull(voiceMissionDraft(" "))
        assertNull(voiceMissionDraft("x".repeat(3501)))
        assertNull(voiceMissionDraft("Set Bearer abcdefghijklmnopqrstuvwxyz as the credential"))
    }
}
