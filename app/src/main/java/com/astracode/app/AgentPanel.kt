package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun AgentPanel(workspace: String, prefs: SharedPreferences, shelf: ExtensionShelf, access: ChatAccess) {
    val library = shelf.library
    val scope = rememberCoroutineScope()
    val gate = remember { ToolGate() }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AgentRecipe?>(null) }
    var capabilityRevision by remember { mutableStateOf(0) }
    var create by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AgentRecipe?>(null) }
    var versions by remember { mutableStateOf<AgentRecipe?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    OutlinedButton({ expanded = !expanded },Modifier.fillMaxWidth().testTag("local-agents")) {
        Text(if (expanded) "Hide local agents" else "Local agents · " + library.agents.size)
    }
    if (expanded) {
        Note("Run without a model. Web and package tools need a connection. Chat tool permissions apply.")
        TextButton({ create = true }) { Text("Create agent") }
        OutlinedTextField(query,{ query = it },Modifier.fillMaxWidth(),singleLine = true,label = { Text("Find an agent") })
        library.agents.filter { it.name.contains(query,true) || it.purpose.contains(query,true) }.forEach { agent ->
            ActionRow(agent.name,agent.purpose,{
                if (job == null) {
                    selected = agent
                    input = ""
                    status = "Ready"
                    output = ""
                }
            })
        }
    }
    if (create) AgentEditor(library) { create = false }
    editing?.let { edit -> AgentEditor(library, edit) { editing = null } }
    versions?.let { agent -> AgentVersions(library, agent) { versions = null } }
    selected?.let { agent ->
        val enabledCapabilities = availableTools(prefs, workspace, ChatTool.entries.filter {
            it != ChatTool.INSTALL || access.developer
        })
        val policy = ChatPermissions.read(prefs, workspace)
        val trustedCaps = remember(agent, capabilityRevision) { library.automatic(agent) }
        val capabilities = agentToolCapabilities(agent,input,enabledCapabilities,policy,trustedCaps,shelf.skills)
        val close = { if (job == null) selected = null }
        AlertDialog(onDismissRequest = close,title = { Text(agent.name) },text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Note(agent.purpose)
                Text(agent.recipe,fontFamily = FontFamily.Monospace,style = MaterialTheme.typography.bodySmall)
                if ("{input}" in agent.recipe || agent.name == "Planner") {
                    OutlinedTextField(input,{ input = it.take(6000) },Modifier.fillMaxWidth(),enabled = job == null,
                        label = { Text("Task input") })
                }
                if ("TERMINAL" in agent.recipe) Note("Folder · " + access.directory)
                if (agent !in specialists && job == null) {
                    var trusted by remember(agent) { mutableStateOf(library.automatic(agent)) }
                    Note("Only trust reviewed recipes. Otherwise every step asks for approval.")
                    Row {
                        Checkbox(trusted, { value ->
                            runCatching { library.trust(agent, value) }.onSuccess { trusted = value; capabilityRevision++ }
                                .onFailure { status = it.message ?: "Could not change approval" }
                        })
                        Text("Use project permissions for this revision")
                    }
                    TextButton({ selected = null; editing = agent }) { Text("Edit agent") }
                    TextButton({ selected = null; versions = agent }) { Text("Version history") }
                    var confirming by remember(agent) { mutableStateOf(false) }
                    TextButton({
                        if (confirming) {
                            runCatching { library.remove(agent) }.onSuccess { selected = null }
                                .onFailure { status = it.message ?: "Could not remove agent" }
                        } else confirming = true
                    }) { Text(if (confirming) "Confirm removal" else "Remove agent") }
                }
                if (capabilities.isNotEmpty()) {
                    Text("Tool capabilities", style = MaterialTheme.typography.titleSmall)
                    capabilities.forEach { capability ->
                        Text(capability.tool.label + " · " + capability.availability.label, style = MaterialTheme.typography.bodySmall)
                        capability.skill?.let { name ->
                            Note(name + if (capability.selectedSkill) " · selected in this workspace" else " · unavailable in this workspace")
                        }
                    }
                    if (ChatTool.AGENT !in enabledCapabilities) Note("Enable Run agent in Chat tools to use this recipe.")
                    Note("Local recipes use the workspace tool and skill permissions. Command and external service success still depend on availability.")
                }
                if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(status,style = MaterialTheme.typography.labelLarge)
                if (output.isNotBlank()) SelectionContainer {
                    Text(output,fontFamily = FontFamily.Monospace,style = MaterialTheme.typography.bodySmall)
                }
            }
        },confirmButton = {
            if (job != null) TextButton({ job?.cancel() }) { Text("Stop") }
            else TextButton({
                val enabled = availableTools(prefs,workspace,ChatTool.entries.filter {
                    it != ChatTool.INSTALL || access.developer
                })
                val session = ToolSession(enabled,agent.name,access,gate::review,{},ChatPermissions.read(prefs,workspace),{ status = it })
                val task = scope.launch(start = CoroutineStart.LAZY) {
                    output = ""
                    try {
                        val result = session.run(ToolCall(ChatTool.AGENT,agent.name,input))
                        status = when (result?.ok) {
                            true -> "Completed · Ready"
                            false -> "Failed · Ready"
                            null -> "Declined · Ready"
                        }
                        output = result?.text.orEmpty()
                    } catch (e: CancellationException) {
                        status = "Stopped · Ready"
                        throw e
                    } finally { job = null }
                }
                job = task
                task.start()
            },Modifier.testTag("run-local-agent")) { Text(if (output.isEmpty()) "Run" else "Run again") }
        },dismissButton = { TextButton(close,enabled = job == null) { Text("Close") } })
    }
    gate.pending?.let { key(it) { ReviewTool(it) } }
}

