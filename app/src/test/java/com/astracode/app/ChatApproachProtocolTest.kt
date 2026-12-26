package com.astracode.app

import com.astracode.connectors.*
import org.junit.Assert.*
import org.junit.Test

class ChatApproachProtocolTest {
    @Test fun optionalPublicExplanationIsExtractedFromNormalFinalAnswerOnly(){
        val marker="""ASTRA_APPROACH {"summary":"Checked assumptions and compared results."}"""
        val response="The final answer.\n"+marker
        val result=requireNotNull(ChatApproachProtocol.extract(response))
        assertEquals("The final answer.",result.answer)
        assertEquals(ActivityKind.SUMMARY,result.receipt.kind)
        assertTrue(isPublicReasoningReceipt(result.receipt))
        assertEquals("Model explanation",result.receipt.operationLabel)
        assertEquals("Checked assumptions and compared results.",result.receipt.detail)
        assertEquals("The final answer.",ChatApproachProtocol.livePreview("The final answer.\nASTRA_APP"))
        assertEquals("The final answer.",previewMarkdown(response,allowPublicApproach=true))
        assertTrue(previewMarkdown(response).contains("ASTRA_APPROACH"))
        assertNull(ChatApproachProtocol.extract(marker))
        assertNull(ChatApproachProtocol.extract("Answer\n```json\n"+marker))
        assertNull(ChatApproachProtocol.extract("""ASTRA_QUESTION {"question":"Which target?","options":[]}"""+ "\n"+marker))
        assertNull(ChatApproachProtocol.extract("""ASTRA_TOOL {"name":"LIST","input":"."}"""+ "\n"+marker))
        assertNull(ChatApproachProtocol.extract("Plan body\nASTRA_PLAN_COMPLETE\n"+marker))
        assertNull(ChatApproachProtocol.extract("Normal final\n"+marker+"\n"+marker))
        assertNull(ChatApproachProtocol.extract("Normal final\nASTRA_APPROACH {\"summary\":\""+ "x".repeat(601)+"\"}"))
        assertNull(ChatApproachProtocol.extract("Normal final\nASTRA_APPROACH {\"summary\":42}"))
        assertNull(ChatApproachProtocol.extract("Normal final\nASTRA_APPROACH {\"summary\":\"good\",\"action\":\"execute\"}"))
        assertFalse(isPublicReasoningReceipt(MessageActivity(ActivityKind.SUMMARY,"Files withheld locally.")))
    }

    @Test fun publicExplanationRequiresStrictUnambiguousJson(){
        fun parse(json:String)=ChatApproachProtocol.extract("Answer\nASTRA_APPROACH "+json)
        assertNull(parse("""{"summary":"First","summary":"Second"}"""))
        assertNull(parse("""{"summary":"First","\u0073ummary":"Second"}"""))
        assertNull(parse("""{'summary':'Not strict JSON'}"""))
        assertNull(parse("""{"summary":"Checked",}"""))
        assertNull(parse("""{"summary":"Checked"}/*comment*/"""))
        assertNull(parse("""{"summary":"Invalid \uDC00"}"""))
        val valid=requireNotNull(parse("""{"\u0073ummary":"Checked \"A\/B\" \uD83D\uDE0A"}"""))
        assertEquals("Answer",valid.answer)
        assertEquals("Checked \"A/B\" 😊",valid.receipt.detail)
    }

    @Test fun onlyFinishedReasoningGetsDurableArrivalReceipt(){
        val ledger=ChatArrivalReceipts()
        val source=PublicReasoningSource.ProviderSummary
        val preview=ledger.observe(AiStreamEvent.PublicReasoning("Checked ",source,false,0))
        assertNull(ledger.claim(preview))
        val completed=ledger.observe(AiStreamEvent.PublicReasoning("Checked sources.",source,true,0))
        val receipt=requireNotNull(ledger.claim(completed))
        assertEquals("Checked sources.",receipt.detail)
        assertTrue(isPublicReasoningReceipt(receipt))
        assertNull(ledger.claim(completed))
        val interrupted=ledger.observe(AiStreamEvent.PublicReasoning("Compared layouts.",source,true,1))
        assertEquals(listOf("Compared layouts."),ledger.drain().map{it.detail})
        assertNull(ledger.claim(interrupted))
    }
}
