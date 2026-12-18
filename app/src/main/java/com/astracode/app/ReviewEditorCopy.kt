package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ReviewEditorCopy(
    project: String, storage: WorkspaceStorage, target: CopyTarget?, accept: (CopyChange) -> Boolean,
) {
    if (target == null) {
        Note("Open a saved project file to review edits from this copy.")
        return
    }
    key(project, target, storage) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf<CopyChange?>(null) }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        fun check(review: CopyChange?) {
            if (busy) return
            busy = true
            message = ""
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        EditorCopyIndex.verify(context.cacheDir, project, target, storage)
                    }
                    if (review == null) {
                        val edited = withContext(Dispatchers.IO) {
                            PhoneRuntime.readEditorCopy(context, project, target.path)
                        }
                        if (edited == target.text) message = "No changes"
                        else pending = CopyChange(project, target, edited)
                    } else if (!accept(review)) {
                        pending = null
                        message = "The editor changed or is busy. Check the file and retry."
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    pending = null
                    message = e.message ?: "Could not read the editor copy"
                } finally { busy = false }
            }
        }
        TextButton({ check(null) }, enabled = !busy, modifier = Modifier.testTag("review-editor-copy")) {
            Text("Review edits · " + target.path.substringAfterLast('/'))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotEmpty()) Note(message)
        pending?.let { change ->
            val (before, after) = remember(change) { change.review() }
            AlertDialog(
                onDismissRequest = { if (!busy) pending = null },
                title = { Text("Review edits") },
                text = {
                    Column {
                        Text(target.path, style = MaterialTheme.typography.labelMedium)
                        Note("Review the changed section. Applying it updates the editor and uses normal autosave.")
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp).padding(top = 8.dp)) {
                            item { SectionHeading("AstraCode") }
                            items(before.lines()) {
                                Text(it, color = MaterialTheme.colorScheme.error, fontFamily = FontFamily.Monospace)
                            }
                            item { SectionHeading("Code-server") }
                            items(after.lines()) {
                                Text(it, color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                },
                confirmButton = { TextButton({ check(change) }, enabled = !busy) { Text("Apply to editor") } },
                dismissButton = { TextButton({ pending = null }, enabled = !busy) { Text("Cancel") } },
            )
        }
    }
}
