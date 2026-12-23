package com.astracode.app

import com.astracode.connectors.DeveloperExtension

internal enum class SimulationState { Eligible, Blocked, HypotheticalFailure }
internal data class SimulatedStep(val number: Int,val agent: String,val state: SimulationState,val reasons: List<String>)
internal data class WorkflowSimulation(val general: List<String>,val steps: List<SimulatedStep>) {
    fun report() = buildString {
        appendLine("DRY RUN ONLY · no agents, tools, commands, model calls, approvals or state changes executed.")
        appendLine("Eligible means structurally possible under current settings, not passed or guaranteed.")
        general.forEach { appendLine(it) }
        steps.forEach { step ->
            appendLine("${step.number} · ${step.agent} · ${step.state.name}")
            step.reasons.forEach { appendLine("  " + it) }
        }
    }
}

internal fun simulateWorkflow(nodes: List<FlowNode>,agents: List<AgentRecipe>,trusted: Set<String>,enabled: Set<ChatTool>,
    permissions: ChatPermissions,skills: List<DeveloperExtension>,planMode: Boolean,reviewAvailable: Boolean,
    assumeFailure: Int? = null,apiPlan:SavedApiWorkflowPlan?=null): WorkflowSimulation {
    validateWorkflow(nodes)
    require(nodes.isNotEmpty() && (assumeFailure == null || assumeFailure in 1..nodes.size))
    val missing = nodes.filterNot { it.apiSequence }.map { it.agent }.distinct().filter { name -> agents.none { it.name == name } }
    val blockers = buildList {
        if (planMode) add("Leave Plan mode before running.")
        if (missing.isNotEmpty()) add("Missing agent definitions: " + missing.joinToString())
        val api=nodes.filter { it.apiSequence }
        if(api.isNotEmpty() && (apiPlan==null || api.any { it.argument!=apiPlan.digest } || api.size*apiPlan.requests.size>24))
            add("Saved API sequence missing, stale or exceeds the workflow request limit.")
        if (nodes.any { it.review } && (!reviewAvailable || ChatTool.DELEGATE !in enabled || ChatTool.READ !in enabled))
            add("Model review requires an API route, delegation and read access.")
    }
    val simulated = mutableListOf<SimulatedStep>()
    nodes.forEachIndexed { index,node ->
        val id = index + 1
        val unresolved = node.after.filter { simulated[it-1].state != SimulationState.Eligible }
        val reasons = mutableListOf<String>()
        if (blockers.isNotEmpty()) reasons += "Workflow-level prerequisites missing."
        if (unresolved.isNotEmpty()) reasons += "Depends on blocked or failed steps: " + unresolved.sorted().joinToString()
        val agent = agents.find { it.name == node.agent }
        val actions = agent?.takeUnless { node.apiSequence }?.let { runCatching { it.calls(node.argument) }.getOrNull() }
        if(node.apiSequence) {
            if(ChatTool.WEB !in enabled)reasons+="Web tool disabled."
        } else {
            if (actions == null) reasons += "Missing or invalid agent recipe."
            if (ChatTool.AGENT !in enabled) reasons += "Agent tool disabled."
        }
        actions?.forEach { call ->
            val availability = toolAvailability(call.tool,enabled,permissions,node.agent in trusted)
            if (availability == ToolAvailability.Disabled) reasons += "Disabled tool: " + call.tool.label
            if (call.tool == ChatTool.SKILL && resolveSelectedSkill(skills,call.input) == null)
                reasons += "Required skill is not selected."
        }
        if(node.verifyCommand.isNotBlank() && ChatTool.TERMINAL !in enabled) reasons += "Independent verification command tool disabled."
        val blocked = reasons.isNotEmpty()
        if (node.confirm) reasons += if(node.apiSequence)"Each resolved external request requires fresh exact approval. No credentials, no requests in simulation." else "Explicit step approval required."
        if (node.review) reasons += "Separate API review and data-sharing approval required."
        if (node.expectedOutput.isNotBlank()) reasons += "Actual recorded output must match acceptance phrase."
        if(node.verifyCommand.isNotBlank()) reasons += "Independent trusted verification command requires fresh review, private project and exit 0."
        actions?.forEach { call ->
            val availability = toolAvailability(call.tool,enabled,permissions,node.agent in trusted)
            if (availability == ToolAvailability.Approval) reasons += "Tool approval: " + call.tool.label
        }
        val state = when {
            blocked -> SimulationState.Blocked
            assumeFailure == id -> { reasons += "Hypothetical failure selected for simulation."; SimulationState.HypotheticalFailure }
            else -> SimulationState.Eligible
        }
        simulated += SimulatedStep(id,node.agent,state,reasons.distinct())
    }
    return WorkflowSimulation(blockers,simulated)
}
