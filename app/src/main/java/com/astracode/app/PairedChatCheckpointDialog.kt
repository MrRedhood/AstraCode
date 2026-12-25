package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiConversationThread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun PairedChatCheckpointDialog(
    checkpoints: PairedChatCheckpoints, store: AiConversationStore,
    active: AiConversationThread?, activeMessage: Long?,
    openBranch: (AiConversationThread) -> Unit, scopeCurrent:()->Boolean={true},close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestScope by rememberUpdatedState(scopeCurrent)
    var saved by remember(checkpoints) { mutableStateOf<PairedChatCheckpoint?>(null) }
    var preview by remember(checkpoints) { mutableStateOf<PairedChatRestore?>(null) }
    var recoverLater by remember(checkpoints) { mutableStateOf(false) }
    var busy by remember(checkpoints) { mutableStateOf(true) }
    var message by remember(checkpoints) { mutableStateOf("") }
    var replacing by remember(checkpoints) { mutableStateOf(false) }
    var pending by remember(checkpoints) { mutableStateOf(false) }
    var page by remember(checkpoints) { mutableIntStateOf(0) }
    var expandedPath by remember(checkpoints) { mutableStateOf<String?>(null) }
    LaunchedEffect(checkpoints) {
        try {
            if(latestScope()){
                val loaded=checkpoints.read()
                val interrupted=checkpoints.hasPendingRestore()
                if(latestScope()){saved=loaded;pending=interrupted}
            }
        }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message = "Could not read the local checkpoint." }
        finally { busy = false }
    }
    fun operate(task: suspend () -> Unit) {
        if (busy||!latestScope()) return
        busy = true
        message = ""
        scope.launch {
            try { if(latestScope())task() }
            catch (cancel: CancellationException) { throw cancel }
            catch (problem: Exception) {
                message = cleaned(problem.message ?: "Checkpoint operation failed.").take(240)
                if(latestScope())pending = runCatching { checkpoints.hasPendingRestore() }.getOrDefault(pending)
            }
            finally { busy = false }
        }
    }
    if(!scopeCurrent())return
    val plan = preview
    val marker = saved
    AlertDialog(onDismissRequest = { if (!busy) close() },title = { Text("Chat and source checkpoint") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note("Store one private project checkpoint and a conversation point. Only eligible saved text files are included, not binaries or open drafts.")
            if (busy) Note("Working with the local checkpoint…")
            if (message.isNotBlank()) Note(message)
            if (pending) {
                Note("A paired restore was interrupted. Finishing opens the chat branch only if the expected source state can be verified.")
                TextButton(onClick = { operate { openBranch(checkpoints.resumeRestore(store)) } },enabled = !busy) {
                    Text("Finish interrupted restore")
                }
                TextButton(onClick = { operate {
                    checkpoints.discardRestore()
                    pending = false
                    preview = null
                    message = "Interrupted restore record removed. No source files changed by this action."
                } },enabled = !busy) { Text("Discard interrupted restore record") }
            } else if (marker == null) {
                if (!busy) Note("No checkpoint saved in this project.")
            } else {
                Text(marker.title.ifBlank { "Saved chat checkpoint" })
                Note("Saved " + DateFormat.getDateTimeInstance().format(Date(marker.at)) + " · " + marker.fileCount + " source files")
                if (plan == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(recoverLater,{ recoverLater = it },enabled = !busy)
                        Text("Move eligible source files added later to Recovery")
                    }
                    TextButton(onClick = { operate {
                        preview = checkpoints.preview(marker,recoverLater)
                        page = 0
                        expandedPath = null
                    } },
                        enabled = !busy,modifier = Modifier.testTag("preview-paired-checkpoint")) { Text("Review restore") }
                    TextButton(onClick = { operate {
                        check(checkpoints.remove(marker.revision)) { "Checkpoint changed. Reopen the dialog." }
                        saved = null
                        message = "Saved checkpoint removed."
                    } },enabled = !busy) { Text("Forget checkpoint") }
                } else {
                    Note("Restoring makes a new chat branch, not a Git branch. The current conversation stays intact.")
                    if (plan.preservedLaterPaths > 0) Note(plan.preservedLaterPaths.toString() + " newer source files will remain.")
                    if (plan.edits.isEmpty()) Note("No source edits needed.")
                    else {
                        val removal = plan.edits.count { it.after == null }
                        Note(plan.edits.size.toString() + " source changes · " + removal + " will move to Recovery")
                        val visible = plan.edits.drop(page*20).take(20)
                        Note("Showing paths " + (page*20+1) + " to " + (page*20+visible.size) + " of " + plan.edits.size)
                        visible.forEach { edit ->
                            val action = when {
                                edit.after == null -> "Move to Recovery"
                                edit.before == null -> "Re-create file"
                                else -> "Restore file"
                            }
                            TextButton(onClick = { expandedPath = if (expandedPath == edit.path) null else edit.path }) {
                                Text(action + " · " + edit.path)
                            }
                            if (expandedPath == edit.path) {
                                Note("This is a bounded diff excerpt; the operation affects the entire listed file.")
                                Text(edit.diff())
                            }
                        }
                        if (plan.edits.size > 20) Row {
                            TextButton(onClick = { page--; expandedPath = null },enabled = page > 0) { Text("Previous paths") }
                            TextButton(onClick = { page++; expandedPath = null },enabled = (page+1)*20 < plan.edits.size) { Text("Next paths") }
                        }
                    }
                    TextButton(onClick = { preview = null },enabled = !busy) { Text("Back to checkpoint") }
                }
            }
            if (!pending && active != null && activeMessage != null && plan == null) {
                val canSave = marker == null || replacing
                TextButton(onClick = {
                    if (!canSave) replacing = true else operate {
                        saved = checkpoints.create(store,active,activeMessage)
                        replacing = false
                        message = "Chat point and saved source captured locally."
                    }
                },enabled = !busy,modifier = Modifier.testTag("save-paired-checkpoint")) {
                    Text(if (marker == null) "Save chat and source" else if (replacing) "Confirm replacing saved checkpoint" else "Replace saved checkpoint")
                }
            }
        }
    },confirmButton = {
        if (plan != null && !pending) TextButton(onClick = { operate { openBranch(checkpoints.restore(store,plan)) } },
            enabled = !busy,modifier = Modifier.testTag("restore-paired-checkpoint")) { Text("Restore " + plan.edits.size + " changes and open chat branch") }
        else TextButton(onClick = close,enabled = !busy) { Text("Close") }
    },dismissButton = { if (plan != null) TextButton(onClick = close,enabled = !busy) { Text("Cancel") } })
}
