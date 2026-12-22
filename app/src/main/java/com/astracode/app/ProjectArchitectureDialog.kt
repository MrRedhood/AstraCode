package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProjectArchitectureDialog(
    memory: ProjectArchitectureMemory, share: Boolean, change: (Boolean) -> Unit, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember(memory) { mutableStateOf<ProjectArchitecture?>(null) }
    var problem by remember(memory) { mutableStateOf("") }
    var busy by remember(memory) { mutableStateOf(true) }
    LaunchedEffect(memory) {
        try { snapshot = withContext(Dispatchers.IO) { memory.read() } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { problem = "Could not read the local architecture snapshot." }
        finally { busy = false }
    }
    AlertDialog(onDismissRequest = close,title = { Text("Project architecture memory") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note("Build-directory names and file counts, not source contents. The snapshot is kept privately on this device.")
            if (busy) Note("Loading the local architecture snapshot…")
            if (snapshot == null && !busy && problem.isEmpty())
                Note("Use Refresh architecture memory in Project health & dependencies to create it.")
            snapshot?.let { saved ->
                Note("Recorded " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.recordedAt)))
                saved.facts.forEach { fact -> Text(fact) }
            }
            Row(Modifier.toggleable(share,enabled = !busy && (snapshot != null || share),onValueChange = change)
                .testTag("include-architecture-memory"),verticalAlignment = Alignment.CenterVertically) {
                Checkbox(share,null,enabled = !busy && (snapshot != null || share))
                Text("Include these facts on relevant requests to the selected AI model")
            }
            if (snapshot != null) TextButton(onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { memory.remove() }
                        snapshot = null
                        change(false)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { problem = "Could not remove the local snapshot." }
                    finally { busy = false }
                }
            },enabled = !busy, modifier = Modifier.testTag("clear-architecture-memory")) { Text("Forget snapshot") }
            if (problem.isNotBlank()) Note(problem)
        }
    },confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
