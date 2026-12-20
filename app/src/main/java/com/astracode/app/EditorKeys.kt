package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

@Composable
internal fun EditorKeys(
    path: String, value: TextFieldValue, shelf: ExtensionShelf,
    onChange: (TextFieldValue) -> Boolean, sourceTools: () -> Unit, onFind: () -> Unit, onError: (String) -> Unit,
) {
    var showSnippets by remember(path) { mutableStateOf(false) }
    val selection = value.selection
    fun insert(text: String, range: IntRange = text.length until text.length) {
        val start = selection.min
        val result = value.text.replaceRange(start, selection.max, text)
        if (!onChange(TextFieldValue(result, TextRange(start + range.first, start + range.last + 1)))) {
            onError("Editor memory limit reached.")
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ showSnippets = true }, Modifier.testTag("insert-snippet")) { Icon(Icons.Filled.Extension, "Snippets") }
            IconButton(sourceTools, Modifier.testTag("source-tools")) { Icon(Icons.Filled.AutoFixHigh, "Source tools and inline edit") }
            IconButton(onFind) { Icon(Icons.Filled.Search, "Find or replace") }
            listOf("Tab", "{", "}", "(", ")", "[", "]", ";", "=", "/", "|", "\\", "\"", ":", "<", ">").forEach { key ->
                TextButton({ insert(if (key == "Tab") "\t" else key) },
                    Modifier.width(46.dp).height(48.dp), contentPadding = PaddingValues(0.dp)) {
                    Text(key, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
    if (showSnippets) SnippetPicker(
        snippets = shelf.active.flatMap { it.snippets }.filter { it.matches(path) },
        onDismiss = { showSnippets = false },
        onInsert = { snippet ->
            showSnippets = false
            runCatching {
                val (text, range) = snippet.expand(value.text.substring(selection.min, selection.max))
                insert(text, range)
            }.onFailure { onError(it.message ?: "Cannot insert snippet") }
        },
    )
}
