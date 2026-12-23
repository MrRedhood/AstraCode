package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal enum class EvaluationCheck { NOT_REQUIRED,NOT_RUN,PASSED,FAILED,DECLINED,BLOCKED,UNVERIFIED,QUARANTINED }
internal data class WorkflowEvaluationRow(
    val number:Int,val agent:String,val tool:EvaluationCheck,val literal:EvaluationCheck,val verifier:EvaluationCheck,
    val review:EvaluationCheck,val result:EvaluationCheck,val verifierDigest:String?=null
)
internal const val WORKFLOW_EVALUATION_SLOT="workflow-evaluation-evidence"

internal fun agentToolEvidence(outcome:ToolOutcome?,actualToolCount:Int):EvaluationCheck=when {
    outcome==null -> EvaluationCheck.DECLINED
    outcome.quarantined -> EvaluationCheck.QUARANTINED
    actualToolCount<=0 -> EvaluationCheck.UNVERIFIED
    outcome.ok -> EvaluationCheck.PASSED
    else -> EvaluationCheck.FAILED
}
internal fun literalEvidence(outcome:ToolOutcome?,expected:String,tool:EvaluationCheck):EvaluationCheck=when {
    expected.isBlank() -> EvaluationCheck.NOT_REQUIRED
    tool!=EvaluationCheck.PASSED -> EvaluationCheck.NOT_RUN
    outcome?.text?.contains(expected)==true -> EvaluationCheck.PASSED
    else -> EvaluationCheck.FAILED
}
internal fun verifierEvidence(approved:Boolean,enabled:Boolean,actualSuccess:Boolean?):EvaluationCheck=when {
    !enabled -> EvaluationCheck.BLOCKED
    !approved -> EvaluationCheck.DECLINED
    actualSuccess==null -> EvaluationCheck.UNVERIFIED
    actualSuccess -> EvaluationCheck.PASSED
    else -> EvaluationCheck.FAILED
}
internal fun evaluationRowsText(rows:List<WorkflowEvaluationRow>):String = JSONArray().apply {
    require(rows.size<=16)
    rows.forEach { row ->
        put(JSONObject().put("number",row.number).put("agent",cleaned(row.agent).take(80))
            .put("tool",row.tool.name).put("literal",row.literal.name).put("verifier",row.verifier.name)
            .put("review",row.review.name).put("result",row.result.name).put("verifierDigest",row.verifierDigest.orEmpty()))
    }
}.toString()
internal fun readEvaluationRows(raw:String):List<WorkflowEvaluationRow> {
    val array=JSONArray(raw);require(array.length()<=16)
    return List(array.length()) { index ->
        val row=array.getJSONObject(index)
        val digest=row.getString("verifierDigest").takeIf(String::isNotBlank)
        require(row.getInt("number")==index+1 && (digest==null || digest.matches(Regex("[a-f0-9]{64}"))))
        WorkflowEvaluationRow(index+1,cleaned(row.getString("agent")).take(80),
            EvaluationCheck.valueOf(row.getString("tool")),EvaluationCheck.valueOf(row.getString("literal")),
            EvaluationCheck.valueOf(row.getString("verifier")),EvaluationCheck.valueOf(row.getString("review")),
            EvaluationCheck.valueOf(row.getString("result")),digest)
    }
}
