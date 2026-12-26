package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Visible editor history belongs to the active workspace buffer, not the
 * currently selected text field or the separate global UI undo store. */
@Composable
internal fun EditorHistoryControls(
    canUndo: Boolean,
    canRedo: Boolean,
    historyAvailable: Boolean,
    onHistory: (Boolean) -> Unit,
    manageTabs: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().testTag("editor-history-row"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (manageTabs != null) {
            TextButton(manageTabs, modifier = Modifier.weight(1f)
                .heightIn(min = 48.dp).testTag("editor-manage-tabs")) {
                Text("Manage tabs")
            }
        } else Spacer(Modifier.weight(1f))
        FilledTonalIconButton({ onHistory(false) }, Modifier.size(50.dp)
            .testTag("editor-undo").semantics {
                if (!historyAvailable) stateDescription = "Undo history is not available for standalone documents"
            }, enabled = historyAvailable && canUndo) {
            Icon(Icons.Filled.Undo, contentDescription = "Undo")
        }
        FilledTonalIconButton({ onHistory(true) }, Modifier.size(50.dp)
            .testTag("editor-redo").semantics {
                if (!historyAvailable) stateDescription = "Redo history is not available for standalone documents"
            }, enabled = historyAvailable && canRedo) {
            Icon(Icons.Filled.Redo, contentDescription = "Redo")
        }
    }
}
