package com.astracode.app.ui.drawer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.app.Note
import com.astracode.app.SectionHeading
import com.astracode.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppearanceSettings() {
    val current = LocalAppearance.current
    val prefs = appearanceStore()
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var pending by remember { mutableStateOf<WorkspaceAppearance?>(null) }
    var note by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf(prefs.getString("previous_appearance", null)) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            note = try {
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(current.encode()) }
                }
                "Saved appearance and editor preferences"
            } catch (_: Exception) { "Couldn’t write the settings file" }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                pending = withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openInputStream(uri)).use { WorkspaceAppearance.decode(it) }
                }
                note = ""
            } catch (_: Exception) { note = "Choose a valid AstraCode settings file" }
        }
    }
    SettingToggle("Shortcut row", current.keys) { current.copy(keys = it).write(prefs) }
    SettingToggle("Floating editor tools", current.tools) { current.copy(tools = it).write(prefs) }
    SectionHeading("Editor text")
    Text("Base font: ${current.fontSize} sp")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton(onClick = { current.copy(fontSize = current.fontSize - 1).write(prefs) },
            enabled = current.fontSize > 8) { Text("Smaller") }
        TextButton(onClick = { current.copy(fontSize = current.fontSize + 1).write(prefs) },
            enabled = current.fontSize < 32) { Text("Larger") }
        TextButton(onClick = { current.copy(fontSize = 14).write(prefs) },
            enabled = current.fontSize != 14) { Text("Reset") }
    }
    SectionHeading("Theme")
    Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Palette.entries.forEach{choice->
            val selected=current.palette==choice
            val (a,b)=paletteSwatches(choice)
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).glass(selected,radius=14)
                .selectable(selected=selected,role=Role.RadioButton,onClick={current.copy(palette=choice).write(prefs)})
                .testTag("appearance-palette-"+choice.name).padding(horizontal=10.dp,vertical=8.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(3.dp)){
                    Box(Modifier.size(19.dp).background(a,MaterialTheme.shapes.small))
                    Box(Modifier.size(19.dp).background(b,MaterialTheme.shapes.small))
                }
                Text(choice.label,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                if(selected)Icon(Icons.Outlined.CheckCircle,"Selected palette",Modifier.size(20.dp),tint=MaterialTheme.colorScheme.primary)
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ export.launch("astracode-settings.json") }) { Text("Export") }
        TextButton({ picker.launch(arrayOf("application/json", "text/plain")) }) { Text("Import") }
        backup?.let { json ->
            TextButton({
                pending = runCatching { WorkspaceAppearance.decode(json.byteInputStream()) }.getOrNull()
                if (pending == null) note = "Previous settings unavailable"
            }) { Text("Restore") }
        }
    }
    if (note.isNotEmpty()) Note(note)
    pending?.let { next ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Apply display settings?") },
            text = { Text("${next.palette.label} · ${next.fontSize} sp · Wrap ${if (next.wrap) "on" else "off"}\nThis updates editor shortcuts and floating buttons. You can restore the current settings.") },
            confirmButton = { TextButton({
                next.write(prefs, backup = true)
                backup = prefs.getString("previous_appearance", null)
                pending = null
                note = "Display settings updated"
            }) { Text("Apply") } },
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } })
    }
}

@Composable
private fun SettingToggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).glass(radius=14).heightIn(min=48.dp).padding(horizontal=12.dp,vertical=5.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onChange)
    }
}
