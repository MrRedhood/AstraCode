package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditorAnnotationsDialog(records:ProjectRecords,path:String,source:String,line:Int,onJump:(Int)->Unit,onClose:()->Unit){
    val currentHash=remember(source){contentId(source.toByteArray())}
    var notes by remember(path){mutableStateOf(emptyList<EditorAnnotation>())}
    var kind by remember{mutableStateOf("Note")}
    var text by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(true)}
    var message by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    fun run(action:()->Unit){
        busy=true
        scope.launch{
            try{notes=withContext(Dispatchers.IO){action();EditorAnnotationStore.all(records).filter{it.path==path}};message=""}
            catch(cancel:kotlinx.coroutines.CancellationException){throw cancel}
            catch(error:Exception){message=error.message?:"Annotation operation failed"}
            finally{busy=false}
        }
    }
    LaunchedEffect(records,path){run{}}
    AlertDialog(onDismissRequest=onClose,title={Text("Private code annotations · line $line")},text={
        Column(Modifier.heightIn(max=390.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("Encrypted per-workspace notes, bookmarks and TODOs. Anchored to the exact source fingerprint. Never sent to AI or exported automatically.")
            Row{listOf("Note","Bookmark","TODO").forEach{option->
                FilterChip(kind==option,{kind=option},{Text(option)},enabled=!busy)
            }}
            OutlinedTextField(text,{text=it.take(600)},label={Text("Annotation text")},minLines=2,maxLines=4,enabled=!busy)
            OutlinedButton({
                val capturedText=text;val capturedKind=kind
                run{EditorAnnotationStore.add(records,path,line,source,capturedKind,capturedText)}
            },enabled=!busy&&(kind=="Bookmark"||text.isNotBlank())){Text("Save annotation at current line")}
            notes.forEach{item->
                val fresh=item.sourceHash==currentHash
                Text("${item.kind} · line ${item.line}"+if(fresh)"" else " · stale source anchor")
                if(item.text.isNotBlank())Text(item.text)
                Row{
                    TextButton({onJump(item.line);onClose()},enabled=!busy&&fresh){Text("Jump")}
                    TextButton({run{EditorAnnotationStore.reanchor(records,item.id,path,line,source)}},enabled=!busy&&!fresh){Text("Re-anchor")}
                    TextButton({run{EditorAnnotationStore.remove(records,item.id)}},enabled=!busy){Text("Remove")}
                }
            }
            if(message.isNotBlank())Text(message)
        }
    },confirmButton={TextButton(onClose){Text("Close")}})
}
@Composable
internal fun Bench.editorProjectNotesPanel(jump:(String,Int)->Unit){
    var notes by remember{mutableStateOf(emptyList<EditorAnnotation>())}
    SectionHeading("Project code annotations")
    Note("Private encrypted personal notes, bookmarks and TODOs created by the editor. A stale fingerprint must be checked/re-anchored before navigation.")
    task("List saved code annotations"){
        notes=withContext(Dispatchers.IO){EditorAnnotationStore.all(records)}
        "${notes.size} saved annotations in this workspace."
    }
    notes.take(120).forEach{item->
        Text("${item.kind} · ${item.path}:${item.line}",style=MaterialTheme.typography.titleSmall)
        if(item.text.isNotBlank())Note(item.text)
        task("Open annotation ${item.id.take(6)}"){
            val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,item.path))}
            require(item.matches(source)&&item.line in 1..source.lines().size){"Annotation source changed; reopen file and re-anchor in editor"}
            jump(item.path,item.line)
            "Opened matching saved annotation source."
        }
    }
}
