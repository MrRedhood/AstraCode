package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProjectDecisionDialog(
    memory: ProjectDecisionMemory,
    includeInPrompts: Boolean,
    onInclude: (Boolean) -> Unit,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var saved by remember(memory) { mutableStateOf<List<ProjectDecision>>(emptyList()) }
    var input by remember(memory) { mutableStateOf("") }
    var error by remember(memory) { mutableStateOf("") }
    var busy by remember(memory) { mutableStateOf(false) }
    suspend fun refresh() { saved = withContext(Dispatchers.IO) { memory.list() } }
    LaunchedEffect(memory) {
        try { refresh() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "Couldn’t read project decisions." }
    }
    fun update(clear: Boolean = false, op: () -> Unit) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { op() }
                refresh()
                if (clear) input = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                error = problem.message ?: "Couldn’t save project decisions."
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("Project decisions") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Decisions are stored locally in this project. Only relevant excerpts are sent to the selected model if you enable them.")
            Row {
                Checkbox(checked = includeInPrompts, onCheckedChange = onInclude)
                Text("Include relevant decisions in AI prompts")
            }
            OutlinedTextField(input, { input = it.take(1_600) }, enabled = !busy, label = { Text("Add a decision") })
            TextButton(enabled = input.isNotBlank() && !busy, onClick = {
                val decision = input
                update(clear = true) { memory.save(decision) }
            }) { Text("Save decision") }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            LazyColumn(Modifier.heightIn(max = 220.dp)) {
                items(saved, key = ProjectDecision::id) { decision ->
                    Text(decision.text)
                    TextButton(enabled = !busy, onClick = { update { memory.remove(decision.id) } }) { Text("Forget decision") }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
