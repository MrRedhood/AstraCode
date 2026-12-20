package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import com.astracode.connectors.*

internal class AgentLibrary(context: Context) {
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

    fun save(name: String, text: String): String {
        val agent = decode(name.trim(), text.trim())
        require(agents.none { it.name.equals(agent.name, true) }) { "Choose a unique agent name" }
        require(agents.size < specialists.size + 100) { "Remove a custom agent first" }
        prefs.edit().putString(agent.name, text.trim()).apply()
        agents = agents + agent
        return "Saved " + agent.name + " in Agents"
    }

    fun remove(agent: AgentRecipe) {
        require(agent !in specialists)
        prefs.edit().remove(agent.name).apply()
        agents = agents - agent
    }
}
