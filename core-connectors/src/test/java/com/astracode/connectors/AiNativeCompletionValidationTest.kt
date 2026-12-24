package com.astracode.connectors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

class AiNativeCompletionValidationTest{
    private fun stream(provider:AiProvider,vararg events:String)=AiStreamAccumulator(provider).also{acc->
        events.forEach{acc.accept(it)}
    }
    private val openAiStart="""{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_workspace_file","arguments":""}}"""
    private val openAiDelta="""{"type":"response.function_call_arguments.delta","output_index":0,"item_id":"item-1","delta":"{\"path\":\"Demo.kt\"}"}"""
    private val openAiDone="""{"type":"response.output_item.done","output_index":0,"item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_workspace_file","arguments":"{\"path\":\"Demo.kt\"}"}}"""
    private val openAiComplete="""{"type":"response.completed","response":{"status":"completed","output":[{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_workspace_file","arguments":"{\"path\":\"Demo.kt\"}"}]}}"""
    private val geminiStart="""{"event_type":"step.start","index":0,"step":{"type":"function_call","id":"call-1","name":"list_workspace_files","arguments":{}}}"""
    private val geminiStop="""{"event_type":"step.stop","index":0}"""
    private val geminiRequires="""{"event_type":"interaction.completed","interaction":{"status":"requires_action","id":"fixture-interaction"}}"""
    private val anthropicStart="""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tool-1","name":"list_workspace_files","input":{}}}"""
    private val anthropicBlockStop="""{"type":"content_block_stop","index":0}"""
    private val anthropicToolReason="""{"type":"message_delta","delta":{"stop_reason":"tool_use"}}"""
    private val anthropicStop="""{"type":"message_stop"}"""

    @Test fun actualCompletedNativeToolCallsRequireExactIdentityObjectAndBlockStop(){
        val responses=stream(AiProvider.OPENAI,openAiStart,openAiDelta,openAiDone,openAiComplete).completedResult()
        assertEquals("call-1",responses.toolCalls.single().id)
        assertEquals("Demo.kt",responses.toolCalls.single().arguments.getString("path"))
        val gemini=stream(AiProvider.GOOGLE_GEMINI,geminiStart,geminiStop,geminiRequires).completedResult()
        assertEquals("fixture-interaction",gemini.interactionId)
        assertEquals(0,gemini.toolCalls.single().arguments.length())
        val anthropic=stream(AiProvider.ANTHROPIC,anthropicStart,anthropicBlockStop,anthropicToolReason,anthropicStop).completedResult()
        assertEquals("tool-1",anthropic.toolCalls.single().id)
        assertEquals(0,anthropic.toolCalls.single().arguments.length())
    }

