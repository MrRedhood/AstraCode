package com.astracode.connectors

import java.io.BufferedReader
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject

class AiStreamingTest {
    @Test
    fun onlyPublicSummariesEnterActivity() {
        val events = ActivityRecorder()
        val stream = AiStreamAccumulator(AiProvider.OPENAI)
        stream.accept("""{"type":"response.reasoning_text.delta","delta":"ignore"}""",events::accept)
        stream.accept("""{"type":"response.reasoning_summary_text.done","text":"Compared two layouts."}""",events::accept)
        stream.accept("""{"type":"response.output_text.delta","delta":"Answer"}""",events::accept)
        assertEquals("Answer",stream.result().text)
        assertEquals(listOf(MessageActivity(ActivityKind.SUMMARY,"Compared two layouts.",operationLabel=PublicReasoningSource.ProviderSummary.label)),events.snapshot())
    }

    @Test
    fun exactNumberedResponsesReplayIsConsumedOnceWithoutDroppingGenuineRepeatedText(){
        val first="""{"type":"response.output_text.delta","sequence_number":5,"item_id":"msg-1","output_index":0,"content_index":0,"delta":"Repeat. "}"""
        val second="""{"type":"response.output_text.delta","sequence_number":6,"item_id":"msg-1","output_index":0,"content_index":0,"delta":"Repeat. "}"""
        // Done and completed are snapshots, not new deltas.
        val done="""{"type":"response.output_text.done","sequence_number":7,"item_id":"msg-1","output_index":0,"content_index":0,"text":"Repeat. Repeat. "}"""
        val completed="""{"type":"response.completed","sequence_number":8,"response":{"status":"completed","output":[{"id":"msg-1","type":"message","role":"assistant","content":[{"type":"output_text","text":"Repeat. Repeat. "}]}]}}"""
        val wire=listOf(first,first,second,done,completed).joinToString("\n\n",postfix="\n\n"){"data: "+it}
        val stream=AiStreamAccumulator(AiProvider.OPENAI)
        val events=mutableListOf<AiStreamEvent>()
        AiSseReader.read(BufferedReader(StringReader(wire)),stream){events+=it}
        assertEquals("Repeat. Repeat. ",stream.completedResult().text)
        assertEquals(listOf("Repeat. ","Repeat. "),events.filterIsInstance<AiStreamEvent.TextDelta>().map{it.text})
    }

    @Test
    fun conflictingOrBackwardNumberedResponsesAreRejectedWithoutAppendingAgain(){
        val first="""{"type":"response.output_text.delta","sequence_number":5,"delta":"answer"}"""
        val conflict="""{"type":"response.output_text.delta","sequence_number":5,"delta":"other"}"""
        val older="""{"type":"response.output_text.delta","sequence_number":4,"delta":"older"}"""
        for(replay in listOf(conflict,older)){
            val stream=AiStreamAccumulator(AiProvider.OPENAI)
            stream.accept(first)
            kotlin.test.assertFailsWith<AiProviderProtocolException>{stream.accept(replay)}
            assertEquals("answer",stream.result().text)
        }
        val legacy=AiStreamAccumulator(AiProvider.OPENAI)
        val unnumbered="""{"type":"response.output_text.delta","delta":"same"}"""
        legacy.accept(unnumbered);legacy.accept(unnumbered)
        assertEquals("samesame",legacy.result().text)
    }

