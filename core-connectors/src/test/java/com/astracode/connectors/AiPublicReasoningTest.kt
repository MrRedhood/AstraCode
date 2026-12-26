package com.astracode.connectors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject

class AiPublicReasoningTest {
    @Test fun openAiPublicSummarySnapshotDoesNotBecomeAnswerOrRepeat(){
        val stream=AiStreamAccumulator(AiProvider.OPENAI)
        val events=mutableListOf<AiStreamEvent>()
        fun accept(text:String){stream.accept(text){events+=it}}
        accept("""{"type":"response.reasoning_text.delta","delta":"private_hidden_fixture"}""")
        accept("""{"type":"response.reasoning_summary_text.delta","item_id":"part","summary_index":0,"delta":"Compared two "}""")
        assertTrue(events.filterIsInstance<AiStreamEvent.PublicReasoning>().any{!it.completed&&it.text=="Compared two"})
        accept("""{"type":"response.reasoning_summary_text.delta","item_id":"part","summary_index":0,"delta":"layouts."}""")
        val done="""{"type":"response.reasoning_summary_text.done","item_id":"part","summary_index":0,"text":"Compared two layouts."}"""
        accept(done);accept(done)
        accept("""{"type":"response.output_text.delta","delta":"Final answer"}""")
        assertEquals("Final answer",stream.result().text)
        val public=events.filterIsInstance<AiStreamEvent.PublicReasoning>()
        assertEquals(listOf("Compared two layouts."),public.filter{it.completed}.map{it.text})
        assertTrue(public.all{it.source==PublicReasoningSource.ProviderSummary})
        assertTrue(events.none{"private_hidden_fixture" in it.toString()})
        val receipts=ActivityRecorder();events.forEach(receipts::accept)
        assertEquals(listOf(MessageActivity(ActivityKind.SUMMARY,"Compared two layouts.",operationLabel="Provider summary")),receipts.snapshot())
    }

    @Test fun geminiAndClaudeIgnoreOpaqueAndRedactedBlocksWhileExposingPublishedText(){
        val gemini=AiStreamAccumulator(AiProvider.GOOGLE_GEMINI)
        val g=mutableListOf<AiStreamEvent>()
        fun ge(s:String){gemini.accept(s){g+=it}}
        ge("""{"event_type":"step.delta","index":0,"delta":{"type":"thought_summary","content":{"type":"text","text":"Checked actual "}}}""")
        assertTrue(g.filterIsInstance<AiStreamEvent.PublicReasoning>().any{!it.completed})
        ge("""{"event_type":"step.delta","index":0,"delta":{"type":"thought_signature","signature":"opaque_gemini"}}""")
        ge("""{"event_type":"step.delta","index":0,"delta":{"type":"thought_summary","content":{"type":"text","text":"sizes."}}}""")
        ge("""{"event_type":"step.stop","index":0}""")
        ge("""{"event_type":"step.delta","index":1,"delta":{"type":"text","text":"Done"}}""")
        ge("""{"event_type":"interaction.completed","interaction":{"id":"fixture","status":"completed"}}""")
        assertEquals("Done",gemini.result().text)
        assertEquals(listOf("Checked actual sizes."),g.filterIsInstance<AiStreamEvent.PublicReasoning>().filter{it.completed}.map{it.text})
        assertFalse(g.toString().contains("opaque_gemini"))

        val claude=AiStreamAccumulator(AiProvider.ANTHROPIC)
        val a=mutableListOf<AiStreamEvent>()
        fun an(s:String){claude.accept(s){a+=it}}
        an("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""")
        an("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Checked declared "}}""")
        assertTrue(a.filterIsInstance<AiStreamEvent.PublicReasoning>().any{!it.completed})
        an("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"limits."}}""")
        an("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"opaque_claude"}}""")
        an("""{"type":"content_block_stop","index":0}""")
        an("""{"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"opaque_block"}}""")
        an("""{"type":"content_block_delta","index":1,"delta":{"type":"thinking_delta","thinking":"not_public"}}""")
        an("""{"type":"content_block_stop","index":1}""")
        an("""{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"Answer"}}""")
        assertEquals("Answer",claude.result().text)
        assertEquals(listOf("Checked declared limits."),a.filterIsInstance<AiStreamEvent.PublicReasoning>().filter{it.completed}.map{it.text})
        assertTrue(listOf("opaque_claude","opaque_block","not_public").none{it in a.toString()})
    }

    @Test fun documentedOfficialReasoningOutputsAreBoundedRedactedAndNeverAnswerDeltas(){
        for(provider in listOf(AiProvider.DEEPSEEK,AiProvider.QWEN,AiProvider.GROQ)){
            val field=if(provider==AiProvider.GROQ)"reasoning"else"reasoning_content"
            val stream=AiStreamAccumulator(provider,retainToolContinuation=provider==AiProvider.DEEPSEEK)
            val events=mutableListOf<AiStreamEvent>()
            val fixtureKey="sk-"+"A".repeat(32)
            fun delta(value:String,finish:Boolean=false){
                val part=JSONObject().put("delta",JSONObject().put(field,value))
                if(finish)part.put("finish_reason","stop").getJSONObject("delta").put("content","Final")
                stream.accept(JSONObject().put("choices",org.json.JSONArray().put(part)).toString()){events+=it}
            }
            delta("Compared files ")
            assertTrue(events.filterIsInstance<AiStreamEvent.PublicReasoning>().any{!it.completed})
            delta(fixtureKey.take(13))
            delta(fixtureKey.drop(13)+" safely ",finish=true)
            val complete=events.filterIsInstance<AiStreamEvent.PublicReasoning>().single{it.completed}
            assertEquals("Compared files [REDACTED] safely",complete.text)
            assertEquals(PublicReasoningSource.ProviderOutput,complete.source)
            assertTrue(events.none{fixtureKey in it.toString()||fixtureKey.take(13) in it.toString()})
            assertEquals(listOf("Final"),events.filterIsInstance<AiStreamEvent.TextDelta>().map{it.text})
            assertEquals("Final",stream.result().text)
        }
        // An unverified compatible endpoint's similarly named field is not an
        // authenticated public-reasoning contract, nor a normal answer.
        val unknown=AiStreamAccumulator(AiProvider.OPENAI_COMPATIBLE)
        val observed=mutableListOf<AiStreamEvent>()
        unknown.accept("""{"choices":[{"delta":{"reasoning_content":"opaque_unknown","content":"OK"},"finish_reason":"stop"}]}"""){observed+=it}
        assertTrue(observed.none{it is AiStreamEvent.PublicReasoning})
        assertEquals("OK",unknown.result().text)
        val bounded=PublicReasoningBuffer()
        val output=mutableListOf<AiStreamEvent>()
        bounded.delta("p",PublicReasoningSource.ProviderSummary,"word ".repeat(10_000)){output+=it}
        bounded.complete("p",PublicReasoningSource.ProviderSummary,onEvent={output+=it})
        assertTrue(output.filterIsInstance<AiStreamEvent.PublicReasoning>().all{it.text.length<=1800})
        assertTrue(output.filterIsInstance<AiStreamEvent.PublicReasoning>().single{it.completed}.text.endsWith("…"))
    }
}
