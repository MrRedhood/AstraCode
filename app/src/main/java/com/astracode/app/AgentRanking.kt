package com.astracode.app

import org.json.JSONObject

internal data class AgentRankingSample(
    val name: String,val revision: String,val passed: Boolean,val elapsedMs: Long,val at: Long,
)
internal data class AgentRankingRow(
    val name: String,val revision: String,val passed: Int,val failed: Int,val totalMs: Long,val lastAt: Long,
) {
    val attempts get()=passed+failed
    val rate get()=if(attempts==0) 0 else passed*100/attempts
    val averageMs get()=if(attempts==0) 0 else totalMs/attempts
    fun validate() {
        require(name.isNotBlank() && name.length<=120 && revision.matches(Regex("[a-f0-9]{64}")) &&
            passed>=0 && failed>=0 && attempts in 1..10000 && totalMs in 0..864_000_000_000L && lastAt>=0)
    }
}

internal fun decodeAgentRankings(records: Map<String,String>): List<AgentRankingRow> {
    require(records.size<=100)
    return records.map { (revision,raw) ->
        val item=JSONObject(raw)
        AgentRankingRow(item.getString("name"),revision,item.getInt("passed"),item.getInt("failed"),
            item.getLong("totalMs"),item.getLong("lastAt")).also { it.validate() }
    }
}
internal fun updateAgentRankings(records: Map<String,String>, sample: AgentRankingSample): Map<String,String> {
    val old=decodeAgentRankings(records).associateBy { it.revision }.toMutableMap()
    require(sample.name.isNotBlank() && sample.name.length<=120 && cleaned(sample.name)==sample.name &&
        sample.revision.matches(Regex("[a-f0-9]{64}")) && sample.elapsedMs in 0..86_400_000 && sample.at>=0)
    val prior=old[sample.revision]
    // Keep the bounded accumulated window; reset only after the published cap.
    val previous=prior?.takeIf { it.attempts<10000 }
    val row=AgentRankingRow(sample.name,sample.revision,(previous?.passed?:0)+(if(sample.passed)1 else 0),
        (previous?.failed?:0)+(if(sample.passed)0 else 1),(previous?.totalMs?:0)+sample.elapsedMs,
        maxOf(sample.at,previous?.lastAt?:0))
    row.validate()
    old[sample.revision]=row
    return old.values.sortedByDescending { it.lastAt }.take(100).associate { item -> item.revision to
        JSONObject().put("name",item.name).put("passed",item.passed).put("failed",item.failed)
            .put("totalMs",item.totalMs).put("lastAt",item.lastAt).toString() }
}

internal fun rankAgentRows(rows: List<AgentRankingRow>): List<AgentRankingRow> =
    rows.sortedWith(compareByDescending<AgentRankingRow> { it.attempts>=3 }
        .thenByDescending { it.rate }.thenByDescending { it.attempts }.thenBy { it.name }.thenBy { it.revision })

internal fun agentRankingSample(agent: AgentRecipe, expected: String, outcome: ToolOutcome?,
                                realToolOutcomes: Int, elapsedMs: Long, at: Long): AgentRankingSample? {
    if(expected.isBlank() || outcome==null || outcome.quarantined || realToolOutcomes<=0) return null
    val name=cleaned(agent.name).filterNot { it.isISOControl() }.take(120).ifBlank { "Agent recipe" }
    val revision=contentId((agent.name+"\u0000"+agent.purpose+"\u0000"+agent.recipe).toByteArray())
    return AgentRankingSample(name,revision,outcome.ok && outcome.text.contains(expected),
        elapsedMs.coerceIn(0,86_400_000),at)
}
