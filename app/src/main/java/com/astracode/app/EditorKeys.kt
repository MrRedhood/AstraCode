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
import com.astracode.ui.theme.glass

@Composable
internal fun EditorKeys(
    path: String, value: TextFieldValue, shelf: ExtensionShelf,
    onChange: (TextFieldValue) -> Boolean, sourceTools: () -> Unit, onFind: () -> Unit, onError: (String) -> Unit,
    design: ScreenDesign = ScreenDesign(DesignScreen.Editor), tabSpaces: Int = 0, onSaveShortcut: () -> Unit = {},
    onDesignShortcut:((String)->Unit)?=null,
    onReusableSnippet:((com.astracode.connectors.Snippet)->Boolean)?=null,
) {
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val symbols=remember(path){EditorAppearancePrefs.load(context).symbols}
    var showSnippets by remember(path) { mutableStateOf(false) }
    val selection = value.selection
    fun insert(text: String, range: IntRange = text.length until text.length) {
        val start = selection.min
        val result = value.text.replaceRange(start, selection.max, text)
        if (!onChange(TextFieldValue(result, TextRange(start + range.first, start + range.last + 1)))) {
            onError("Editor memory limit reached.")
        }
    }
    // Recessed keyboard tray with individual keycaps rather than a flat text strip.
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest,shape=MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=3.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((design.spacing.gap - DesignSpacing.Standard.gap).coerceAtLeast(0).dp)) {
            design.visibleOrder.forEach { id ->
                if(id in design.screen.addedInV3){
                    TextButton({onDesignShortcut?.invoke(id)},Modifier.testTag("design-editor-action-"+id),enabled=onDesignShortcut!=null){Text(design.label(id))}
                    return@forEach
                }
                val action: () -> Unit = when (id) { "snippets" -> ({ showSnippets = true }); "source" -> sourceTools; "save" -> onSaveShortcut; else -> onFind }
                val icon = when (id) { "snippets" -> Icons.Filled.Extension; "source" -> Icons.Filled.AutoFixHigh; "save" -> Icons.Filled.Save; else -> Icons.Filled.Search }
                val tag = when (id) { "snippets" -> "insert-snippet"; "source" -> "source-tools"; "save" -> "editor-save-shortcut"; else -> "editor-find-action" }
                val description = if (id == "source") "Source tools and inline edit" else design.screen.controls.getValue(id)
                if (id in design.labels) TextButton(action, Modifier.testTag(tag)) { Text(design.label(id)) }
                else IconButton(action, Modifier.size(48.dp).testTag(tag)) { Icon(icon, description,tint=MaterialTheme.colorScheme.primary) }
            }
            symbols.forEach { key ->
                TextButton({ insert(if (key == "Tab") if (tabSpaces == 0) "\t" else " ".repeat(tabSpaces) else key) },
                    Modifier.widthIn(min=48.dp,max=120.dp).height(48.dp).glass(radius=10), contentPadding = PaddingValues(0.dp)) {
                    Text(key, fontFamily = FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurface)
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
                val accepted=onReusableSnippet?.let{handler->runCatching{handler(snippet)}.getOrDefault(false)}?:false
                if(!accepted){
                    val (text, range) = snippet.expand(value.text.substring(selection.min, selection.max))
                    insert(text, range)
                }
            }.onFailure { onError(it.message ?: "Cannot insert snippet") }
        },
    )
}
