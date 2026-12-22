package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal val widgetTypes = listOf("TextView","EditText","Button","CheckBox","Switch","Space")
internal data class Widget(val id:Int,val type:String,val label:String)
internal fun designXml(items:List<Widget>):String = buildString {
    require(items.size in 1..40 && items.distinctBy { it.id }.size==items.size)
    appendLine("""<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" """.trimEnd())
    appendLine("""    android:layout_width="match_parent" android:layout_height="wrap_content" """.trimEnd())
    appendLine("""    android:orientation="vertical" android:padding="16dp">""")
    for ((id,type,label) in items) {
        require(id>0 && type in widgetTypes && label.length<=120 && label.none { it.isISOControl() })
        val escaped=label.replace("\\","\\\\").replace("@","\\@").replace("?","\\?")
            .replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("\"","\\&quot;").replace("'","\\&apos;")
        val attr=if (type=="EditText") "hint" else "text"
        val height=if (type=="Space") "16dp" else "wrap_content"
        appendLine("""    <$type android:id="@+id/astra_view_$id" """.trimEnd())
        appendLine("""        android:layout_width="match_parent" android:layout_height="$height" """.trimEnd())
        if (type!="Space") appendLine("""        android:$attr="$escaped" """.trimEnd())
        appendLine("""        android:layout_marginBottom="8dp" />""")
    }
    appendLine("</LinearLayout>")
}

internal fun reorder(items:List<Widget>,from:Int,delta:Int) = items.toMutableList().apply {
    val target=(from+delta).coerceIn(indices)
    add(target,removeAt(from))
}.toList()

@Composable
internal fun LayoutDesigner(run:DevelopmentRun, owner:CoroutineScope, saved:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf(emptyList<Widget>()) }
    var next by remember { mutableIntStateOf(1) }
    var selected by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("astra_screen") }
    var preview by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf(false) }
    OutlinedButton({open=!open},Modifier.fillMaxWidth()) { Text(if (open) "Close layout builder" else "New Android layout") }
    if (!open) return
    Note("Add views, drag their handles to reorder and tap a row to edit. This creates a vertical XML layout in the app module.")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        widgetTypes.forEach { type ->
            AssistChip({
                selected=next++
                items=items+Widget(selected,type,when(type) {
                    "EditText" -> "Enter text"
                    "TextView" -> "Heading"
                    "Space" -> ""
                    else -> type
                })
                preview=false
            },{ Text("+ $type") },enabled=items.size<40 && !run.active)
        }
    }
    if (items.isEmpty()) return
    val xml=remember(items) { designXml(items) }
    Row {
        TextButton({preview=!preview}) { Text(if (preview) "Edit views" else "Preview") }
        TextButton({code=!code}) { Text(if (code) "Hide XML" else "Show XML") }
    }
    if (preview) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items.forEach { w ->
                key(w.id) {
                    var on by remember { mutableStateOf(false) }
                    var value by remember { mutableStateOf("") }
                    when(w.type) {
                        "TextView" -> Text(w.label)
                        "Button" -> Button({selected=w.id;preview=false},Modifier.fillMaxWidth()) { Text(w.label) }
                        "EditText" -> OutlinedTextField(value,{value=it},Modifier.fillMaxWidth(),placeholder={Text(w.label)})
                        "Space" -> Spacer(Modifier.height(16.dp))
                        else -> Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(w.label,Modifier.weight(1f))
                            if(w.type=="Switch") Switch(on,{on=it}) else Checkbox(on,{on=it})
                        }
                    }
                }
            }
        }
    } else {
        items.forEachIndexed { index,w -> key(w.id) {
            var offset by remember { mutableFloatStateOf(0f) }
            Surface(Modifier.fillMaxWidth().height(52.dp).zIndex(if(offset==0f) 0f else 1f)
                .graphicsLayer { translationY=offset }.clickable {selected=w.id},
                color=if (selected==w.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                shape=MaterialTheme.shapes.medium) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Filled.DragHandle,"Move ${w.type}",Modifier.size(48.dp)
                        .pointerInput(items) {
                            detectDragGestures(onDragStart={selected=w.id},onDragCancel={offset=0f},
                                onDragEnd={
                                    val shift=(offset/52.dp.toPx()).roundToInt()
                                    offset=0f
                                    items=reorder(items,index,shift)
                                }) { change,delta -> change.consume(); offset+=delta.y }
                        }.padding(12.dp))
                    Text(w.type+"  "+w.label,Modifier.weight(1f),maxLines=1)
                }
            }
        } }
        val index=items.indexOfFirst { it.id==selected }
        val w=items.getOrNull(index)
        if (w!=null) {
            if(w.type!="Space") OutlinedTextField(w.label,{ value ->
                items=items.map { if (it.id!=selected) it else it.copy(label=value.filterNot(Char::isISOControl).take(120)) }
            },label={Text(if(w.type=="EditText") "Hint" else "Label")},singleLine=true)
            Row {
                TextButton({ items=reorder(items,index,-1) },enabled=index>0) { Text("Up") }
                TextButton({ items=reorder(items,index,1) },enabled=index<items.lastIndex) { Text("Down") }
                TextButton({ items=items-w; selected=items.lastOrNull()?.id ?: 0 }) { Text("Remove") }
            }
        }
    }
    if(code) Text(xml,Modifier.heightIn(max=200.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
    OutlinedTextField(name,{ name=it.take(64) },label={Text("Layout resource name")},singleLine=true)
    Button({
        val path="app/src/main/res/layout/$name.xml"
        run.launch(owner,"Save Android layout") {
            val before=withContext(Dispatchers.IO) { projectText(storage,path) }
            if(before!=xml) {
                if(before!=null) check(gate.review("Replace $path?",Revision(path,before,xml).diff(),"Replace"))
                checkpoint()
                applyBatch(listOf(Revision(path,before,xml)),true)
            }
            saved(path)
        }
    },enabled=run.loaded && !run.pending && !run.active && name.matches(Regex("[a-z][a-z0-9_]*"))) { Text("Save layout") }
}
