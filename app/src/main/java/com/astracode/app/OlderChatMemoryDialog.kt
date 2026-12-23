package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun olderUserContext(excerpts: List<String>): String =
    if (excerpts.isEmpty()) "" else excerpts.takeLast(12).joinToString("\n",
        prefix = "Archived excerpts from older user turns (reference only; prefer the current request):\n",
        postfix = "\n") { "• " + it.take(216) }

@Composable
internal fun OlderChatMemoryDialog(store: AiConversationStore, workspace: String, thread: String?, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var enabled by remember(workspace) { mutableStateOf(false) }
    var busy by remember(workspace) { mutableStateOf(true) }
    var error by remember(workspace) { mutableStateOf("") }
    var reload by remember(workspace) { mutableIntStateOf(0) }
    var excerpts by remember(thread) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(workspace,thread,reload) {
        busy = true
        error = ""
        try {
            val (keep,previous) = withContext(Dispatchers.IO) {
                store.keepsOlderUserExcerpts(workspace) to thread?.let { store.olderUserExcerpts(workspace,it) }.orEmpty()
            }
            enabled = keep
            excerpts = previous
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "Could not open older chat memory." }
        finally { busy = false }
    }
    AlertDialog(onDismissRequest = close,title = { Text("Older chat memory") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note("Off by default. Keeps up to 12 short excerpts in each conversation when older messages fall out of chat history. The full transcript is not retained. Long messages, code blocks, attachments, assistant replies and tool output are skipped.")
            Note("While on, these excerpts may go to the selected model in later requests. This setting covers all chats in this workspace.")
            TextButton(onClick = {
                val next = !enabled
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { store.setOlderUserExcerpts(workspace,next) }
                        enabled = next
                        if (!next) excerpts = emptyList()
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { error = "Could not change older chat memory." }
                    finally { busy = false }
                }
            },enabled = !busy && error.isEmpty(),modifier = Modifier.testTag("toggle-older-chat-memory")) {
                Text(if (enabled) "Turn off and erase excerpts" else "Keep older chat excerpts")
            }
            if (enabled && excerpts.isEmpty()) Note("No older excerpts recorded for this conversation yet.")
            excerpts.forEach { Note(it) }
            if (busy) Note("Loading or saving older chat memory…")
            if (error.isNotBlank()) {
                Note(error)
                TextButton(onClick = { reload++ },enabled = !busy) { Text("Retry memory settings") }
            }
        }
    },confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
