package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal const val SPLIT_SOURCE_MAX_CHARS = 160_000
private const val SPLIT_SOURCE_MAX_LINES = 8_000

internal fun splitEditorTabs(tabs: List<EditorTab>, primary: String): List<EditorTab> =
    tabs.filter { it.path != primary && !it.isLoading && it.text.length <= SPLIT_SOURCE_MAX_CHARS }

@Composable
internal fun SplitEditorPicker(tabs: List<EditorTab>, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, enabled = tabs.isNotEmpty()) { Text("Open split reference") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            tabs.forEach { tab ->
                DropdownMenuItem(text = { Text(tab.path, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = { open = false; choose(tab.path) })
            }
        }
    }
}

@Composable
internal fun SplitEditorReference(
    tab: EditorTab,
    edit: () -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    onTextChange: ((String) -> Boolean)? = null,
    save: (() -> Unit)? = null,
) {
    val lines = remember(tab.path, tab.text) { tab.text.lineSequence().take(SPLIT_SOURCE_MAX_LINES + 1).toList() }
    val marked = if (tab.text != tab.savedText) " · unsaved buffer" else ""
    Surface(modifier.testTag("split-editor-reference"), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Text(tab.path + marked, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (onTextChange == null) "Reference · read-only" else "Split editor · editable", style = MaterialTheme.typography.labelSmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(edit) { Text("Edit this file") }
                if (save != null) TextButton(save, enabled = tab.text != tab.savedText) { Text("Save split") }
                TextButton(close) { Text("Close split") }
            }
            if (onTextChange != null) {
                BasicTextField(tab.text, { value -> if (value.length <= SPLIT_SOURCE_MAX_CHARS) onTextChange(value) },
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).testTag("split-editor-input"),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface))
            } else {
            if (lines.size > SPLIT_SOURCE_MAX_LINES) {
                Text("Showing the first 8,000 lines.", style = MaterialTheme.typography.labelSmall)
            }
            SelectionContainer {
                LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("split-editor-lines")) {
                    itemsIndexed(lines.take(SPLIT_SOURCE_MAX_LINES)) { index, line ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text((index + 1).toString(), Modifier.width(44.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            Text(line, Modifier.weight(1f), fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall, maxLines = 25, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            }
        }
    }
}
