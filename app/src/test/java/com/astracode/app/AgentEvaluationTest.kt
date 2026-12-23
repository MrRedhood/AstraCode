package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AgentEvaluationTest {
    @Test fun actualToolAndIndependentVerifierAreDifferentEvidence() {
        val result=ToolOutcome("observed text",true)
        assertEquals(EvaluationCheck.UNVERIFIED,agentToolEvidence(result,0))
        assertEquals(EvaluationCheck.PASSED,agentToolEvidence(result,1))
        assertEquals(EvaluationCheck.QUARANTINED,agentToolEvidence(result.copy(quarantined=true),1))
        assertEquals(EvaluationCheck.PASSED,literalEvidence(result,"observed",EvaluationCheck.PASSED))
        assertEquals(EvaluationCheck.FAILED,literalEvidence(result,"absent",EvaluationCheck.PASSED))
        assertEquals(EvaluationCheck.NOT_RUN,literalEvidence(result,"observed",EvaluationCheck.UNVERIFIED))
        assertEquals(EvaluationCheck.PASSED,verifierEvidence(true,true,true))
        assertEquals(EvaluationCheck.FAILED,verifierEvidence(true,true,false))
        assertEquals(EvaluationCheck.DECLINED,verifierEvidence(false,true,null))
        assertEquals(EvaluationCheck.BLOCKED,verifierEvidence(false,false,null))
        assertEquals(EvaluationCheck.UNVERIFIED,verifierEvidence(true,true,null))
    }
    @Test fun evaluationRecordsAndLegacyWorkflowSerializationRemainScoped() {
        val node=FlowNode("Fixture","",emptySet(),true,expectedOutput="ready",verifyCommand="test -f Main.kt")
        assertEquals(listOf(node),parseFlow(flowText(listOf(node))))
        val old=node.copy(verifyCommand="")
        assertFalse(flowText(listOf(old)).contains("verifyCommand"))
        assertEquals(listOf(old),parseFlow(flowText(listOf(old))))
        val row=WorkflowEvaluationRow(1,"Fixture",EvaluationCheck.PASSED,EvaluationCheck.PASSED,
            EvaluationCheck.FAILED,EvaluationCheck.NOT_RUN,EvaluationCheck.FAILED,"a".repeat(64))
        assertEquals(listOf(row),readEvaluationRows(evaluationRowsText(listOf(row))))
        assertFalse(evaluationRowsText(listOf(row)).contains(node.verifyCommand))
    }
}
