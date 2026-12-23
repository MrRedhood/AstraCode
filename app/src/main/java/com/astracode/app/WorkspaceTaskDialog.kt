package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiWorkspaceTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WorkspaceTaskDialog(
    workspaceId: String,
    store: AiConversationStore,
    revision: Int,
    onDismiss: () -> Unit,
    onDraft: (String) -> Unit,
    initialTask:AiWorkspaceTask?=null,
) {
    val scope = rememberCoroutineScope()
    var tasks by remember(workspaceId) { mutableStateOf<List<AiWorkspaceTask>?>(initialTask?.let{listOf(it)}) }
    var failure by remember(workspaceId) { mutableStateOf(false) }
    var saving by remember(workspaceId) { mutableStateOf(false) }
    var confirm by remember(workspaceId) { mutableStateOf<AiWorkspaceTask?>(null) }
    suspend fun refresh() {
        tasks = withContext(Dispatchers.IO) { store.loadWorkspaceTasks(workspaceId) }
    }
    LaunchedEffect(workspaceId, revision,initialTask?.id) {
        // A seed was returned only after the insert transaction committed. Show it while
        // refreshing every saved task from the authoritative database.
        initialTask?.let{saved->if(tasks.orEmpty().none{it.id==saved.id})tasks=listOf(saved)+tasks.orEmpty()}
        try { refresh();failure=false }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failure = true }
    }
    fun mutate(operation: () -> Boolean) {
        if (saving) return
        saving = true
        failure = false
        scope.launch {
            try {
                check(withContext(Dispatchers.IO) { operation() })
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            } finally {
                saving = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Project tasks") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failure) Text("Couldn’t read or update tasks.", color = MaterialTheme.colorScheme.error)
                val current = tasks
                if (current == null && !failure) Text("Loading tasks…")
                if (current?.isEmpty() == true) Text("Use a chat message’s menu to save a task.")
                if (!current.isNullOrEmpty()) LazyColumn(Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(current, key = AiWorkspaceTask::id) { task ->
                        Text(task.body, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            color = if (task.completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        Row {
                            TextButton(enabled = !saving, onClick = {
                                mutate { store.setWorkspaceTaskCompleted(workspaceId, task.id, !task.completed) }
                            }) { Text(if (task.completed) "Reopen" else "Done") }
                            TextButton(enabled = !saving, onClick = { onDraft(task.body) }) { Text("Draft") }
                            TextButton(enabled = !saving, onClick = { confirm = task }) { Text("Remove") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
    confirm?.let { task ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Remove this task?") },
            text = { Text("The original conversation will not change.") },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                confirm = null
                mutate { store.deleteWorkspaceTask(workspaceId, task.id) }
            }) { Text("Remove") } },
        )
    }
}
