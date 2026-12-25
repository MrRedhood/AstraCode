package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ProjectSkillPicker(shelf: ExtensionShelf, scopeCurrent:()->Boolean={true},close: () -> Unit) {
    val latestScope by rememberUpdatedState(scopeCurrent)
    if(!scopeCurrent())return
    val options = shelf.installed.filter { it.skill != null }
    var selected by remember(shelf) { mutableStateOf(shelf.skills.map { it.id }.toSet()) }
    var expanded by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Project skills · " + selected.size + "/" + options.size) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Note("Chat and agents prioritize relevant instructions. Large selections include a directory for the Read skill tool.")
                Row {
                    TextButton({ selected = options.map { it.id }.toSet() },Modifier.testTag("select-all-skills")) { Text("Select all") }
                    TextButton({ selected = emptySet() }) { Text("Clear all") }
                }
                SkillActions(shelf,scopeCurrent={latestScope()})
                var query by remember { mutableStateOf("") }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find a skill") })
                options.filter { it.name.contains(query, true) }.forEach { item ->
                    val checked = item.id in selected
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("skill-" + item.id)
                            .toggleable(checked, role = Role.Checkbox) { add ->
                                selected = if (add) selected + item.id else selected - item.id
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null)
                            Spacer(Modifier.width(10.dp))
                            Text(item.name, style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton({ expanded = if (expanded == item.id) null else item.id }) {
                            Text(if (expanded == item.id) "Hide" else "Read")
                        }
                    }
                    if (expanded == item.id) Note(item.skill.orEmpty())
                }
                if (shelf.customized) TextButton({ if(latestScope()){shelf.setProjectSkills(null);close()} }) { Text("Use shared skills") }
            }
        },
        confirmButton = {
            TextButton({ if(latestScope()){shelf.setProjectSkills(selected);close()} }, Modifier.testTag("save-project-skills")) {
                Text("Use for project")
            }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
internal fun SkillActions(shelf: ExtensionShelf,scopeCurrent:()->Boolean={true}) {
    val latestScope by rememberUpdatedState(scopeCurrent)
    if(!scopeCurrent())return
    var github by remember { mutableStateOf<Boolean?>(null) }
    Row {
        TextButton({ if(latestScope())github = false },Modifier.testTag("new-skill")) { Text("Create skill") }
        TextButton({ if(latestScope())github = true },Modifier.testTag("github-skills")) { Text("From GitHub") }
    }
    github?.let { remote ->
        var title by remember { mutableStateOf("") }
        var value by remember { mutableStateOf("") }
        var message by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var done by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val close = { if (!busy) github = null }
        AlertDialog(onDismissRequest = close,
            title = { Text(if (remote) "Install from GitHub" else "Create skill") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (remote) Note("Reads SKILL.md on the default branch using your saved GitHub token if connected. Scripts and linked files are skipped.")
                    OutlinedTextField(title,{ title = it.take(240) },singleLine = true,enabled = !busy && !done,
                        label = { Text(if (remote) "owner/repo or repository URL" else "Skill name") })
                    OutlinedTextField(value,{ value = it.take(if (remote) 6000 else 8192) },enabled = !busy && !done,
                        minLines = if (remote) 1 else 5, label = { Text(if (remote) "Folders, paths or all" else "Instructions") })
                    if (remote) Note("Separate folders with commas or enter all. Up to 100 per import, 8,192 characters per skill.")
                    Note("Saved across projects. Review instructions before use.")
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (message.isNotBlank()) SelectionContainer { Text(message) }
                }
            },confirmButton = {
                if (done) TextButton(close) { Text("Done") }
                else TextButton({
                    if(latestScope()){
                        busy = true
                        scope.launch {
                            try {
                                if(latestScope()){
                                    message = shelf.addSkills(title,value,remote)
                                    done = true
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { message = e.message ?: "Unable to save skill" }
                            finally { busy = false }
                        }
                    }
                },enabled = !busy && title.isNotBlank() && value.isNotBlank()) { Text(if (remote) "Install" else "Save skill") }
            },dismissButton = { if (!done) TextButton(close,enabled = !busy) { Text("Cancel") } })
    }
}
