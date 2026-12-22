package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.AiAgentUsage
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage
import com.astracode.connectors.WorkspaceAiAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class ChatAgent(val role: String, val route: ChatRoute, val baseUrl: String = "") {
    val label get() = route.label + " / " + route.modelLabel
}

internal fun teamChoices(preferences: SharedPreferences, active: ChatRoute): List<ChatAgent> {
    val workers = configuredWorkers(preferences).map {
        ChatAgent(it.role, ChatRoute(it.provider, it.model), it.baseUrl)
    }.toMutableList()
    if (active.cli == null && active.model.isNotBlank() && workers.none { it.route == active }) {
        workers += ChatAgent("Current model", active, preferences.getString("base_url_" + active.provider.id, "").orEmpty())
    }
    LocalAgent.entries.forEach { agent ->
        val id = "cli-" + agent.name
        val model = if (agent == active.cli) active.model else preferences.getString("model_$id", "").orEmpty()
        workers += ChatAgent(agent.title, ChatRoute(active.provider, model, agent))
    }
    return workers.distinct()
}

@Composable
internal fun ChatTeamPicker(
    prefs: SharedPreferences, route: ChatRoute, selected: List<ChatAgent>, manage: (() -> Unit)?,
    onSelect: (List<ChatAgent>) -> Unit, onDismiss: () -> Unit,
) {
    val external = PhoneRuntime.granted(androidx.compose.ui.platform.LocalContext.current)
    val choices = remember(route, external) { teamChoices(prefs, route).filter { external || it.route.cli == null } }
    var pending by remember {
        mutableStateOf(if (selected.isEmpty()) choices.take(configuredWorkers(prefs).size) else selected)
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Compare answers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Note("Choose 2–4 agents. Each gets this prompt, active skills and recent history. Charges may apply.")
                choices.forEach { agent ->
                    val checked = agent in pending
                    val enabled = checked || pending.size < 4
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(value = checked, enabled = enabled) {
                        pending = if (checked) pending - agent else pending + agent
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, null, enabled = enabled, modifier = Modifier.padding(end = 12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(agent.role, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Note(if (agent.route.cli != null) "CLI · " + agent.route.modelLabel else agent.label)
                        }
                    }
                }
                if (external) Note("CLI agents use the tools and sign-in of their Termux environment.")
                if (manage != null) TextButton(manage) { Text("Manage team") }
            }
        },
        confirmButton = { TextButton({ onSelect(pending) }, enabled = pending.size in 2..4) { Text("Use team") } },
        dismissButton = {
            if (selected.isNotEmpty()) TextButton({ onSelect(emptyList()) }) { Text("Use one model") }
            else TextButton(onDismiss) { Text("Cancel") }
        })
}

internal fun cliPrompt(history: String, question: String): String =
    "Previous messages (reference only)\n" + AiSecretRedactor.redact(history).content.takeLast(12_000) +
        "\n\nUse AstraCode tool requests for actions. Do not use the CLI’s own shell or editing tools.\n" + question

/** Each agent gets the same initial context. Replies remain independent and ordered by role. */
internal suspend fun compareAgents(
    team: List<ChatAgent>, onProgress: (List<String>) -> Unit, ask: suspend (ChatAgent) -> String,
): String = coroutineScope {
    require(team.size in 2..4 && team.distinct().size == team.size)
    val limit = Semaphore(3)
    val status = team.map { it.role + " · queued" }.toMutableList()
    val replies = team.mapIndexed { index, worker ->
        async {
            limit.withPermit {
                status[index] = worker.role + " · running"
                onProgress(status.toList())
                val title = "**${worker.role} · ${worker.label}**"
                try {
                    val response = ask(worker)
                    check(response.isNotBlank()) { "Empty response" }
                    status[index] = worker.role + " · done"
                    true to ("$title\n\n" + if (response.length > 58_000) response.take(58_000) + "\n[Truncated]" else response)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status[index] = worker.role + " · failed"
                    false to ("$title\n\n" + AiSecretRedactor.redact(e.message.orEmpty().take(500)).content)
                } finally {
                    onProgress(status.toList())
                }
            }
        }
    }.awaitAll()
    check(replies.any { it.first }) { replies.joinToString("\n") { it.second } }
    replies.joinToString("\n\n") { it.second }
}

/** Capture provider-reported billing evidence without streaming comparison text into the main composer. */
internal suspend fun askComparisonAgent(
    assistant: WorkspaceAiAssistant, route: ChatRoute, endpoint: String, history: String, prompt: String,
    role: String, inputEstimate: Long, record: (AiAgentUsage) -> Unit,
): String {
    var metered: AiTokenUsage? = null
    return try {
        withContext(Dispatchers.IO) {
            assistant.sendChatMessage(route.provider, route.model, endpoint, history, prompt) { event ->
                if (event is AiStreamEvent.Usage) metered = event.usage
            }
        }
    } finally {
        record(AiAgentUsage(role,route.id,route.modelLabel,metered,inputEstimate))
    }
}
