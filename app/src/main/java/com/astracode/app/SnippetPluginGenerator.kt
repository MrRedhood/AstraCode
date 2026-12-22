package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SnippetPluginGenerator(shelf: ExtensionShelf, close: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var template by remember { mutableStateOf(SnippetTemplate.KotlinTest) }
    var title by remember { mutableStateOf(template.title) }
    var prefix by remember { mutableStateOf(template.prefix) }
    var request by remember { mutableStateOf("") }
    var proposal by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<SnippetPluginDraft?>(null) }
    var pendingExport by remember { mutableStateOf<SnippetPluginDraft?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun choose(draft: SnippetPluginDraft) {
        template = draft.template
        title = draft.title
        prefix = draft.prefix
        preview = draft
        message = ""
    }
    fun prepare(block: () -> SnippetPluginDraft) {
        runCatching(block).onSuccess(::choose).onFailure { message = it.message ?: "Could not generate a preview." }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val source = pendingExport
        pendingExport = null
        if (uri != null && source != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter()
                        .use { it.write(source.artifact()) }
                }
                message = "Exported " + source.filename
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "Could not export snippet." }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("Snippet plugin generator") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note("Generate a VS Code–compatible snippet pack from safe templates. Proposals can pick a template, title and prefix only. No executable plugin, commands or model request runs here.")
            OutlinedTextField(request, { request = it.take(160) }, label = { Text("Describe a snippet (offline)") },
                placeholder = { Text("Kotlin JUnit test") }, modifier = Modifier.fillMaxWidth().testTag("snippet-local-request"))
            TextButton(onClick = { prepare { SnippetPluginDraft.fromLocalRequest(request) } },
                enabled = !busy && request.isNotBlank()) { Text("Find template") }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SnippetTemplate.entries.forEach { entry ->
                    FilterChip(selected = entry == template, onClick = { choose(SnippetPluginDraft(entry)) }, label = { Text(entry.title) })
                }
            }
            OutlinedTextField(title, { title = it.take(48); preview = null }, singleLine = true,
                label = { Text("Snippet title") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(prefix, { prefix = it.take(24); preview = null }, singleLine = true,
                label = { Text("Trigger prefix") }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { prepare { SnippetPluginDraft(template, title, prefix) } }, enabled = !busy) { Text("Preview plugin") }
            TextButton(onClick = {
                val ids = SnippetTemplate.entries.joinToString { it.name }
                clipboard.setText(AnnotatedString("Pick the closest snippet template: $ids. Return only a JSON object with " +
                    "template (one of these IDs), title (48 characters maximum), prefix (letters, numbers, hyphen or underscore, begin with a letter). " +
                    "Do not generate a body or commands. Request: " + com.astracode.connectors.AiSecretRedactor.redact(request).content))
                message = "Copied a proposal prompt. Paste it into a model only if you want to use one."
            }) { Text("Copy optional model prompt") }
            OutlinedTextField(proposal, { proposal = it.take(800) }, label = { Text("Paste optional JSON proposal") },
                maxLines = 3, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { prepare { SnippetPluginDraft.fromProposal(proposal) } },
                enabled = !busy && proposal.isNotBlank()) { Text("Validate proposal") }
            preview?.let { draft ->
                Text(draft.filename, style = MaterialTheme.typography.titleSmall)
                SelectionContainer {
                    Text(draft.template.body.joinToString("\n"), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall)
                }
                Note("Install saves the pack. Turn it on separately in Extensions, then explicitly insert a snippet in the editor.")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        pendingExport = draft
                        export.launch(draft.filename)
                    }, enabled = !busy && pendingExport == null) { Text("Export file") }
                    TextButton(onClick = {
                        busy = true
                        scope.launch {
                            try {
                                shelf.installGenerated(draft, context.cacheDir)
                                message = "Installed " + draft.filename + ". Enable the pack in Extensions."
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { message = failure.message ?: "Could not install." }
                            finally { busy = false }
                        }
                    }, enabled = !busy, modifier = Modifier.testTag("install-generated-snippet")) { Text("Install pack") }
                }
            }
            if (message.isNotBlank()) Note(message)
        }
    }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("Close") } })
}