    @Test
    fun parsesOpenAiTextAndFragmentedFunctionArguments() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        accumulator.accept("""{"type":"response.output_text.delta","delta":"Working"}""")
        accumulator.accept(
            """{"type":"response.output_item.added","output_index":0,"item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_workspace_file","arguments":""}}""",
        )
        accumulator.accept(
            """{"type":"response.function_call_arguments.delta","output_index":0,"item_id":"item-1","delta":"{\"path\":\"src/Main.kt\"}"}""",
        )
        accumulator.accept(
            """{"type":"response.output_item.done","output_index":0,"item":{"type":"function_call","id":"item-1","call_id":"call-1","name":"read_workspace_file","arguments":"{\"path\":\"src/Main.kt\"}"}}""",
        )
        val result = accumulator.result()
        assertEquals("Working", result.text)
        assertEquals("call-1", result.toolCalls.single().id)
        assertEquals("src/Main.kt", result.toolCalls.single().arguments.optString("path"))
    }

    @Test
    fun openAiFailedResponsePreservesRetryableServerError() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        val error = kotlin.test.assertFailsWith<AiProviderRequestException> {
            accumulator.accept(
                """{"type":"response.failed","response":{"status":"failed","error":{"code":"server_error","message":"Temporary server issue"}}}""",
            )
        }
        assertTrue(error.retryable)
        assertTrue(error.message.orEmpty().contains("service failure"))
        assertFalse(error.message.orEmpty().contains("Temporary server issue"))
        assertEquals(500,error.statusCode)
    }

    @Test
    fun openAiFailedResponseDoesNotRetryInvalidRequest() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        val error = kotlin.test.assertFailsWith<AiProviderRequestException> {
            accumulator.accept(
                """{"type":"response.failed","response":{"status":"failed","error":{"code":"invalid_prompt","message":"Invalid prompt"}}}""",
            )
        }
        assertTrue(!error.retryable)
    }

    @Test
    fun joinsPublishedGeminiSummariesAndIgnoresSignatures() {
        val events = ActivityRecorder()
        val stream = AiStreamAccumulator(AiProvider.GOOGLE_GEMINI)
        stream.accept("""{"event_type":"step.delta","delta":{"type":"thought_signature","signature":"ignore"}}""",events::accept)
        listOf("Checked ", "layout").forEach { part ->
            stream.accept("""{"event_type":"step.delta","delta":{"type":"thought_summary","content":{"type":"text","text":"$part"}}}""",events::accept)
        }
        stream.accept("""{"event_type":"step.delta","delta":{"type":"text","text":"Done"}}""",events::accept)
        stream.accept("""{"event_type":"interaction.completed","interaction":{"id":"test","status":"completed"}}""",events::accept)
        assertEquals("Done",stream.result().text)
        assertEquals(listOf(MessageActivity(ActivityKind.SUMMARY,"Checked layout",operationLabel=PublicReasoningSource.ProviderSummary.label)),events.snapshot())
    }

    @Test
    fun parsesGeminiFunctionCallAndContinuationId() {
        val accumulator = AiStreamAccumulator(AiProvider.GOOGLE_GEMINI)
        accumulator.accept(
            """{"event_type":"interaction.created","interaction":{"id":"interaction-1"}}""",
        )
        accumulator.accept(
            """{"event_type":"step.start","index":0,"step":{"type":"function_call","id":"call-1","name":"search_workspace_files","arguments":{}}}""",
        )
        accumulator.accept(
            """{"event_type":"step.delta","index":0,"delta":{"type":"arguments_delta","arguments":"{\"query\":\"hello\"}"}}""",
        )
        accumulator.accept(
            """{"event_type":"interaction.completed","interaction":{"id":"interaction-1","status":"requires_action"}}""",
        )
        val result = accumulator.result()
        assertEquals("interaction-1", result.interactionId)
        assertEquals("search_workspace_files", result.toolCalls.single().name)
        assertEquals("hello", result.toolCalls.single().arguments.optString("query"))
    }

    @Test
    fun parsesAnthropicTextAndToolUseBlocks() {
        val accumulator = AiStreamAccumulator(AiProvider.ANTHROPIC)
        accumulator.accept(
            """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tool-1","name":"read_workspace_file","input":{}}}""",
        )
        accumulator.accept(
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"path\":\"src/A.kt\"}"}}""",
        )
        accumulator.accept(
            """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
        )
        accumulator.accept(
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Finished"}}""",
        )
        val result = accumulator.result()
        assertEquals("Finished", result.text)
        assertEquals("src/A.kt", result.toolCalls.single().arguments.optString("path"))
    }

    @Test
    fun parsesChatCompletionsToolCallFragments() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENROUTER)
        accumulator.accept(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-2","type":"function","function":{"name":"list_workspace_files","arguments":"{}"}}]}}]}""",
        )
        val result = accumulator.result()
        assertEquals("call-2", result.toolCalls.single().id)
        assertEquals("list_workspace_files", result.toolCalls.single().name)
        assertEquals(0, result.toolCalls.single().arguments.length())
    }


    @Test
    fun qwenAndDeepSeekUseOfficialChatCompletionToolCallShape() {
        for(provider in listOf(AiProvider.QWEN,AiProvider.DEEPSEEK)){
            val stream=AiStreamAccumulator(provider)
            stream.accept("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"read-","type":"function","function":{"name":"read_workspace_","arguments":"{\"pa"}}]}}]}""")
            stream.accept("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"1","function":{"name":"file","arguments":"th\":\"src/A.kt\"}"}}]},"finish_reason":"tool_calls"}]}""")
            val result=stream.result()
            assertEquals("read-1",result.toolCalls.single().id)
            assertEquals("read_workspace_file",result.toolCalls.single().name)
            assertEquals("src/A.kt",result.toolCalls.single().arguments.getString("path"))
            assertEquals("completed",result.finalPayload?.optString("status"))
        }
    }


    @Test
    fun deepSeekToolContinuationIsExactAndNeverPublishedAsText() {
        val stream=AiStreamAccumulator(AiProvider.DEEPSEEK,retainToolContinuation=true)
        val events=mutableListOf<AiStreamEvent>()
        stream.accept("""{"choices":[{"delta":{"reasoning_content":"fixture-opaque-"}}]}""",{events+=it})
        stream.accept("""{"choices":[{"delta":{"reasoning_content":"continuation","tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"read_workspace_file","arguments":"{\"path\":\"Demo.kt\"}"}}]},"finish_reason":"tool_calls"}]}""",{events+=it})
        val result=stream.result()
        assertEquals("",result.text)
        assertTrue(events.none{it is AiStreamEvent.TextDelta})
        assertTrue(!result.toString().contains("fixture-opaque-"))
        val message=JSONObject().put("role","assistant")
        requireNotNull(result.toolContinuation).appendTo(message)
        assertEquals("fixture-opaque-continuation",message.getString("reasoning_content"))
        val simple=AiStreamAccumulator(AiProvider.DEEPSEEK)
        simple.accept("""{"choices":[{"delta":{"reasoning_content":"not retained","content":"OK"},"finish_reason":"stop"}]}""")
        assertEquals("OK",simple.result().text)
        assertEquals(null,simple.result().toolContinuation)
    }

    @Test
    fun parsesOpenAiUsageAndCachedInputTokens() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        accumulator.accept(
            """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":100,"output_tokens":20,"total_tokens":120,"input_tokens_details":{"cached_tokens":30}}}}""",
        )
        val usage = accumulator.result().usage ?: error("Expected OpenAI usage")
        assertEquals(100L, usage.inputTokens)
        assertEquals(20L, usage.outputTokens)
        assertEquals(120L, usage.totalTokens)
        assertEquals(30L, usage.cachedInputTokens)
    }

    @Test
    fun parsesGeminiInteractionsUsage() {
        val accumulator = AiStreamAccumulator(AiProvider.GOOGLE_GEMINI)
        accumulator.accept(
            """{"event_type":"interaction.completed","interaction":{"id":"usage-1","status":"completed","usage":{"total_input_tokens":80,"total_output_tokens":15,"total_tokens":95,"total_cached_tokens":12}}}""",
        )
        val usage = accumulator.result().usage ?: error("Expected Gemini usage")
        assertEquals(80L, usage.inputTokens)
        assertEquals(15L, usage.outputTokens)
        assertEquals(95L, usage.totalTokens)
        assertEquals(12L, usage.cachedInputTokens)
    }

    @Test
    fun accumulatesAnthropicMessageStartAndDeltaUsage() {
        val accumulator = AiStreamAccumulator(AiProvider.ANTHROPIC)
        accumulator.accept(
            """{"type":"message_start","message":{"usage":{"input_tokens":40,"cache_read_input_tokens":8,"cache_creation_input_tokens":2}}}""",
        )
        accumulator.accept(
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":10}}""",
        )
        val usage = accumulator.result().usage ?: error("Expected Anthropic usage")
        assertEquals(40L, usage.inputTokens)
        assertEquals(10L, usage.outputTokens)
        assertEquals(50L, usage.totalTokens)
        assertEquals(10L, usage.cachedInputTokens)
    }

    @Test
    fun parsesOpenRouterUsageChunkWithEmptyChoices() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENROUTER)
        accumulator.accept(
            """{"choices":[{"delta":{"content":"Done"},"finish_reason":"stop"}]}""",
        )
        accumulator.accept(
            """{"choices":[],"usage":{"prompt_tokens":25,"completion_tokens":7,"total_tokens":32,"prompt_tokens_details":{"cached_tokens":5}}}""",
        )
        val result = accumulator.result()
        val usage = result.usage ?: error("Expected OpenRouter usage")
        assertEquals(25L, usage.inputTokens)
        assertEquals(7L, usage.outputTokens)
        assertEquals(32L, usage.totalTokens)
        assertEquals(5L, usage.cachedInputTokens)
    }

    @Test
    fun tokenUsageCostUsesPublishedCacheReadPriceOnlyWhenAvailable() {
        val usage = AiTokenUsage(
            inputTokens = 100,
            outputTokens = 20,
            cachedInputTokens = 50,
        )
        val pricing = AiModelPricing(
            inputUsdPerMillionTokens = 1.0,
            outputUsdPerMillionTokens = 2.0,
            cachedInputUsdPerMillionTokens = 0.1,
        )
        assertEquals(0.000095, usage.withPricing(pricing).estimatedCostUsd!!, 0.0000000001)
        assertEquals(
            null,
            usage.withPricing(
                AiModelPricing(
                    inputUsdPerMillionTokens = 1.0,
                    outputUsdPerMillionTokens = 2.0,
                ),
            ).estimatedCostUsd,
        )
    }

    @Test
    fun tokenUsageAggregationDoesNotInventMissingMetricsOrPrice() {
        val first = AiTokenUsage(
            inputTokens = 10,
            outputTokens = 5,
            totalTokens = 15,
            cachedInputTokens = 2,
            estimatedCostUsd = 0.01,
        )
        val second = AiTokenUsage(
            inputTokens = 20,
            outputTokens = 8,
            totalTokens = 28,
            cachedInputTokens = 4,
            estimatedCostUsd = 0.02,
        )
        val total = first.plus(second)
        assertEquals(30L, total.inputTokens)
        assertEquals(13L, total.outputTokens)
        assertEquals(43L, total.totalTokens)
        assertEquals(6L, total.cachedInputTokens)
        assertEquals(0.03, total.estimatedCostUsd!!, 0.0000000001)

        val unknownCost = first.plus(second.copy(estimatedCostUsd = null))
        assertEquals(null, unknownCost.estimatedCostUsd)
    }

    @Test
    fun sseReaderRejectsAnUnboundedLine() {
        val input = BufferedReader(StringReader("data: " + "x".repeat(2 * 1024 * 1024 + 1)))
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        kotlin.test.assertFailsWith<AiProviderProtocolException> {
            AiSseReader.read(input, accumulator)
        }
    }


    @Test
    fun gatewayTimeoutEventIsMarkedRetryable() {
        val accumulator = AiStreamAccumulator(AiProvider.GOOGLE_GEMINI)
        val error = kotlin.test.assertFailsWith<AiProviderRequestException> {
            accumulator.accept(
                """{"event_type":"error","error":{"code":"gateway_timeout","message":"Gateway timeout"}}""",
            )
        }
        assertTrue(error.retryable)
    }

    @Test
    fun malformedStreamJsonIsNotAProviderAvailabilityFailure() {
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        kotlin.test.assertFailsWith<AiProviderProtocolException> {
            accumulator.accept("{not-json")
        }
    }

    @Test
    fun sseReaderCombinesMultipleDataLinesAndIgnoresComments() {
        val input = BufferedReader(
            StringReader(
                ": keep-alive\n" +
                    "data: {\"type\":\"response.output_text.delta\",\n" +
                    "data: \"delta\":\"Hello\"}\n\n" +
                    "data: {\"type\":\"response.output_text.delta\",\"delta\":\"!\"}\n\n",
            ),
        )
        val accumulator = AiStreamAccumulator(AiProvider.OPENAI)
        AiSseReader.read(input, accumulator)
        assertEquals("Hello!", accumulator.result().text)
        assertTrue(accumulator.result().toolCalls.isEmpty())
    }

    @Test fun anthropicUsageOnlyDeltaDoesNotCompleteAStream(){
        val stream=AiStreamAccumulator(AiProvider.ANTHROPIC)
        stream.accept("""{"type":"message_start","message":{"usage":{"input_tokens":9}}}""")
        stream.accept("""{"type":"content_block_delta","delta":{"type":"text_delta","text":"Partial"}}""")
        stream.accept("""{"type":"message_delta","usage":{"output_tokens":1},"delta":{"stop_reason":null}}""")
        stream.accept("""{"type":"message_stop"}""")
        assertEquals(null,stream.result().finalPayload)
        assertEquals(10L,stream.observedUsage()?.totalTokens)
        val inputOnly=AiStreamAccumulator(AiProvider.ANTHROPIC)
        inputOnly.accept("""{"type":"message_start","message":{"usage":{"input_tokens":9}}}""")
        assertEquals(9L,inputOnly.observedUsage()?.inputTokens)
        assertEquals(null,inputOnly.observedUsage()?.totalTokens)
    }
    @Test fun invalidUsageCannotInventCountersOverflowOrBreakPricing(){
        val acc=AiStreamAccumulator(AiProvider.OPENROUTER)
        acc.accept("""{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""")
        acc.accept("""{"choices":[],"usage":{"prompt_tokens":3.5,"completion_tokens":7,"total_tokens":9223372036854775807,"prompt_tokens_details":{"cached_tokens":100}}}""")
        val measured=acc.completedResult().usage!!
        assertNull(measured.inputTokens);assertEquals(7L,measured.outputTokens);assertNull(measured.totalTokens)
        assertNull(measured.withPricing(AiModelPricing(1.0,2.0,0.1)).estimatedCostUsd)
        val badCache=AiTokenUsage(10,5,3,11).withPricing(AiModelPricing(1.0,2.0,0.1))
        assertEquals(10L,badCache.inputTokens);assertEquals(5L,badCache.outputTokens)
        assertNull(badCache.cachedInputTokens);assertNull(badCache.totalTokens);assertNull(badCache.estimatedCostUsd)
        val unknownCache=AiTokenUsage(10,5,15).withPricing(AiModelPricing(1.0,2.0,0.1))
        assertNull(unknownCache.estimatedCostUsd)
        val huge=AiTokenUsage(Long.MAX_VALUE,1,Long.MAX_VALUE,0).plus(AiTokenUsage(2,1,3,0))
        assertNull(huge.inputTokens);assertNull(huge.totalTokens);assertEquals(2L,huge.outputTokens)
        val bounded=AiTokenUsage(1_000_000_000_000L,0,1_000_000_000_000L,0)
            .plus(AiTokenUsage(1,1,2,0))
        assertNull(bounded.inputTokens);assertNull(bounded.totalTokens);assertEquals(1L,bounded.outputTokens)
        assertNull(AiTokenUsage(100,20,120,0).withPricing(AiModelPricing(Double.MAX_VALUE,Double.MAX_VALUE)).estimatedCostUsd)
    }
}