@Composable
private fun AgentEditor(library: AgentLibrary, edit: AgentRecipe? = null, close: () -> Unit) {
    var title by remember(edit) { mutableStateOf(edit?.name.orEmpty()) }
    var purpose by remember(edit) { mutableStateOf(edit?.purpose.orEmpty()) }
    var steps by remember(edit) { mutableStateOf(edit?.recipe.orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close,title = { Text(if (edit == null) "Create agent" else "Edit agent") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title,{ title = it.take(48) },label = { Text("Agent name") },singleLine = true,enabled = edit == null)
            OutlinedTextField(purpose,{ purpose = it.take(160) },label = { Text("Description") },singleLine = true)
            OutlinedTextField(steps,{ steps = it.take(4000) },label = { Text("Steps") },minLines = 3,
                placeholder = { Text("LIST\nREAD {input}") })
            Note("One tool per line, up to six steps. Use {input} for the task value. Example\nCREATE notes.txt => {input}")
            Note("Available tools · " + recipeTools.joinToString { it.name })
            Note("Commands can modify files and use the network. Saved agents are available across projects.")
            if (error.isNotBlank()) Text(error,color = MaterialTheme.colorScheme.error)
        }
    },confirmButton = {
        TextButton({
            runCatching { library.save(title,purpose + "\n" + steps,replace = edit) }
                .onSuccess { close() }.onFailure { error = it.message ?: "Invalid agent" }
        },enabled = title.isNotBlank() && purpose.isNotBlank() && steps.isNotBlank()) { Text("Save agent") }
    },dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
private fun AgentVersions(library: AgentLibrary, agent: AgentRecipe, close: () -> Unit) {
    val versions = remember(agent) { library.history(agent) }
    var picked by remember(agent) { mutableStateOf<AgentRecipe?>(null) }
    var error by remember(agent) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Agent version history") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (versions.isEmpty()) Text("No earlier versions saved.")
                versions.forEachIndexed { i, version ->
                    TextButton(onClick = { picked = version }) { Text("Previous version ${i + 1}: ${version.purpose}") }
                }
                picked?.let {
                    Text("Current", style = MaterialTheme.typography.labelLarge)
                    Text(agent.purpose + "\n" + agent.recipe, fontFamily = FontFamily.Monospace)
                    Text("Selected version", style = MaterialTheme.typography.labelLarge)
                    Text(it.purpose + "\n" + it.recipe, fontFamily = FontFamily.Monospace)
                    Note("Restoring does not run tools or reinstate old approvals.")
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            picked?.let { version ->
                TextButton(onClick = {
                    runCatching { library.restore(agent, version) }.onSuccess { close() }
                        .onFailure { error = it.message ?: "Could not restore version" }
                }) { Text("Restore version") }
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Close") } },
    )
}
