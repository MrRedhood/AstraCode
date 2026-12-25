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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass

@OptIn(ExperimentalLayoutApi::class)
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
    // Keep configured actions stationary while the symbol keys scroll.
    // On narrow panes and large/custom labels, wrap actions separately so
    // Find and Snippets never disappear beyond the symbol-key rail.
    val gap=(design.spacing.gap - DesignSpacing.Standard.gap).coerceAtLeast(0).dp
    val symbolScroll=rememberScrollState()
    val actions:@Composable ()->Unit={
        design.visibleOrder.forEach { id ->
            if(id in design.screen.addedInV3){
                TextButton({onDesignShortcut?.invoke(id)},Modifier.heightIn(min=48.dp).testTag("design-editor-action-"+id),enabled=onDesignShortcut!=null){Text(design.label(id))}
                return@forEach
            }
            val action: () -> Unit = when (id) { "snippets" -> ({ showSnippets = true }); "source" -> sourceTools; "save" -> onSaveShortcut; else -> onFind }
            val icon = when (id) { "snippets" -> Icons.Filled.Extension; "source" -> Icons.Filled.AutoFixHigh; "save" -> Icons.Filled.Save; else -> Icons.Filled.Search }
            val tag = when (id) { "snippets" -> "insert-snippet"; "source" -> "source-tools"; "save" -> "editor-save-shortcut"; else -> "editor-find-action" }
            val description = if (id == "source") "Source tools and inline edit" else design.screen.controls.getValue(id)
            if (id in design.labels) TextButton(action, Modifier.heightIn(min=48.dp).testTag(tag)) { Text(design.label(id)) }
            else IconButton(action, Modifier.size(48.dp).testTag(tag)) { Icon(icon, description,tint=MaterialTheme.colorScheme.primary) }
        }
    }
    val symbolKeys:@Composable ()->Unit={
        symbols.forEach { key ->
            TextButton({ insert(if (key == "Tab") if (tabSpaces == 0) "\t" else " ".repeat(tabSpaces) else key) },
                Modifier.widthIn(min=48.dp,max=120.dp).heightIn(min=48.dp).glass(radius=10), contentPadding = PaddingValues(0.dp)) {
                Text(key, fontFamily = FontFamily.Monospace,color=MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest,shape=MaterialTheme.shapes.medium) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=3.dp)){
            val fixedIconActions=design.visibleOrder.none{it in design.labels||it in design.screen.addedInV3}
            val estimatedActions=(48*design.visibleOrder.size).dp+gap*(design.visibleOrder.size-1).coerceAtLeast(0).toFloat()
            val inline=fixedIconActions&&LocalDensity.current.fontScale<=1.3f&&
                maxWidth>=estimatedActions+104.dp
            if(inline){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(gap)){
                    actions()
                    Row(Modifier.weight(1f).testTag("editor-symbol-tray").horizontalScroll(symbolScroll),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(gap)){
                        symbolKeys()
                    }
                }
            }else{
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(gap)){
                        actions()
                    }
                    Row(Modifier.fillMaxWidth().testTag("editor-symbol-tray").horizontalScroll(symbolScroll),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(gap)){
                        symbolKeys()
                    }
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
