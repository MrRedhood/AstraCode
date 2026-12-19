package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import java.text.DateFormat
import java.util.Date

/** Bind recovery to the original consent and destinations. Credentials never enter this data. */
internal class AgentSettings(
    private val provider: AiProvider,
    private val model: String,
    private val baseUrl: String,
    private val profile: AiAgentProfile,
    private val fallback: AiFallbackPolicy,
    private val models: Map<String, String>,
    private val urls: Map<String, String>,
    private val tools: Boolean,
    private val build: Boolean,
    private val terminal: Boolean,
    private val instruction: String,
) {
    val label: String get() = buildList {
        add((profile.providerOverride ?: provider).displayName + " · " + (profile.modelOverride ?: model))
        profile.workers.forEach { add(it.provider.displayName + " · " + it.model) }
        if (fallback.enabled) fallback.allowedProviderIds.sorted().forEach { add("Fallback · " + it) }
    }.distinct().joinToString("\n")

    fun signature(): String = SavedAgentRun.fingerprint(sequence {
        yield(provider.id)
        yield(model)
        yield(baseUrl)
        yield(profile.copy(workers = emptyList(), allowedToolNames = profile.allowedToolNames.toSortedSet()).toString())
        yield(profile.workers.size.toString())
        for (worker in profile.workers) {
            yield(worker.provider.id)
            yield(worker.model)
            yield(worker.role)
            yield(worker.baseUrl)
        }
        yield(tools.toString())
        yield(build.toString())
        yield(terminal.toString())
        yield(instruction)
        yield(fallback.enabled.toString())
        if (fallback.enabled) for (id in fallback.allowedProviderIds.sorted()) {
            yield(id)
            yield(models[id].orEmpty())
            yield(urls[id].orEmpty())
        }
    })
}

internal class AgentSaveSession(
    private val recovery: AiRecovery, private val workspace: String, private val thread: String,
    private val message: Long, private val task: String, private val objective: String,
    private val settings: AgentSettings, private val sources: String, restored: SavedAgentRun?,
) {
    @Volatile var latest: SavedAgentRun? = restored
        private set
    @Volatile var warning: String? = null
        private set

    @Synchronized fun update(progress: AiAgentCheckpoint) {
        if (warning != null) return
        try {
            val record = SavedAgentRun(thread, message, task, objective, settings.label, settings.signature(), sources, progress)
            recovery.save(workspace, record)
            latest = record
        } catch (_: Exception) {
            // A storage failure must not cost a completed answer or turn it into a failed task.
            warning = "Couldn’t save all progress. Recovery is limited to 768 KiB per run."
        }
    }

    fun reported() {
        val run = latest ?: return
        if (!run.checkpoint.finished || run.reported) return
        try {
            recovery.save(workspace, run.copy(reported = true))
        } catch (_: Exception) { warning = "Couldn’t update the saved run." }
    }
}

@Composable
internal fun AgentRecoveryCard(
    run: SavedAgentRun, allowResume: Boolean, onResume: () -> Unit, onForget: () -> Unit,
) {
    var inspect by remember(run) { mutableStateOf(false) }
    var remove by remember(run) { mutableStateOf(false) }
    val saved = run.checkpoint
    val count = saved.completed.size.toString() + "/" + saved.tasks.size
    val action = if (saved.finished) "Review" else "Resume"
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Saved run · $count complete", style = MaterialTheme.typography.labelLarge)
            Text(run.prompt, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton({ inspect = true }, Modifier.testTag("inspect-saved-run")) { Text(action) }
                TextButton({ remove = true }) { Text("Forget") }
            }
        }
    }
    if (inspect) {
        AlertDialog(onDismissRequest = { inspect = false }, title = { Text("$action saved run") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Note(DateFormat.getDateTimeInstance().format(Date(run.savedAt)))
                    Text(run.prompt)
                    Note(run.destination)
                    saved.tasks.forEach { task ->
                        Text((if (task.id in saved.completed) "Done" else "Pending") + " · " + task.title,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    Note(when {
                        !allowResume -> "Enable Split work across agents in Team first."
                        saved.finished -> "Reopens the proposal locally. No provider calls."
                        else -> "Only pending tasks will run. This shares the original context with the selected team again. Charges may apply."
                    })
                    var expanded by remember { mutableStateOf(false) }
                    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide context" else "Original instructions") }
                    if (expanded) Text(run.objective, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton({ inspect = false; onResume() }, enabled = allowResume) { Text(action) } },
            dismissButton = { TextButton({ inspect = false }) { Text("Cancel") } })
    }
    if (remove) AlertDialog(onDismissRequest = { remove = false },
        title = { Text("Forget saved progress?") },
        text = { Text("This removes the recovery copy. Your files and conversation stay unchanged.") },
        confirmButton = { TextButton({ remove = false; onForget() }) { Text("Forget") } },
        dismissButton = { TextButton({ remove = false }) { Text("Cancel") } })
}
