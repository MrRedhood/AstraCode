package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.app.storage.RecoveryCopyInventory
import com.astracode.app.storage.SafWorkspaceStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** The recovery panel deliberately cannot delete, replace, or open backups.
 * Explicit review shows only currently observed provider metadata. */
@Composable
internal fun ExternalRecoveryCopies(storage: SafWorkspaceStorage) {
    var request by remember(storage) { mutableStateOf(0) }
    var loading by remember(storage) { mutableStateOf(false) }
    var inventory by remember(storage) { mutableStateOf<RecoveryCopyInventory?>(null) }
    var error by remember(storage) { mutableStateOf("") }
    var page by remember(storage) { mutableStateOf(0) }
    val pageSize = 20

    LaunchedEffect(storage, request) {
        if (request == 0) return@LaunchedEffect
        loading = true
        inventory = null
        page = 0
        error = ""
        try {
            inventory = runInterruptible(Dispatchers.IO) { storage.listRecoveryCopies() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "Could not inspect recovery copies. Check folder access and try again."
        } finally {
            loading = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Earlier save copies", style = MaterialTheme.typography.titleSmall)
        Text("Changed external-folder saves can keep hidden .astracode-backup- files in the workspace root or beside the original. Failed saves report the recovery location. Inspect locations here before reviewing them in Android's file manager. No file contents are read, restored or deleted by this scan.")
        TextButton(
            onClick = { request++ },
            enabled = !loading,
            modifier = Modifier.heightIn(min = 48.dp).testTag("workspace-backup-scan"),
        ) { Text(if (loading) "Inspecting recovery metadata…" else if (request == 0) "Inspect recovery copies" else "Refresh recovery copies") }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("workspace-backup-error"))
        inventory?.let { result ->
            val size = result.knownReportedBytes?.let { "$it bytes reported" } ?: "Reported total exceeds numeric limit"
            val unknown = if (result.unknownSizeCount > 0) " · ${result.unknownSizeCount} unknown sizes" else ""
            val count = if (result.complete) "${result.copies.size}" else "At least ${result.copies.size}"
            Text("$count backup-named files · $size$unknown", modifier = Modifier.testTag("workspace-backup-summary"))
            if (!result.complete) Text(
                "Partial inventory: scan limits, unreadable folders or ambiguous provider entries prevented a complete listing.",
                color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("workspace-backup-partial"),
            )
            Text("Names and sizes are provider observations, not confirmation of a copy's current contents. Keep these copies out of commits and exports.")
            if (result.copies.isNotEmpty()) {
                val start = page * pageSize
                val visible = result.copies.drop(start).take(pageSize)
                visible.forEachIndexed { index, copy ->
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth()) {
                            Text(copy.path, modifier = Modifier.testTag("workspace-backup-path-${start + index}"))
                            Text(copy.reportedBytes?.let { "$it bytes" } ?: "Size not reported",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (result.copies.size > pageSize) Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton({ page-- }, enabled = page > 0, modifier = Modifier.heightIn(min = 48.dp)) { Text("Previous") }
                    Text("${start + 1}–${start + visible.size} / ${result.copies.size}")
                    TextButton({ page++ }, enabled = start + visible.size < result.copies.size,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Next") }
                }
            }
        }
    }
}
