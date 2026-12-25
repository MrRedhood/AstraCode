package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Search/replace is an editor operation, not part of the optional floating tools.
 * Its own dismissal control remains visible even with a constrained editor pane,
 * focus mode, or the floating toolbar disabled. */
@Composable
internal fun EditorFindPanel(
    query: String,
    replacement: String,
    matches: Int,
    readOnly: Boolean,
    message: String,
    onQueryChange: (String) -> Unit,
    onReplacementChange: (String) -> Unit,
    onClose: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(
        Modifier.fillMaxWidth().testTag("editor-find-panel").onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                onClose()
                true
            } else false
        },
    ) {
        val compact = maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.5f
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f).testTag("editor-find-input"),
                    label = { Text("Find") },
                    maxLines = 2,
                )
                IconButton(onNext, Modifier.size(48.dp).testTag("editor-find-next"), enabled = query.isNotEmpty()) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Next match")
                }
                IconButton(onClose, Modifier.size(48.dp).testTag("editor-find-close")) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close find and replace")
                }
            }
            // Keep the search and close controls out of the scroll body. Large
            // text/short panes can scroll the remaining controls independently.
            Column(
                modifier = if (compact) Modifier.heightIn(max = 220.dp).verticalScroll(scroll) else Modifier,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = replacement,
                        onValueChange = onReplacementChange,
                        modifier = Modifier.weight(1f).testTag("editor-replace-input"),
                        label = { Text("Replace with") },
                        maxLines = 2,
                    )
                    IconButton(onPrevious, Modifier.size(48.dp).testTag("editor-find-previous"), enabled = query.isNotEmpty()) {
                        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Previous match")
                    }
                }
                if (compact) {
                    Text("${matches} matches", Modifier.testTag("editor-find-count"), style = MaterialTheme.typography.bodySmall)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!compact) {
                        Text("${matches} matches", Modifier.weight(1f).testTag("editor-find-count"), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(
                        onClick = onReplaceOne,
                        enabled = !readOnly && query.isNotEmpty(),
                        modifier = (if (compact) Modifier.weight(1f) else Modifier)
                            .heightIn(min = 48.dp).testTag("editor-replace-one"),
                    ) { Text("Replace") }
                    TextButton(
                        onClick = onReplaceAll,
                        enabled = !readOnly && query.isNotEmpty(),
                        modifier = (if (compact) Modifier.weight(1f) else Modifier)
                            .heightIn(min = 48.dp).testTag("editor-replace-all"),
                    ) { Text("Replace all") }
                }
                if (message.isNotEmpty()) {
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.testTag("editor-find-message"),
                    )
                }
            }
        }
    }
}
