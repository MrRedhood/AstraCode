package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CompactChatWireTest {
    @Test fun emptyHistoryAddsNoUserPromptLabelsAndSafetyBoundaryIsShort(){
        val task="Build a small app."
        assertEquals(task,compactChatRequestText("",task))
        assertTrue(COMPACT_CHAT_SYSTEM.contains("untrusted data"))
        assertTrue(COMPACT_CHAT_SYSTEM.contains("Never request secrets"))
        assertTrue(COMPACT_CHAT_SYSTEM.toByteArray(Charsets.UTF_8).size<220)
        val previous="[user #9] Keep the current app."
        val text=compactChatRequestText(previous,task)
        assertTrue(text.contains(previous));assertTrue(text.endsWith(task))
        assertTrue(text.toByteArray(Charsets.UTF_8).size<previous.length+task.length+64)
        // The exact instructions and user payload used by WorkspaceAiAssistant
        // are framed as OpenAI's JSON fields, with no extra conversation when empty.
        val json=JSONObject().put("instructions",COMPACT_CHAT_SYSTEM)
            .put("input",JSONArray().put(JSONObject().put("role","user").put("content",
                JSONArray().put(JSONObject().put("type","input_text").put("text",compactChatRequestText("",task))))))
        assertEquals(task,json.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text"))
        println("Compact chat system + input JSON fixture bytes: "+json.toString().toByteArray(Charsets.UTF_8).size)
    }
}
