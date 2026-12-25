package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

/**
 * A single, bounded toolbar keeps the real emulator viewport usable on phones.
 * Always expose session selection and creation; infrequent actions remain in
 * a labeled menu rather than in a second horizontally clipped button rail.
 */
@Composable
internal fun TerminalSessionToolbar(
    sessions:List<NamedTerminalSession>,active:NamedTerminalSession,secondary:NamedTerminalSession?,
    recorderAvailable:Boolean,onSelect:(Int)->Unit,onCreate:()->Unit,onPro:()->Unit,
    onRename:()->Unit,onCapture:()->Unit,onClose:()->Unit,onSplit:(Int?)->Unit,
    modifier:Modifier=Modifier,
){
    var selecting by remember{mutableStateOf(false)}
    var actions by remember{mutableStateOf(false)}
    val keyboard=LocalSoftwareKeyboardController.current
    val disclosure="Hidden shells stay active. Closing the workspace ends all sessions. No terminal input is replayed automatically."
    Row(modifier.fillMaxWidth().glass(radius=16).padding(horizontal=4.dp,vertical=2.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(2.dp)){
        Box(Modifier.weight(1f)){
            FilledTonalButton({
                keyboard?.hide()
                selecting=true
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("pty-session-picker")
                .semantics{stateDescription="Active shell: "+active.label},
                contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){
                Text(active.label,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                Icon(Icons.Outlined.ExpandMore,"Choose shell",Modifier.size(18.dp))
            }
            DropdownMenu(expanded=selecting,onDismissRequest={selecting=false},modifier=Modifier.widthIn(max=300.dp)){
                Text("Open shells · "+sessions.size+" / 4",Modifier.padding(horizontal=12.dp,vertical=6.dp),
                    style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.secondary)
                sessions.forEach{shell->
                    DropdownMenuItem(text={Text(shell.label)},onClick={
                        selecting=false
                        onSelect(shell.id)
                    },leadingIcon={Icon(if(shell.id==active.id)Icons.Outlined.CheckCircle else Icons.Outlined.Terminal,null)},
                        modifier=Modifier.testTag("pty-session-"+shell.id).semantics{selected=shell.id==active.id})
                }
                HorizontalDivider()
                Text(disclosure,Modifier.padding(horizontal=12.dp,vertical=8.dp),style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick={keyboard?.hide();onCreate()},enabled=sessions.size<4,
            modifier=Modifier.size(48.dp).testTag("pty-new-session")){
            Icon(Icons.Outlined.Add,"New shell")
        }
        IconButton(onClick={keyboard?.hide();onPro()},modifier=Modifier.size(48.dp).testTag("terminal-pro-open")){
            Icon(Icons.Outlined.Tune,"Terminal Pro")
        }
        Box{
            IconButton(onClick={keyboard?.hide();actions=true},modifier=Modifier.size(48.dp).testTag("pty-shell-actions")){
                Icon(Icons.Outlined.MoreVert,"Shell actions")
            }
            DropdownMenu(expanded=actions,onDismissRequest={actions=false},modifier=Modifier.widthIn(max=300.dp)){
                Text(active.label,Modifier.padding(horizontal=12.dp,vertical=6.dp),style=MaterialTheme.typography.labelMedium,
                    color=MaterialTheme.colorScheme.secondary)
                DropdownMenuItem(text={Text("Rename")},onClick={actions=false;onRename()},
                    modifier=Modifier.testTag("pty-shell-rename"))
                if(recorderAvailable)DropdownMenuItem(text={Text("Session recorder")},onClick={actions=false;onCapture()},
                    modifier=Modifier.testTag("pty-capture-open"))
                if(active.id!=1)DropdownMenuItem(text={Text("Close named shell")},onClick={actions=false;onClose()},
                    modifier=Modifier.testTag("pty-shell-close"))
                if(secondary!=null)DropdownMenuItem(text={Text("Single pane")},onClick={actions=false;onSplit(null)},
                    modifier=Modifier.testTag("pty-shell-single"))
                else sessions.filter{it.id!=active.id}.forEach{shell->
                    DropdownMenuItem(text={Text("Split with "+shell.label)},onClick={actions=false;onSplit(shell.id)},
                        modifier=Modifier.testTag("pty-shell-split-"+shell.id))
                }
                HorizontalDivider()
                Text(disclosure,Modifier.padding(horizontal=12.dp,vertical=8.dp),style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun TerminalMultiplexerPane(primary:EmbeddedTerminal,directory:String,modifier:Modifier=Modifier,
    options:AstraWorkspaceOptions=AstraWorkspaceOptions(),records:ProjectRecords?=null,initialPro:Boolean=false,taskGate:TerminalProjectTaskGate?=null){
    val workspace=primary.workspaceSessions
    var renaming by remember{mutableStateOf<Int?>(null)}
    var closing by remember{mutableStateOf<Int?>(null)}
    var name by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var captureShell by remember{mutableStateOf<NamedTerminalSession?>(null)}
    var proOpen by remember{mutableStateOf(initialPro)}
    val active=workspace.sessions.firstOrNull{it.id==workspace.active}?:workspace.sessions.first()
    val secondary=workspace.sessions.firstOrNull{it.id==workspace.secondary&&it.id!=active.id}
    BoxWithConstraints(modifier){
        // When the IME or a short landscape window reduces available height,
        // preserve the same live shell and shrink only its chrome.
        val dense=maxHeight<380.dp || WindowInsets.ime.getBottom(LocalDensity.current)>0
        Column(Modifier.fillMaxSize()){
            TerminalSessionToolbar(workspace.sessions,active,secondary,records!=null,
                onSelect=workspace::select,onCreate={workspace.create()},onPro={proOpen=true},
                onRename={renaming=active.id;name=active.label;error=""},onCapture={captureShell=active},
                onClose={if(active.terminal.session?.isRunning==true&&!active.terminal.ended)closing=active.id else workspace.remove(active.id)},
                onSplit=workspace::split)
            if(!dense)Text("Hidden shells stay open · no automatic input replay",Modifier.padding(horizontal=8.dp,vertical=2.dp),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines=2,overflow=TextOverflow.Ellipsis)
            if(secondary==null){
                LaunchedEffect(active.id){if(active.terminal.session==null)active.terminal.start(directory,options.terminalScrollback)}
                key(active.id){TerminalPane(active.terminal,directory,Modifier.fillMaxWidth().weight(1f),options,compact=dense)}
            }else{
                LaunchedEffect(active.id,secondary.id){
                    if(active.terminal.session==null)active.terminal.start(directory,options.terminalScrollback)
                    if(secondary.terminal.session==null)secondary.terminal.start(directory,options.terminalScrollback)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)){
                    if(maxWidth>=600.dp){
                        Row(Modifier.fillMaxSize()){
                            key(active.id){TerminalPane(active.terminal,directory,Modifier.weight(1f).fillMaxHeight(),options,compact=dense)}
                            key(secondary.id){TerminalPane(secondary.terminal,directory,Modifier.weight(1f).fillMaxHeight(),options,compact=dense)}
                        }
                    }else Column(Modifier.fillMaxSize()){
                        key(active.id){TerminalPane(active.terminal,directory,Modifier.weight(1f).fillMaxWidth(),options,compact=true)}
                        key(secondary.id){TerminalPane(secondary.terminal,directory,Modifier.weight(1f).fillMaxWidth(),options,compact=true)}
                    }
                }
            }
        }
    }
    if(proOpen)TerminalProDialog(primary,{proOpen=false},taskGate=taskGate)
    if(records!=null)captureShell?.let{selected->PtyCaptureDialog(selected,records){captureShell=null}}
    closing?.let{id->AlertDialog(onDismissRequest={closing=null},title={Text("End active named shell?")},text={Text("Its running command may be interrupted. Other sessions are unaffected.")},confirmButton={TextButton({workspace.remove(id);closing=null}){Text("End shell")}},dismissButton={TextButton({closing=null}){Text("Cancel")}})}
    renaming?.let{id->
        AlertDialog(onDismissRequest={renaming=null;error=""},title={Text("Rename shell")},text={
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedTextField(name,{name=it.take(32);error=""},Modifier.fillMaxWidth().testTag("pty-shell-name"),
                    label={Text("Name")},singleLine=true,isError=error.isNotBlank())
                if(error.isNotBlank())Text(error,Modifier.testTag("pty-shell-name-error"),
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={TextButton({
            try{workspace.rename(id,name);error="";renaming=null}catch(e:Exception){error=e.message.orEmpty()}
        },modifier=Modifier.testTag("pty-shell-name-save")){Text("Save")}},dismissButton={TextButton({renaming=null;error=""}){Text("Cancel")}})
    }
}
@Composable
internal fun TerminalCompletionRow(terminal:EmbeddedTerminal,directory:String,command:String,edit:(String)->Unit,busy:Boolean,taskGate:TerminalProjectTaskGate?=null){
    var paths by remember(directory){mutableStateOf(emptyList<String>())}
    var commandTools by remember{mutableStateOf(false)}
    LaunchedEffect(directory,command.substringBefore(' ')){
        paths=withContext(Dispatchers.IO){runCatching{terminal.completionNames(directory)}.getOrDefault(emptyList())}
    }
    val options=remember(command,paths){localTerminalCompletions(command,paths)}
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
        FilledTonalButton({commandTools=true},enabled=!busy,modifier=Modifier.heightIn(min=48.dp).testTag("terminal-pro-command-tools"),
            contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text("Command tools")}
        options.forEach{text->TextButton({edit(text)},enabled=!busy){Text(text)}}
    }
    if(commandTools)TerminalProDialog(terminal,{commandTools=false},command,edit,taskGate)
}

@Composable
internal fun TerminalBlocksPanel(book:TerminalRecordBook,busy:Boolean,openLink:((String,Int)->Unit)?,openLocal:((String)->Unit)?=null){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var search by remember{mutableStateOf("")}
    var expanded by remember{mutableStateOf<Int?>(null)}
    var message by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf("")}
    var confirmExport by remember{mutableStateOf(false)}
    var replay by remember{mutableStateOf<List<TerminalOutputReplay>>(emptyList())}
    var work by remember{mutableStateOf<Job?>(null)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        val content=pending;pending=""
        if(uri!=null&&content.isNotBlank())work=scope.launch{
            try{withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(content.toByteArray())}}
                message="Saved output-only recording."}
            catch(e:CancellationException){throw e}catch(e:Exception){message="Could not export recording"}
            finally{work=null}
        }
    }
    val load=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)work=scope.launch{
            try{
                replay=withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                        val buffer=ByteArray(8192);val out=java.io.ByteArrayOutputStream()
                        while(true){
                            currentCoroutineContext().ensureActive()
                            val n=input.read(buffer);if(n<0)break
                            require(out.size()+n<=1_048_576);out.write(buffer,0,n)
                        }
                        decodeTerminalOutputReplay(out.toString("UTF-8"))
                    }
                }
                message="Imported historical output only. No command was executed."
            }catch(e:CancellationException){throw e}catch(e:Exception){message="Invalid or oversized recording"}
            finally{work=null}
        }
    }
    SectionHeading("Observed Quick Run command blocks")
    Note("Actual exit, timeout and duration come from the command runner; output is bounded and high-signal sensitive commands/output are withheld from blocks and recording; original local Quick Run remains visible. Secret detection is not comprehensive. Blocks and optional recording stay in memory unless explicitly exported. Interactive PTY input/output is intentionally not recorded.")
    Row{
        Checkbox(book.recording,{book.recording=it},enabled=!busy&&work==null)
        Text("Record selected Quick Run output for export")
    }
    Row{
        TextButton({confirmExport=true},enabled=!busy&&work==null&&book.blocks.any{it.recorded}){Text("Export recording")}
        TextButton({load.launch(arrayOf("application/json","text/plain","*/*"))},enabled=work==null){Text("Replay saved output")}
        if(replay.isNotEmpty())TextButton({replay=emptyList()}){Text("Close replay")}
    }
    if(confirmExport)AlertDialog(onDismissRequest={confirmExport=false},title={Text("Export output-only recording?")},text={
        Note("Review recorded blocks before saving. Redaction is bounded and may not remove every secret. Export does not include command text or working directory and cannot replay commands.")
    },confirmButton={TextButton({
        confirmExport=false
        runCatching{book.export()}.onSuccess{pending=it;save.launch("terminal-output.json")}.onFailure{message="No valid bounded recording"}
    }){Text("Choose file")}},dismissButton={TextButton({confirmExport=false}){Text("Cancel")}})
    if(message.isNotBlank())Note(message)
    OutlinedTextField(search,{search=it.take(120)},label={Text("Search command blocks/output")},singleLine=true,modifier=Modifier.fillMaxWidth())
    if(replay.isNotEmpty()){
        Note("Historical imported playback; recorded status is unverified. Never executable.")
        replay.filter{it.output.contains(search,true)}.take(40).forEachIndexed{i,b->
            Note("Imported block "+(i+1)+" · "+(b.exit?.let{"Exit "+it}?:"No exit")+" · "+b.millis+" ms")
            SelectionContainer{Text(b.output,style=MaterialTheme.typography.bodySmall)}
        }
    }else book.blocks.withIndex().filter{(_,block)->block.command.contains(search,true)||block.output.contains(search,true)}.reversed().forEach{(index,block)->
        TextButton({expanded=if(expanded==index)null else index}){Text(block.command.take(180)+" · "+block.summary+" · "+block.millis+" ms")}
        if(expanded==index){
            if(block.recorded)Note("Recorded for optional output export")
            if(block.truncated)Note("Output truncated")
            TerminalVisualOutputPanel(block)
            if(openLocal!=null)astraTerminalLocalLinks(block.output).forEach{link->TextButton({openLocal(link.url)}){Text("Open local URL "+link.url)}}
            if(openLink!=null)safeTerminalLinks(block.output,block.relativeDirectory).forEach{link->
                TextButton({openLink(link.path,link.line)}){Text("Open "+link.path+":"+link.line)}
            }
        }
    }
}
