package com.astracode.app

import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.AiWorker
import com.astracode.connectors.WorkspaceAiAssistant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Each agent gets the same initial context. Replies remain independent and ordered by role. */
internal suspend fun compareAgents(
    assistant: WorkspaceAiAssistant, team: List<AiWorker>, history: String, prompt: String,
    onProgress: (List<String>) -> Unit,
): String = coroutineScope {
    require(team.size in 2..4)
    val limit = Semaphore(3)
    val status = team.map { it.role + " · queued" }.toMutableList()
    val reference = AiSecretRedactor.redact(history).content
    val replies = team.mapIndexed { index, worker ->
        async {
            limit.withPermit {
                status[index] = worker.role + " · running"
                onProgress(status.toList())
                val title = "**${worker.role} · ${worker.provider.displayName} / ${worker.model}**"
                try {
                    val response = withContext(Dispatchers.IO) {
                        assistant.sendChatMessage(worker.provider, worker.model, worker.baseUrl, reference,
                            "Respond as ${worker.role}.\n$prompt")
                    }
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
