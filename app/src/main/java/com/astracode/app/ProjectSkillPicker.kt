package com.astracode.app

import androidx.compose.foundation.layout.*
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
internal fun ProjectSkillPicker(shelf: ExtensionShelf, close: () -> Unit) {
    val options = shelf.installed.filter { it.skill != null }
    var selected by remember(shelf, options) { mutableStateOf(shelf.skills.map { it.id }.toSet()) }
    var expanded by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Project skills · " + selected.size + "/3") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Note("Selected instructions go to chat and workspace agents in this project.")
                options.forEach { item ->
                    val checked = item.id in selected
                    val available = checked || selected.size < 3
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("skill-" + item.id)
                            .toggleable(checked, enabled = available, role = Role.Checkbox) { add ->
                                selected = if (add) selected + item.id else selected - item.id
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null, enabled = available)
                            Spacer(Modifier.width(10.dp))
                            Text(item.name, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (available) 1f else 0.5f))
                        }
                        TextButton({ expanded = if (expanded == item.id) null else item.id }) {
                            Text(if (expanded == item.id) "Hide" else "Read")
                        }
                    }
                    if (expanded == item.id) Note(item.skill.orEmpty())
                }
                if (shelf.customized) TextButton({ shelf.setProjectSkills(null); close() }) { Text("Use shared skills") }
            }
        },
        confirmButton = {
            TextButton({ shelf.setProjectSkills(selected); close() }, Modifier.testTag("save-project-skills")) {
                Text("Use for project")
            }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}