    @Test fun unfinishedNativeToolCallsCannotEscapeTransportEvenWithValidPartialJson(){
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.OPENAI,openAiStart,openAiDelta,openAiComplete).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.OPENAI,openAiStart,openAiDelta.replace("item-1","item-foreign"),openAiDone,openAiComplete)
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.OPENAI,openAiStart,openAiDelta,openAiDone.replace("Demo.kt","Other.kt"),openAiComplete)
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.OPENAI,openAiStart,openAiDelta,openAiDone,openAiComplete.replace("Demo.kt","Other.kt")).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.GOOGLE_GEMINI,geminiStart,geminiRequires).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.GOOGLE_GEMINI,geminiStart,geminiStop,geminiRequires.replace("requires_action","completed")).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.GOOGLE_GEMINI,geminiRequires).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.ANTHROPIC,anthropicStart,anthropicToolReason,anthropicStop).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.ANTHROPIC,anthropicStart,anthropicBlockStop,anthropicToolReason.replace("tool_use","end_turn"),anthropicStop).completedResult()
        }
    }

    @Test fun nativeTerminalCannotBeReplacedByChatSentinelOrContradictoryStatus(){
        val partialAnthropic=arrayOf(
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"Partial"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""
        )
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.ANTHROPIC,*partialAnthropic).completedResult()
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.ANTHROPIC,*partialAnthropic,"[DONE]").completedResult()
        }
        assertEquals("Partial",stream(AiProvider.ANTHROPIC,*partialAnthropic,anthropicStop).completedResult().text)
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.ANTHROPIC,*partialAnthropic,anthropicToolReason,anthropicStop)
        }
        for((event,status) in listOf("response.completed" to "incomplete","response.incomplete" to "completed","response.failed" to "completed")){
            val acc=AiStreamAccumulator(AiProvider.OPENAI)
            val terminal=JSONObject().put("type",event).put("response",JSONObject().put("status",status).put("usage",JSONObject().put("input_tokens",3)))
            assertFailsWith<AiProviderProtocolException>{acc.accept(terminal.toString())}
            assertEquals(3L,acc.observedUsage()?.inputTokens)
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.OPENAI,"""{"type":"response.completed","response":{}}""")
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.GOOGLE_GEMINI,"""{"event_type":"interaction.completed","interaction":{"id":"fixture"}}""")
        }
        assertFailsWith<AiProviderProtocolException>{
            stream(AiProvider.GOOGLE_GEMINI,"""{"event_type":"step.delta","delta":{"type":"text","text":"Partial"}}""","[DONE]").completedResult()
        }
    }

    @Test fun knownChatEofCompatibilityAndRepeatedUsageFinishArePreserved(){
        val text="""{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}"""
        val repeated="""{"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":4,"completion_tokens":1}}"""
        val result=stream(AiProvider.OPENROUTER,text,repeated).completedResult()
        assertEquals("OK",result.text);assertEquals(5L,result.usage?.totalTokens)
        val call="""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"list_workspace_files","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}"""
        val completeCall=stream(AiProvider.OPENAI_COMPATIBLE,call).completedResult()
        assertEquals("list_workspace_files",completeCall.toolCalls.single().name)
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENROUTER,text,repeated.replace("\"stop\"","\"tool_calls\""))}
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENROUTER,text,repeated.replace("\"delta\":{}","\"delta\":{\"content\":\"extra\"}"))}
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENROUTER,text.replace("\"stop\"","\"unexpected\""))}
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENROUTER,text.replace("\"stop\"","\"tool_calls\"")).completedResult()}
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENROUTER,call.replace("\"tool_calls\"}","\"stop\"}")).completedResult()}
        for(reason in listOf("error","length","content_filter","model_length","insufficient_system_resource","aborted","function_call")){
            assertFailsWith<AiProviderRequestException>{stream(AiProvider.DEEPSEEK,text.replace("\"stop\"","\""+reason+"\"")).completedResult()}
        }
    }

    @Test fun genericErrorTypeAndNumericCodePreserveUsageAndNeverAuthorizeReplay(){
        val anthropic=AiStreamAccumulator(AiProvider.ANTHROPIC)
        val overloaded=assertFailsWith<AiProviderRequestException>{
            anthropic.accept("""{"type":"error","error":{"type":"overloaded_error","message":"Synthetic"},"usage":{"input_tokens":4,"output_tokens":1}}""")
        }
        assertEquals(529,overloaded.statusCode);assertTrue(overloaded.retryable)
        assertFalse(overloaded.initialHttpFailure);assertFalse(providerOutageFallbackAllowed(overloaded))
        assertEquals(5L,anthropic.observedUsage()?.totalTokens)
        val quota=assertFailsWith<AiProviderRequestException>{
            stream(AiProvider.OPENROUTER,"""{"error":{"code":429,"type":"insufficient_quota","message":"Synthetic"}}""")
        }
        assertEquals(429,quota.statusCode);assertFalse(quota.retryable)
        assertFalse(sameProviderRetryAllowed(quota))
        val auth=assertFailsWith<AiProviderRequestException>{
            stream(AiProvider.ANTHROPIC,"""{"type":"error","error":{"type":"authentication_error","message":"Synthetic"}}""")
        }
        assertEquals(401,auth.statusCode);assertFalse(auth.retryable)
    }

    @Test fun strictToolObjectRejectsDuplicateKeysPermissiveSyntaxTrailingAndDeepInputs(){
        assertEquals("A.kt",strictProviderToolArguments("""{"path":"A.kt","nested":{"n":-1.25e2,"okay":true},"items":[null,false]}""").getString("path"))
        for(raw in listOf(
            "{path:'A.kt'}","{\"path\":\"A.kt\",}","{\"path\":\"A.kt\",\"path\":\"B.kt\"}",
            "{\"path\":\"A.kt\",\"\\u0070ath\":\"B.kt\"}","{} {}","[]","{\"n\":01}","{\"n\":1e}",
            "{\"v\":\"\\x00\"}","{\"v\":\"\\uD800\"}",
            "{\"deep\":"+"[".repeat(40)+"0"+"]".repeat(40)+"}"
        ))assertFailsWith<AiProviderProtocolException>(raw.take(60)){strictProviderToolArguments(raw)}
        val missingArgs="""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","function":{"name":"list_workspace_files","arguments":""}}]},"finish_reason":"tool_calls"}]}"""
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENAI_COMPATIBLE,missingArgs).completedResult()}
        val duplicate=JSONObject().put("choices",org.json.JSONArray().put(JSONObject()
            .put("finish_reason","tool_calls").put("delta",JSONObject().put("tool_calls",org.json.JSONArray().put(JSONObject()
                .put("id","call-1").put("function",JSONObject().put("name","read_workspace_file")
                    .put("arguments","{\"path\":\"A.kt\",\"path\":\"B.kt\"}")))))))
        assertFailsWith<AiProviderProtocolException>{stream(AiProvider.OPENAI_COMPATIBLE,duplicate.toString()).completedResult()}
    }
}
