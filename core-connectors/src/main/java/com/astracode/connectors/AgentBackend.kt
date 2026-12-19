package com.astracode.connectors

/** All destinations and permissions come from the caller. Providers can only propose edits. */
internal data class AgentCall(
    val provider: AiProvider, val model: String, val customBaseUrl: String,
    val prompt: String, val files: List<WorkspaceFileSnapshot>,
    val fallbackPolicy: AiFallbackPolicy, val fallbackModels: Map<String, String>,
    val fallbackBaseUrls: Map<String, String>, val onEvent: (AiStreamEvent) -> Unit,
)

internal interface AgentBackend {
    fun isCancellationRequested(): Boolean
    fun plan(call: AgentCall, maximumTasks: Int): List<AiAgentTask>
    fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal
}

internal class ProviderAgentBackend(private val assistant: WorkspaceAiAssistant) : AgentBackend {
    override fun isCancellationRequested() = assistant.isCancellationRequested()

    override fun plan(call: AgentCall, maximumTasks: Int) = assistant.planAgentTasks(
        provider = call.provider, model = call.model, customBaseUrl = call.customBaseUrl,
        objective = call.prompt, maximumTasks = maximumTasks, files = call.files,
        fallbackPolicy = call.fallbackPolicy, fallbackModels = call.fallbackModels,
        fallbackBaseUrls = call.fallbackBaseUrls, onEvent = call.onEvent,
    )

    override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int) =
        assistant.createWorkspaceProposal(
            provider = call.provider, model = call.model, customBaseUrl = call.customBaseUrl,
            task = call.prompt, files = call.files, fallbackPolicy = call.fallbackPolicy,
            fallbackModels = call.fallbackModels, fallbackBaseUrls = call.fallbackBaseUrls,
            enableTools = allowedTools.isNotEmpty(), allowedToolNames = allowedTools,
            maxToolRounds = maxToolRounds, onEvent = call.onEvent,
        )
}
