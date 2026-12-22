package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import com.astracode.connectors.*
import org.json.JSONArray
import java.util.UUID

internal class AgentLibrary(context: Context, private val workspace: String) {
    private val trusted = context.getSharedPreferences("agent_trust", Context.MODE_PRIVATE)
    private val prefs = context.getSharedPreferences("agent_recipes", Context.MODE_PRIVATE)
    var agents by mutableStateOf(specialists + prefs.all.mapNotNull { (name, raw) ->
        if (name.startsWith('@')) return@mapNotNull null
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

    private fun content(agent: AgentRecipe) = agent.purpose + "\n" + agent.recipe
    private fun generationKey(name: String) = "@revision:" + name
    private fun historyKey(name: String) = "@history:" + name
    private fun revision(agent: AgentRecipe): String {
        val legacy = workspace + ":" + Contribution(agent.name,agent.recipe,agent.purpose).id
        return prefs.getString(generationKey(agent.name), null)?.let { "$legacy:$it" } ?: legacy
    }
    private fun current(agent: AgentRecipe) =
        prefs.getString(agent.name, null)?.let { runCatching { decode(agent.name, it) }.getOrNull() } == agent
    fun automatic(agent: AgentRecipe) = agent in specialists ||
        current(agent) && trusted.getBoolean(revision(agent), false)
    fun trust(agent: AgentRecipe, value: Boolean) {
        if (value) require(current(agent)) { "Reload the current recipe before trusting it." }
        trusted.edit().putBoolean(revision(agent),value).apply()
    }

    fun history(agent: AgentRecipe): List<AgentRecipe> = runCatching {
        val previous = JSONArray(prefs.getString(historyKey(agent.name), "[]"))
        List(minOf(previous.length(), 5)) { index -> decode(agent.name, previous.getString(index)) }
    }.getOrDefault(emptyList())

    fun restore(agent: AgentRecipe, previous: AgentRecipe): String {
        require(previous in history(agent)) { "Previous revision is unavailable" }
        return save(agent.name, content(previous), replace = agent)
    }

    fun save(name: String, text: String, replace: AgentRecipe? = null): String {
        val agent = decode(name.trim(), text.trim())
        if (replace != null) require(replace !in specialists && replace in agents && replace.name == agent.name && current(replace)) {
            "Reload the current recipe before editing it."
        } else require(!prefs.contains(agent.name)) { "Choose a unique agent name" }
        require(agents.none { it.name.equals(agent.name, true) && it != replace }) { "Choose a unique agent name" }
        require(replace != null || agents.size < specialists.size + 100) { "Remove a custom agent first" }
        if (replace == agent) return "No changes to " + agent.name
        val versions = replace?.let { listOf(it) + history(it) }.orEmpty()
            .filter { it != agent }.distinct().take(5)
        val stored = prefs.edit().putString(agent.name, content(agent))
            .putString(generationKey(agent.name), UUID.randomUUID().toString())
            .putString(historyKey(agent.name), JSONArray(versions.map(::content)).toString())
            .commit()
        check(stored) { "Could not save the recipe" }
        agents = agents.filterNot { it == replace } + agent
        return "Saved " + agent.name + " in Agents"
    }

    fun remove(agent: AgentRecipe) {
        require(agent !in specialists && current(agent))
        trust(agent,false)
        check(prefs.edit().remove(agent.name).remove(generationKey(agent.name))
            .remove(historyKey(agent.name)).commit()) { "Could not remove the recipe" }
        agents = agents - agent
    }
}
