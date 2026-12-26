package com.astracode.app

import com.astracode.connectors.AiConversationMessage

/**
 * One logical lazy-list reply item from preparation through durable publication.
 * Keys belong to local turn identity, never to response text: two explicit turns
 * with the same answer remain separate. Reset aliases when reopening a transcript.
 */
internal data class ChatReplySlots(
    val activeKey:String?=null,
    private val savedKeys:Map<Long,String> = emptyMap(),
) {
    fun begin(key:String):ChatReplySlots {
        require(activeKey==null && key !in savedKeys.values)
        return copy(activeKey=key)
    }

    fun finish(messageId:Long):ChatReplySlots =
        activeKey?.let { copy(activeKey=null,savedKeys=savedKeys+(messageId to it)) } ?: this

    fun stop():ChatReplySlots = if(activeKey==null)this else copy(activeKey=null)

    fun keyFor(messageId:Long):Any = savedKeys[messageId] ?: messageId
}

/** Idempotent by database ID only; do not compare message bodies or erase legitimate repeats. */
internal fun publishChatMessage(messages:List<AiConversationMessage>,saved:AiConversationMessage):List<AiConversationMessage> {
    if(messages.none{it.id==saved.id})return messages+saved
    return messages.map{if(it.id==saved.id)saved else it}.distinctBy{it.id}
}
