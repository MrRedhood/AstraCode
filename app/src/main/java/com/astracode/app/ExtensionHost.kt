package com.astracode.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun ExtensionHost(
    project: String?, storage: com.astracode.filesystem.WorkspaceStorage, target: CopyTarget?,
    onApplyCopy: (CopyChange) -> Boolean, onCopy: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var extensionId by remember { mutableStateOf("") }
    var installing by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf(false) }
    var installed by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var message by remember { mutableStateOf("") }
    SectionHeading("VS Code extensions")
    Note("Install Python and code-server in Toolchains. Compatible extensions run in Termux on a separate workspace copy.")
    OutlinedButton(onCopy, Modifier.fillMaxWidth()) { Text("Copy project to Termux") }
    if (project != null) {
        ActionRow("Start code-server", "~/AstraCode/$project", {
            runCatching { PhoneRuntime.startEditor(context, project) }
                .onFailure { message = it.message.orEmpty() }
        })
        ReviewEditorCopy(project, storage, target, onApplyCopy)
        Note("Use the code-server password from Termux. Press Ctrl+C in that session to stop the server.")
        TextButton({
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080"))) }
                .onFailure { message = it.message.orEmpty() }
        }) { Text("Open local editor") }
    }
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide catalog" else "Install from Open VSX") }
    if (expanded) {
        listOf("Prettier" to "esbenp.prettier-vscode", "YAML" to "redhat.vscode-yaml",
            "Even Better TOML" to "tamasfe.even-better-toml", "ESLint" to "dbaeumer.vscode-eslint"
        ).forEach { (label, id) ->
            ActionRow(label, id, { if (!installing) confirmation = id })
        }
        OutlinedTextField(extensionId, { extensionId = it.trim() }, Modifier.fillMaxWidth(),
            label = { Text("publisher.extension") }, singleLine = true)
        OutlinedButton({ confirmation = extensionId }, enabled = !installing && extensionId.isNotBlank()) { Text("Install by ID") }
    }
    TextButton({
        if (installed != null) installed = null else {
            installing = true
            message = ""
            scope.launch {
                try { installed = PhoneRuntime.installedExtensions(context) }
                catch (e: Exception) { message = e.message ?: "Couldn’t read installed extensions" }
                finally { installing = false }
            }
        }
    }, enabled = !installing) {
        Text(if (installed == null) "Installed extensions" else "Hide installed extensions")
    }
    installed?.let { entries ->
        if (entries.isEmpty()) Note("No extensions reported by code-server")
        entries.forEach { (id, version) ->
            ActionRow(id, "v$version", { if (!installing) { remove = true; confirmation = id } }) {
                Text("Uninstall", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (installing) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) Note(message)
    confirmation?.let { id ->
        val action = if (remove) "Uninstall" else "Install"
        val dismiss = { confirmation = null; remove = false }
        AlertDialog(onDismissRequest = dismiss, title = { Text("$action $id?") },
            text = { Text(if (remove) "This removes the extension from code-server for all your Termux projects."
                else "This uses the code-server registry in Termux. Extensions run with Termux permissions and can read its files and use the network. Only install trusted publishers.") },
            confirmButton = { TextButton({
                val removing = remove
                dismiss()
                installing = true
                message = ""
                scope.launch {
                    try {
                        message = PhoneRuntime.changeExtension(context, id, removing).takeLast(500)
                            .ifBlank { if (removing) "Uninstalled $id" else "Installed $id" }
                        installed = null
                    } catch (e: Exception) { message = e.message ?: "Extension change failed" }
                    finally { installing = false }
                }
            }) { Text(action) } },
            dismissButton = { TextButton(dismiss) { Text("Cancel") } })
    }
}
