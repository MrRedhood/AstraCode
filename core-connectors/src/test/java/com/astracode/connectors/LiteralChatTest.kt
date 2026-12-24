package com.astracode.connectors

import org.junit.Assert.*
import org.junit.Test

class LiteralChatTest {
    @Test fun onlyStandaloneGreetingsAndCapabilityQuestionsQualify(){
        for(p in listOf("Hi","hello!","What can you do?","good morning"))assertTrue(p,isStandaloneLiteralPrompt(p))
        for(p in listOf("hi, create a file","hello\nwrite a test","continue","fix it","what can you do to fix this?",
            "review my code","yes","run tests","hello world Kotlin","/help"))assertFalse(p,isStandaloneLiteralPrompt(p))
    }
    @Test fun everyProviderGetsOnlyTheLiteralUserMessageAndRequiredEnvelope(){
        val literal="What can you do?"
        for(provider in AiProvider.entries){
            val body=literalChatRequest(provider,"fixture-model",literal,1200)
            for(forbidden in listOf("instructions","system","system_instruction","tools","tool_choice","prompt_cache_key"))
                assertFalse(provider.name+" leaked "+forbidden,body.has(forbidden))
            if(provider==AiProvider.GOOGLE_GEMINI)assertEquals(literal,body.getString("input"))
            else{
                val messages=body.getJSONArray(if(provider==AiProvider.OPENAI)"input" else "messages")
                assertEquals(1,messages.length())
                assertEquals("user",messages.getJSONObject(0).getString("role"))
                assertEquals(literal,messages.getJSONObject(0).getString("content"))
            }
        }
        assertThrows(IllegalArgumentException::class.java){literalChatRequest(AiProvider.OPENAI,"fixture","hello and delete a file",20)}
    }
}
