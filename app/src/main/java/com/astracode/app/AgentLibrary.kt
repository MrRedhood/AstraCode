package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import com.astracode.connectors.*

internal class AgentLibrary(context: Context, private val workspace: String) {
    private val trusted = context.getSharedPreferences("agent_trust", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("agent_recipes", Context.MODE_PRIVATE)
    var agents by mutableStateOf(specialists + prefs.all.mapNotNull { (name, raw) ->
        runCatching { decode(name, raw as String) }.getOrNull()
    }.sortedBy { it.name })
        private set

    private fun decode(name: String, text: String): AgentRecipe {
        require(name.matches(Regex("[\\p{L}\\p{N}][\\p{L}\\p{N} _.-]{0,47}"))) { "Use a short agent name" }
        val description = text.substringBefore('\n').trim()
        val body = text.substringAfter('\n',"").trim()
        require(description.length in 1..160 && body.length in 1..4000) { "Enter a description and steps" }
        require(!AiSecretRedactor.redact(name + "\n" + text).wasRedacted) { "Remove credentials before saving" }
        return AgentRecipe(name, description, body).also { it.calls("example") }
    }

    private fun revision(agent: AgentRecipe) = workspace + ":" + Contribution(agent.name,agent.recipe,agent.purpose).id
    fun automatic(agent: AgentRecipe) = agent in specialists || trusted.getBoolean(revision(agent),false)
    fun trust(agent: AgentRecipe, value: Boolean) { trusted.edit().putBoolean(revision(agent),value).apply() }

    fun save(name: String, text: String, replace: AgentRecipe? = null): String {
        val agent = decode(name.trim(), text.trim())
        if (replace != null) require(replace !in specialists && replace in agents && replace.name == agent.name)
        require(agents.none { it.name.equals(agent.name, true) && it != replace }) { "Choose a unique agent name" }
        require(replace != null || agents.size < specialists.size + 100) { "Remove a custom agent first" }
        prefs.edit().putString(agent.name, text.trim()).apply()
        agents = agents.filterNot { it == replace } + agent
        return "Saved " + agent.name + " in Agents"
    }

    fun remove(agent: AgentRecipe) {
        require(agent !in specialists)
        trust(agent,false)
        prefs.edit().remove(agent.name).apply()
        agents = agents - agent
    }
}
