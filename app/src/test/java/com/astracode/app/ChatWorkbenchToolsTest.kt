package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.MessageActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChatWorkbenchToolsTest {
    @Test fun theDraftScopeMatchesTheStrictLiteralEligibility() {
        assertEquals(ChatDraftScope.Literal,chatDraftScope("Hello!",0,false,false,false))
        assertEquals(ChatDraftScope.Development,chatDraftScope("Hello! fix Main.kt",0,false,false,false))
        assertEquals(ChatDraftScope.Development,chatDraftScope("Hello!",1,false,false,false))
        assertEquals(ChatDraftScope.Plan,chatDraftScope("Hello!",0,true,false,false))
        assertEquals(ChatDraftScope.Team,chatDraftScope("Hello!",0,false,true,false))
        assertEquals(ChatDraftScope.Cli,chatDraftScope("Hello!",0,false,false,true))
        assertEquals(ChatDraftScope.LocalCommand,chatDraftScope("/models",0,false,false,false))
        assertEquals(ChatDraftScope.Empty,chatDraftScope("",0,false,false,false))
    }

    @Test fun latestFollowUpAvoidsDuplicateExcerptAndOlderReferenceIsBounded() {
        val content="large source data ".repeat(400)
        val latest=buildChatFollowUp("Existing draft",content,true,ChatFollowUp.Debug)!!
        assertTrue(latest.startsWith("Existing draft"))
        assertTrue(latest.contains("immediately previous assistant reply"))
        assertFalse(latest.contains("large source data"))
        val older=buildChatFollowUp("",content,false,ChatFollowUp.Review)!!
        assertTrue(older.contains("Selected older reply excerpt"))
        assertTrue(older.contains("[Excerpt shortened"))
        assertTrue(older.length<4_500)
        assertNull(buildChatFollowUp("x".repeat(30_000),"reply",true,ChatFollowUp.Tests))
    }

    @Test fun commandReceiptNeverInfersExitFromOrdinaryOutputAndDraftIsBounded(){
        assertEquals(7,chatCommandExit("Exit 7\ncompiler rejected"))
        assertEquals(0,chatCommandExit("Exit 0\n"))
        assertNull(chatCommandExit("Some text: Exit 0\n"))
        val next=buildCommandInvestigationDraft("Keep my draft","Exit 1\n"+"actual failure ".repeat(400))!!
        assertTrue(next.startsWith("Keep my draft"))
        assertTrue(next.contains("Exit 1"))
        assertTrue(next.contains("Output excerpt shortened"))
        assertTrue(next.length<4_500)
    }

    @Test fun pagingPreservesAllOriginalCodeAndDiffCountersExcludeHeaders() {
        val source="1234567890😀beta\n"+"x".repeat(41)+"\nend"
        val ranges=chatTextPages(source,11)
        assertEquals(source,ranges.joinToString(""){chatPageText(source,it)})
        ranges.forEach{range->
            val part=chatPageText(source,range)
            assertFalse(part.firstOrNull()?.isLowSurrogate()==true)
            assertFalse(part.lastOrNull()?.isHighSurrogate()==true)
        }
        val stats=chatCodeStats("--- a/Main.kt\n+++ b/Main.kt\n@@ -1 +1 @@\n-old\n+new\n context",true)
        assertEquals(ChatCodeStats(6,1,1),stats)
        assertEquals("",chatPageText("",chatTextPages("").single()))
    }

    @Test fun localLookupFindsLateVisibleMatchesAndRealFailedActionsOnly()=runBlocking {
        fun message(id:Long,role:AiConversationRole,body:String,events:List<MessageActivity> = emptyList())=
            AiConversationMessage(id,"thread",role,body,"openai","fixture",0,null,null,events)
        val messages=listOf(
            message(1,AiConversationRole.USER,"query from user"),
            message(2,AiConversationRole.ASSISTANT,"long reply ".repeat(1000)+"LATE_NEEDLE"),
            message(3,AiConversationRole.ASSISTANT,"Visible\nASTRA_TOOL {\"path\":\"hiddenNeedle\"}"),
            message(4,AiConversationRole.ASSISTANT,"No fake failure",listOf(MessageActivity(ActivityKind.READ,"a.kt"))),
            message(5,AiConversationRole.ASSISTANT,"Actual failure",listOf(MessageActivity(ActivityKind.COMMAND,"compile failed",succeeded=false))))
        val late=lookupChatMessages(messages,"late_needle",false,ChatLookupRole.Assistant)
        assertEquals(1,late.matches)
        assertEquals(2L,late.hits.single().messageId)
        assertTrue(late.hits.single().preview.contains("LATE_NEEDLE"))
        assertEquals(0,lookupChatMessages(messages,"hiddenNeedle",false).matches)
        assertEquals(0,lookupChatMessages(messages,"query",false,ChatLookupRole.Assistant).matches)
        val failure=lookupChatMessages(messages,"compile",true,attentionOnly=true)
        assertEquals(5L,failure.hits.single().messageId)
        assertEquals(1,failure.hits.single().attentionCount)
    }
}
