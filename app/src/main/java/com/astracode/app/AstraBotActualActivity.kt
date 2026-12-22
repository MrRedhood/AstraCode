package com.astracode.app

internal sealed interface MascotToolSignal {
    val tool: ChatTool

    data class Executing(override val tool: ChatTool) : MascotToolSignal
    data class Finished(override val tool: ChatTool, val succeeded: Boolean) : MascotToolSignal
}

internal fun mascotForTool(tool: ChatTool): Expression = when (tool) {
    ChatTool.EDITOR, ChatTool.READ, ChatTool.RECALL, ChatTool.INSPECT, ChatTool.BUILD -> Expression.Reading
    ChatTool.CATALOG, ChatTool.LIST, ChatTool.FIND, ChatTool.MANIFESTS, ChatTool.SEARCH, ChatTool.WEB -> Expression.Scanning
    ChatTool.CREATE, ChatTool.WRITE, ChatTool.MOVE, ChatTool.DELETE, ChatTool.REPLACE -> Expression.Coding
    ChatTool.TERMINAL, ChatTool.SANDBOX, ChatTool.INSTALL -> Expression.Terminal
    ChatTool.SKILL, ChatTool.IMPORT_SKILLS, ChatTool.SAVE_SKILL -> Expression.Skill
    ChatTool.AGENT, ChatTool.DELEGATE, ChatTool.SAVE_AGENT -> Expression.Team
}

internal fun mascotForProviderTool(name: String): Expression? = when (name.trim().lowercase()) {
    "read_file", "get_file", "read_workspace_file", "outline_workspace_file", "read" -> Expression.Reading
    "search", "web_search", "search_files", "search_workspace_files", "list_files", "list_workspace_files", "list_workspace_dependencies", "browse" -> Expression.Scanning
    "write_file", "create_file", "edit_file", "apply_patch" -> Expression.Coding
    "terminal", "run_command", "exec", "shell", "code_interpreter" -> Expression.Terminal
    "build_apk", "assemble_apk" -> Expression.Building
    "run_skill", "read_skill" -> Expression.Skill
    "delegate", "run_agent" -> Expression.Team
    else -> null
}

/** An unrecognized tool event is neutral; neither model text nor a started operation can celebrate. */
internal fun activeChatMascot(
    signal: MascotToolSignal?, providerSignal: Expression?, awaitingApproval: Boolean,
    comparing: Boolean, draftingCode: Boolean, speaking: Boolean,
): Expression = when {
    awaitingApproval -> Expression.Waiting
    signal is MascotToolSignal.Executing -> mascotForTool(signal.tool)
    comparing -> Expression.Team
    providerSignal != null -> providerSignal
    signal is MascotToolSignal.Finished -> if (signal.succeeded) Expression.Reading else Expression.Confused
    draftingCode -> Expression.Coding
    speaking -> Expression.Speaking
    else -> Expression.Thinking
}
