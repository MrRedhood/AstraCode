package com.astracode.app

import com.astracode.connectors.DeveloperExtension

internal fun resolveSelectedSkill(skills: List<DeveloperExtension>, requested: String): DeveloperExtension? {
    val candidates = skills.filter { it.skill != null }
    val query = requested.trim()
    if (query.isEmpty()) return null
    val exact = candidates.filter { it.id == query }
    return if (exact.isNotEmpty()) exact.singleOrNull() else candidates.singleOrNull { it.name.equals(query,true) }
}

internal data class AgentToolCapability(
    val tool: ChatTool, val availability: ToolAvailability, val skill: String? = null, val selectedSkill: Boolean = false,
)

internal fun agentToolCapabilities(
    agent: AgentRecipe, input: String, enabled: Set<ChatTool>, permission: ChatPermissions,
    trusted: Boolean, selectedSkills: List<DeveloperExtension>,
): List<AgentToolCapability> {
    val calls = runCatching { agent.calls(input) }.getOrNull()
        ?: runCatching { agent.calls("example") }.getOrDefault(emptyList())
    val scoped = if (ChatTool.AGENT in enabled) enabled else emptySet()
    return calls.map { call ->
        val availability = toolAvailability(call.tool, scoped, permission, trusted)
        if (call.tool != ChatTool.SKILL) AgentToolCapability(call.tool, availability)
        else {
            val resolved = resolveSelectedSkill(selectedSkills,call.input)
            val name = if (input.isBlank() && "{input}" in agent.recipe) null else call.input
            AgentToolCapability(call.tool, if (resolved != null) availability else ToolAvailability.Disabled,
                resolved?.name ?: name ?: "Choose a skill in task input", resolved != null)
        }
    }.distinct()
}
