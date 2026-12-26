package com.astracode.app

import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import org.junit.Assert.*
import org.junit.Test

class ChatReplySlotsTest {
    private fun reply(id:Long,text:String="Same words")=AiConversationMessage(
        id,"thread",AiConversationRole.ASSISTANT,text,"openai","fixture",0L,null,null
    )

    @Test fun durableReplyAndInterruptedReceiptTakeOverTheSameLiveListSlot(){
        val first=ChatReplySlots().begin("turn-one")
        assertEquals("turn-one",first.activeKey)
        val saved=first.finish(4)
        assertNull(saved.activeKey)
        assertEquals("turn-one",saved.keyFor(4))
        assertEquals(3L,saved.keyFor(3))
        val another=saved.begin("turn-two")
        val interruption=another.finish(6)
        assertNull(interruption.activeKey)
        assertEquals("turn-one",interruption.keyFor(4))
        assertEquals("turn-two",interruption.keyFor(6))
        assertEquals(interruption,interruption.stop())
        assertEquals(interruption,interruption.finish(6))
    }

    @Test fun sameDatabaseMessagePublishesOnceButEqualTextFromTwoTurnsRemains(){
        val first=reply(2)
        val second=reply(4)
        val one=publishChatMessage(emptyList(),first)
        assertEquals(listOf(first),publishChatMessage(one,first))
        assertEquals(listOf(first.copy(content="Updated"),second),
            publishChatMessage(publishChatMessage(one,second),first.copy(content="Updated")))
        assertEquals(listOf(first,second),publishChatMessage(one,second))
    }
}
