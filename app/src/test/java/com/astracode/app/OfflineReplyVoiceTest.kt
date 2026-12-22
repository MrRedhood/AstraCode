package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OfflineReplyVoiceTest {
    @Test fun leavesCodeAndDestinationLinksOutOfReadAloud() {
        val fence = "```"
        assertEquals("Ready Code omitted. Read Docs.", speechReplyText(
            "Ready\n${fence}shell\nsensitive code\n${fence}\nRead [Docs](https://example.test/path)."
        ))
    }

    @Test fun boundedSpeechNeverEndsInHalfOfAnEmoji() {
        val value = speechReplyText("a".repeat(OFFLINE_REPLY_VOICE_LIMIT - 1) + "🙂extra")
        assertEquals(OFFLINE_REPLY_VOICE_LIMIT - 1, value.length)
        assertFalse(value.last().isHighSurrogate())
    }
}
