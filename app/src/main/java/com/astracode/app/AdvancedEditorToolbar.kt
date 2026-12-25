package com.astracode.app

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass

private data class LocalEditorCommand(val name:String,val enabled:Boolean,val perform:()->Unit)
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedEditorToolbar(
    path:String,value:TextFieldValue,session:AdvancedEditorSession,
    readOnly:Boolean,smallBuffer:Boolean,commit:(TextFieldValue)->Boolean,
    save:()->Unit,find:()->Unit,sourceTools:()->Unit,lsp:(Boolean)->Unit,peek:()->Unit,blameAvailable:Boolean,blame:()->Unit,preview:()->Unit,noteRecords:ProjectRecords?,
    wrap:()->Unit,appearance:LocalEditorAppearance,history:(Boolean)->Unit,focus:()->Unit,message:(String)->Unit
) {
    var showCodeNotes by remember(path){mutableStateOf(false)}
    val writable=!readOnly && smallBuffer
    fun perform(action:()->Unit) {
        runCatching{action()}.onFailure{message(it.message?:"Editor action unavailable")}
        focus()
    }
    fun edit(newValue:TextFieldValue) {
        session.resetSelections()
        if(!commit(newValue))message("Editor edit refused")
    }
    val commands=listOf(
        LocalEditorCommand("Save file",!readOnly,save),
        LocalEditorCommand("Find and replace",true,find),
        LocalEditorCommand("Source tools and refactoring",true,sourceTools),
        LocalEditorCommand("Language server go to definition",true){lsp(false)},
        LocalEditorCommand("Language server references",true){lsp(true)},
        LocalEditorCommand("Language server peek definition",true,peek),
        LocalEditorCommand("Toggle inline Git blame from current committed line",blameAvailable,blame),
        LocalEditorCommand("Toggle live offline document preview",OfflineDocumentPreview.supports(path),preview),
        LocalEditorCommand("Code annotations / bookmarks / TODOs",noteRecords!=null&&isAiWorkspaceTextFile(path)&&smallBuffer){showCodeNotes=true},
        LocalEditorCommand("Toggle word wrap",true,wrap),
        LocalEditorCommand("Select all identifier occurrences",writable){session.begin(value,false,commit)},
        LocalEditorCommand("Rectangular column selection",writable){session.begin(value,true,commit)},
        LocalEditorCommand("Expand structural selection",smallBuffer){edit(EditorAdvancedText.smartSelection(path,value))},
        LocalEditorCommand("Surround with parentheses",writable){edit(EditorAdvancedText.surround(value,"(",")"))},
        LocalEditorCommand("Surround with square brackets",writable){edit(EditorAdvancedText.surround(value,"[","]"))},
        LocalEditorCommand("Surround with braces",writable){edit(EditorAdvancedText.surround(value,"{","}"))},
        LocalEditorCommand("Surround with double quotes",writable){edit(EditorAdvancedText.surround(value,"\"","\""))},
        LocalEditorCommand("Surround complete lines with condition",writable){session.wrapBlock(value,path,"if",commit)},
        LocalEditorCommand("Surround complete lines with loop",writable){session.wrapBlock(value,path,"loop",commit)},
        LocalEditorCommand("Surround complete lines with exception handler",writable){session.wrapBlock(value,path,"try",commit)},
        LocalEditorCommand("Insert function template and placeholders",writable){session.insertTemplate(value,path,commit)},
        LocalEditorCommand("Next template placeholder",writable&&session.placeholders!=null){session.nextPlaceholder(value,commit)},
        LocalEditorCommand(if(session.recording)"Stop recording macro" else "Record local edit macro",writable){session.toggleRecord(value)},
        LocalEditorCommand("Replay local macro",writable&&!session.recording&&session.macro.isNotEmpty()){session.playback(value,commit)},
        LocalEditorCommand("End multi-selection or placeholder mode",session.multi!=null||session.placeholders!=null){session.resetSelections()}
    )
    // Essential tools are always reachable; only the separate symbol-key rail
    // scrolls horizontally. Wrapping also avoids stealing cursor drags.
    FlowRow(Modifier.fillMaxWidth().padding(horizontal=3.dp),
        horizontalArrangement=Arrangement.spacedBy(4.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        FilledTonalButton({session.palette=true},Modifier.heightIn(min=48.dp).testTag("editor-command-palette"),
            contentPadding=PaddingValues(horizontal=12.dp)){Text("Commands")}
        if(smallBuffer){
            TextButton({perform{session.begin(value,false,commit)}},enabled=writable,
                modifier=Modifier.heightIn(min=48.dp).then(if(session.multi!=null)Modifier.glass(true,radius=10)else Modifier).testTag("editor-multi-select")){Text("Multi-select")}
            session.multi?.let { active ->
                Box(Modifier.heightIn(min=48.dp).padding(horizontal=4.dp),contentAlignment=Alignment.Center){
                    Text("${active.ranges.size} selections",style=MaterialTheme.typography.labelMedium)
                }
                TextButton({session.resetSelections()},Modifier.heightIn(min=48.dp).testTag("editor-multi-end")){Text("End")}
            }
            session.placeholders?.let {
                TextButton({perform{session.nextPlaceholder(value,commit)}},Modifier.heightIn(min=48.dp).testTag("editor-next-placeholder")){Text("Next slot")}
            }
            if(session.recording)TextButton({session.toggleRecord(value)},Modifier.heightIn(min=48.dp)){Text("Stop macro")}
            val latestValue by rememberUpdatedState(value)
            val latestCommit by rememberUpdatedState(commit)
            val currentGesture by rememberUpdatedState<(String)->Unit>({action->
                perform{
                    when(action){
                        "Undo"->{if(!readOnly)history(false)}
                        "Redo"->{if(!readOnly)history(true)}
                        "Indent"->{if(writable)edit(applyEditorTool(EditorToolAction.INDENT,value,path).value)}
                        "Find"->find()
                        "Definition"->lsp(false)
                        "References"->lsp(true)
                        "Source tools"->sourceTools()
                        else->Unit
                    }
                }
            })
            val gestureSettings by rememberUpdatedState(appearance)
            val density=androidx.compose.ui.platform.LocalDensity.current
            val cursorThreshold=with(density){18.dp.toPx()}
            val gestureThreshold=with(density){42.dp.toPx()}
            var dragValue by remember { mutableStateOf<TextFieldValue?>(null) }
            Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                fun moveAccessible(horizontal:Int,vertical:Int):Boolean {
                    session.resetSelections()
                    val accepted=commit(EditorAdvancedText.move(value,horizontal,vertical))
                    if(accepted)focus()
                    return accepted
                }
                // Size the actual pointer and semantics surface, with a small
                // pixel-rounding margin over the platform 48dp target.
                Box(Modifier.sizeIn(minWidth=110.dp,minHeight=52.dp)
                    .testTag("editor-cursor-pad").semantics(mergeDescendants=true){
                        contentDescription="Cursor gesture pad"
                        customActions=listOf(
                            CustomAccessibilityAction("Move cursor left"){moveAccessible(-1,0)},
                            CustomAccessibilityAction("Move cursor right"){moveAccessible(1,0)},
                            CustomAccessibilityAction("Move cursor up"){moveAccessible(0,-1)},
                            CustomAccessibilityAction("Move cursor down"){moveAccessible(0,1)}
                        )
                    }.pointerInput(path,cursorThreshold,gestureThreshold) {
                    var horizontal=0f;var vertical=0f;var fired=false
                    detectDragGestures(onDragStart={dragValue=latestValue;horizontal=0f;vertical=0f;fired=false;session.resetSelections()},
                        onDragEnd={dragValue=null},onDragCancel={dragValue=null}){change,delta->
                        change.consume();horizontal+=delta.x;vertical+=delta.y
                        val distance=maxOf(kotlin.math.abs(horizontal),kotlin.math.abs(vertical))
                        if(!fired&&distance>=cursorThreshold){
                            val action=gestureSettings.gestureFor(horizontal,vertical)
                            if(action=="Cursor"){
                                val next=if(kotlin.math.abs(horizontal)>=kotlin.math.abs(vertical))
                                    EditorAdvancedText.move(dragValue?:latestValue,if(horizontal>0)1 else -1,0)
                                else EditorAdvancedText.move(dragValue?:latestValue,0,if(vertical>0)1 else -1)
                                if(latestCommit(next))dragValue=next
                                horizontal=0f;vertical=0f
                            }else if(distance>=gestureThreshold){
                                fired=true
                                if(action!="None")currentGesture(action)
                            }
                        }
                    }
                }.glass(radius=10).padding(horizontal=8.dp,vertical=5.dp),contentAlignment=Alignment.Center){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        Icon(Icons.Outlined.OpenWith,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                        Text("Cursor",style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    if(showCodeNotes&&noteRecords!=null){
        val line=value.text.take(value.selection.end).count{it=='\n'}+1
        EditorAnnotationsDialog(noteRecords,path,value.text,line,{target->
            val offset=value.text.lineSequence().take(target-1).sumOf{it.length+1}.coerceAtMost(value.text.length)
            commit(value.copy(selection=androidx.compose.ui.text.TextRange(offset),composition=null))
        }){showCodeNotes=false}
    }
    if(session.palette) {
        var query by remember { mutableStateOf("") }
        val resultsScroll=rememberScrollState()
        LaunchedEffect(query){resultsScroll.scrollTo(0)}
        AlertDialog(onDismissRequest={session.palette=false},title={Text("Command palette")},
            text={
                // Resolve focus inside the actual dialog window; the editor
                // focus owner remains outside it.
                val paletteFocus=LocalFocusManager.current
                val paletteKeyboard=LocalSoftwareKeyboardController.current
                Column {
                    OutlinedTextField(query,{query=it.take(100)},modifier=Modifier.fillMaxWidth().testTag("editor-command-search"),
                        label={Text("Search commands")},singleLine=true)
                    Column(Modifier.heightIn(max=300.dp).verticalScroll(resultsScroll).testTag("editor-command-results")) {
                        val matches=commands.filter{it.name.contains(query,true)}
                        if(matches.isEmpty())Note("No matching command")
                        matches.forEach { command->
                            TextButton({
                                paletteFocus.clearFocus(force=true)
                                paletteKeyboard?.hide()
                                session.palette=false
                                perform(command.perform)
                            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
                                .testTag("editor-command-result-"+command.name),enabled=command.enabled){
                                Text(command.name,Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },confirmButton={TextButton({session.palette=false}){Text("Close")}})
    }
}
