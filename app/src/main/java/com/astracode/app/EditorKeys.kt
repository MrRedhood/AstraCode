package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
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
                EditorFixedShortcut("design-editor-action-"+id,{onDesignShortcut?.invoke(id)},
                    enabled=onDesignShortcut!=null,label=design.label(id))
                return@forEach
            }
            val action: () -> Unit = when (id) { "snippets" -> ({ showSnippets = true }); "source" -> sourceTools; "save" -> onSaveShortcut; else -> onFind }
            val icon = when (id) { "snippets" -> Icons.Filled.Extension; "source" -> Icons.Filled.AutoFixHigh; "save" -> Icons.Filled.Save; else -> Icons.Filled.Search }
            val tag = when (id) { "snippets" -> "insert-snippet"; "source" -> "source-tools"; "save" -> "editor-save-shortcut"; else -> "editor-find-action" }
            val description = if (id == "source") "Source tools and inline edit" else design.screen.controls.getValue(id)
            if (id in design.labels) EditorFixedShortcut(tag,action,label=design.label(id))
            else EditorFixedShortcut(tag,action,icon=icon,description=description)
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
            val estimatedActions=(50*design.visibleOrder.size).dp+gap*(design.visibleOrder.size-1).coerceAtLeast(0).toFloat()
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

/** Fixed actions have one tagged, clickable surface that owns its entire
 * padded hit area, rather than relying on a Material button's inner visual
 * bounds or minimum-interaction expansion around a smaller glyph. */
@Composable
private fun EditorFixedShortcut(tag:String,action:()->Unit,enabled:Boolean=true,label:String?=null,
    icon:ImageVector?=null,description:String?=null){
    val color=if(enabled)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f)
    Box(Modifier.sizeIn(minWidth=50.dp,minHeight=50.dp).clip(MaterialTheme.shapes.small)
        .clickable(enabled=enabled,role=Role.Button,onClick=action).testTag(tag)
        .padding(horizontal=if(icon==null)12.dp else 0.dp,vertical=if(icon==null)6.dp else 0.dp),
        contentAlignment=Alignment.Center){
        if(icon!=null)Icon(icon,description,Modifier.size(24.dp),tint=color)
        else Text(label.orEmpty(),style=MaterialTheme.typography.labelLarge,color=color)
    }
}
