package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** Explicit screen excerpts only, never raw PTY streams or keystrokes. */
@Composable
internal fun PtyCaptureDialog(terminal:NamedTerminalSession,records:ProjectRecords,onClose:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var armed by remember(terminal.terminal){mutableStateOf(false)}
    var capture by remember(terminal.terminal){mutableStateOf<PtyScreenCapture?>(null)}
    var chosen by remember{mutableStateOf(emptySet<Int>())}
    var saved by remember(records){mutableStateOf<List<SavedPtyCapture>>(emptyList())}
    var search by remember{mutableStateOf("")}
    var focused by remember{mutableStateOf<SavedPtyCapture?>(null)}
    var status by remember{mutableStateOf("")}
    var job by remember{mutableStateOf<Job?>(null)}
    var erase by remember{mutableStateOf(false)}
    var exportPending by remember{mutableStateOf<String?>(null)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        val content=exportPending;exportPending=null
        if(uri!=null&&content!=null)job=scope.launch{
            try{
                withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(content.toByteArray(Charsets.UTF_8))}}
                status="Selected historical screen text exported."
            }catch(e:CancellationException){throw e}catch(_:Exception){status="Export failed"}finally{job=null}
        }
    }
    LaunchedEffect(records){
        try{saved=withContext(Dispatchers.IO){loadPtyCaptures(records)}}catch(e:CancellationException){throw e}catch(_:Exception){status="Saved recording history unavailable"}
    }
    AlertDialog(onDismissRequest={if(job==null)onClose()},title={Text("Session recorder · "+terminal.label)},text={
        Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState())){
            Note("Only explicitly selected existing terminal screen text, not keystrokes, raw terminal I/O or commands. The screen can contain echoed commands or private output; inspect each selected line. Common secret patterns are withheld, but detection is not complete. Captures are encrypted in this workspace and capped at 12; closing this dialog pauses capture.")
            Row{
                Checkbox(armed,{enabled->armed=enabled;if(!enabled){capture=null;chosen=emptySet()}},enabled=job==null)
                Text(if(armed)"Screen capture enabled for this session" else "Paused")
            }
            TextButton({
                runCatching{terminal.terminal.captureReviewedScreen(terminal.label)}.onSuccess{capture=it;chosen=emptySet();status="Select only the output lines you want to keep."}
                    .onFailure{status=it.message.orEmpty().take(160)}
            },enabled=armed&&job==null,modifier=Modifier.testTag("pty-capture-review")){Text("Review current screen")}
            capture?.let{draft->
                Note("Session "+draft.runId.take(8)+" · choose lines (nothing selected by default)")
                draft.lines.forEachIndexed{i,line->
                    Row(Modifier.fillMaxWidth()){
                        Checkbox(i in chosen,{checked->chosen=if(checked)chosen+i else chosen-i},enabled=armed&&job==null)
                        SelectionContainer(modifier=Modifier.weight(1f)){Text(line,style=MaterialTheme.typography.bodySmall)}
                    }
                }
                TextButton({
                    val exact=runCatching{
                        require(terminal.terminal.captureRunId==draft.runId){"This PTY has ended or restarted; review again"}
                        saveReviewedPtyCapture(draft,chosen)
                    }.getOrElse{status=it.message.orEmpty();null}
                    if(exact!=null)job=scope.launch{
                        try{
                            val next=withContext(Dispatchers.IO){(loadPtyCaptures(records)+exact).takeLast(12).also{storePtyCaptures(records,it)}}
                            saved=next;capture=null;chosen=emptySet();status="Reviewed output saved locally."
                        }catch(e:CancellationException){throw e}catch(_:Exception){status="Output not saved"}finally{job=null}
                    }
                },enabled=armed&&chosen.isNotEmpty()&&job==null,modifier=Modifier.testTag("pty-capture-save")){Text("Save selected output")}
            }
            if(status.isNotBlank())Note(status)
            SectionHeading("Saved screen history")
            OutlinedTextField(search,{search=it.take(120)},label={Text("Search saved output or shell")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=job==null)
            saved.asReversed().filter{it.sessionLabel.contains(search,true)||it.output.contains(search,true)}.forEach{item->
                TextButton({focused=item}){Text(item.sessionLabel+" · "+item.runId.take(8)+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.at)))}
            }
            focused?.let{item->
                Note("Historical screen capture · not executable")
                SelectionContainer{Text(item.output)}
                TextButton({exportPending=item.output;export.launch("pty-output.txt")},enabled=job==null){Text("Export displayed output only")}
                TextButton({
                    job=scope.launch{
                        try{saved=withContext(Dispatchers.IO){loadPtyCaptures(records).filterNot{it.id==item.id}.also{storePtyCaptures(records,it)}};focused=null}
                        catch(e:CancellationException){throw e}catch(_:Exception){status="Could not erase capture"}finally{job=null}
                    }
                },enabled=job==null){Text("Erase this capture")}
            }
            TextButton({erase=true},enabled=saved.isNotEmpty()&&job==null){Text("Erase all saved terminal captures")}
        }
    },confirmButton={TextButton(onClose,enabled=job==null){Text("Close")}})
    if(erase)AlertDialog(onDismissRequest={erase=false},title={Text("Erase encrypted terminal screen history?")},text={Note("Exports already saved elsewhere are unaffected.")},confirmButton={TextButton({
        erase=false;job=scope.launch{
            try{withContext(Dispatchers.IO){storePtyCaptures(records,emptyList())};saved=emptyList();focused=null;capture=null;chosen=emptySet();armed=false;status="Saved screen history erased"}
            catch(e:CancellationException){throw e}catch(_:Exception){status="Could not erase history"}finally{job=null}
        }
    }){Text("Erase")}},dismissButton={TextButton({erase=false}){Text("Cancel")}})
}
