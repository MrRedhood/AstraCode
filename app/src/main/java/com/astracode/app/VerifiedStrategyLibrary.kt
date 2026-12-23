package com.astracode.app

import org.json.JSONObject
import org.json.JSONArray

internal const val STRATEGY_CANDIDATE_SLOT="last-verified-strategy"
internal const val STRATEGY_LIBRARY_SLOT="verified-strategy-library"
private val sha256Pattern=Regex("[a-f0-9]{64}")
internal fun strategyAgentFingerprint(agent:AgentRecipe)=contentId((agent.name+"\u0000"+agent.purpose+"\u0000"+agent.recipe).toByteArray())
internal fun strategySkillsFingerprint(extensions:List<Pair<String,String>>)=
    contentId(extensions.sortedBy { it.first }.joinToString("\n") { it.first+"|"+contentId(it.second.toByteArray()) }.toByteArray())

internal data class VerifiedStrategy(
    val workflow: List<FlowNode>,val agentRevisions: Map<String,String>,val skillsDigest:String,
    val sourceDigest:String,val verifiedAt:Long,val verifiedSteps:Int
) {
    val workflowDigest get()=contentId(flowText(workflow).toByteArray())
    fun validate() {
        require(workflow.isNotEmpty() && verifiedSteps==workflow.size && workflow.all { it.expectedOutput.isNotBlank() })
        validateWorkflow(workflow)
        require(cleaned(flowText(workflow))==flowText(workflow)) { "Remove credentials from the reusable workflow." }
        require(agentRevisions.keys==workflow.map { it.agent }.toSet() && agentRevisions.values.all { it.matches(sha256Pattern) } &&
            skillsDigest.matches(sha256Pattern) && sourceDigest.matches(sha256Pattern) && verifiedAt>=0)
    }
    fun encode():String {
        validate()
        return JSONObject().put("workflow",flowText(workflow)).put("workflowDigest",workflowDigest)
            .put("agentRevisions",JSONObject(agentRevisions)).put("skills",skillsDigest)
            .put("source",sourceDigest).put("at",verifiedAt).put("steps",verifiedSteps).toString()
    }
    /** Loading is draft-only and always asks before every step, regardless of the old approval setting. */
    fun draft(currentAgents:List<AgentRecipe>,currentSkills:String):List<FlowNode> {
        validate()
        val current=currentAgents.associateBy { it.name }
        require(currentSkills==skillsDigest) { "Selected skill configuration changed. Re-run and save a new verified strategy." }
        require(agentRevisions.all { (name,digest) -> current[name]?.let(::strategyAgentFingerprint)==digest }) {
            "Agent recipe version changed. Re-run and save a new verified strategy."
        }
        return workflow.map { it.copy(confirm=true) }
    }
    companion object {
        fun decode(raw:String):VerifiedStrategy {
            val objectValue=JSONObject(raw)
            val revisions=objectValue.getJSONObject("agentRevisions")
            val strategy=VerifiedStrategy(parseFlow(objectValue.getString("workflow")),
                revisions.keys().asSequence().associateWith(revisions::getString),objectValue.getString("skills"),
                objectValue.getString("source"),objectValue.getLong("at"),objectValue.getInt("steps"))
            strategy.validate()
            require(strategy.workflowDigest==objectValue.getString("workflowDigest"))
            return strategy
        }
    }
}
internal fun createVerifiedStrategy(
    nodes:List<FlowNode>,agents:List<AgentRecipe>,skillsDigest:String,sourceDigest:String,verified:BooleanArray,at:Long
):VerifiedStrategy? {
    if(nodes.isEmpty() || nodes.size!=agents.size || nodes.size!=verified.size ||
        verified.any { !it } || nodes.any { it.expectedOutput.isBlank() })return null
    require(nodes.indices.all { nodes[it].agent==agents[it].name })
    return VerifiedStrategy(nodes,agents.associate { it.name to strategyAgentFingerprint(it) },skillsDigest,sourceDigest,at,nodes.size)
        .also { it.validate() }
}
internal fun saveNamedStrategy(old:Map<String,String>,name:String,strategy:VerifiedStrategy):Map<String,String> {
    require(name.length in 1..48 && name.none{it.isISOControl()} && cleaned(name)==name && name !in old && old.size<20) {
        "Use a unique non-secret strategy name; remove an old entry if the library is full."
    }
    return old+(name to strategy.encode())
}
