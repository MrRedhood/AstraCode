package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineReplyVoiceTest {
    @Test fun automaticReplyVoiceRequiresActiveVisibleBoundConversation() {
        assertTrue(shouldReadVoiceConversation(true,true,"a","a",false))
        assertFalse(shouldReadVoiceConversation(false,true,"a","a",false))
        assertFalse(shouldReadVoiceConversation(true,false,"a","a",false))
        assertFalse(shouldReadVoiceConversation(true,true,"a","b",false))
        assertFalse(shouldReadVoiceConversation(true,true,null,null,false))
        assertFalse(shouldReadVoiceConversation(true,true,"a","a",true))
    }
    @Test fun speechResultCannotFollowAWorkspaceThreadOrNewDraftGeneration() {
        val target = ChatVoiceTarget("project","thread",3)
        assertTrue(target.matches("project","thread",3,true))
        assertFalse(target.matches("other","thread",3,true))
        assertFalse(target.matches("project","another",3,true))
        assertFalse(target.matches("project","thread",4,true))
        assertFalse(target.matches("project","thread",3,false))
        assertFalse(ChatVoiceTarget("project",null,3).matches("project",null,4,true))
        assertEquals("typed dictated",mergeVoiceDraft("typed","dictated"))
        assertNull(mergeVoiceDraft("x".repeat(30_000),"additional"))
    }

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
