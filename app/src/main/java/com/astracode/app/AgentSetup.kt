package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class AgentSetup(val label: String, val details: String) {
    DEBIAN("Install Debian", "Downloads a Debian filesystem with proot-distro in Termux. Install Linux from Toolchains first. This can use several hundred MB."),
    AGY("Install Antigravity", "Opens Debian in Termux, installs curl, certificates and less, then downloads Google’s CLI installer from antigravity.google. Review it in the terminal, press q and type INSTALL to run it. Linux CLI support depends on your device.")
}

@Composable
internal fun AgentInstaller() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<AgentSetup?>(null) }
    var message by remember { mutableStateOf("") }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        AgentSetup.entries.forEach { step ->
            TextButton({ selected = step }) { Text(step.label) }
        }
    }
    if (message.isNotBlank()) Note(message)
    selected?.let { step ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(step.label + "?") },
            text = { Text(step.details) },
            confirmButton = { TextButton({
                selected = null
                runCatching { PhoneRuntime.setup(context, step) }.onFailure { message = it.message.orEmpty() }
            }) { Text("Open Termux") } },
            dismissButton = { TextButton({ selected = null }) { Text("Cancel") } })
    }
}

internal fun agyModelIds(output: String): List<String> =
    Regex("""(?<![A-Za-z0-9_.-])[a-z][a-z0-9]*(?:-[a-z0-9]+(?:\.[0-9]+)?){1,16}(?![A-Za-z0-9_.-])""")
        .findAll(output).map { it.value }.filter { it.length in 4..128 && it.any(Char::isDigit) &&
            ('.' !in it || it.count { char -> char == '-' } >= 2) }
        .distinct().take(100).toList()

@Composable
internal fun AntigravityInfo(linux: Boolean, onModel: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    key(linux) {
        val scope = rememberCoroutineScope()
        var loading by remember { mutableStateOf(false) }
        var text by remember { mutableStateOf("") }
        var models by remember { mutableStateOf(emptyList<String>()) }
        fun fetch(usage: Boolean) {
            if (loading) return
            loading = true
            text = ""
            models = emptyList()
            scope.launch {
                try {
                    val result = PhoneRuntime.antigravityInfo(context, linux, usage)
                    if (!usage && onModel != null) models = agyModelIds(result)
                    if (models.isEmpty()) text = result.take(6000).ifBlank { "No data returned by agy" }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { text = e.message.orEmpty() }
                finally { loading = false }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ fetch(false) }, enabled = !loading) { Text("List models") }
            TextButton({ fetch(true) }, enabled = !loading) { Text("Quota") }
            if (text.isNotBlank() || models.isNotEmpty()) TextButton({ text = ""; models = emptyList() }) { Text("Hide") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (models.isNotEmpty() || text.isNotBlank()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                if (text.isNotBlank()) SelectionContainer { Note(text) }
                models.forEach { id ->
                    TextButton({ onModel?.invoke(id) }) { Text(id) }
                }
            }
        }
    }
}
