package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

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
    Column(modifier){
        Row(Modifier.fillMaxWidth().glass(radius=16).padding(horizontal=6.dp).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            workspace.sessions.forEach{s->
                FilterChip(active.id==s.id,{workspace.select(s.id)},label={Text(s.label)},modifier=Modifier.testTag("pty-session-"+s.id))
            }
            TextButton({workspace.create()},enabled=workspace.sessions.size<4,modifier=Modifier.testTag("pty-new-session")){Text("New shell")}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
            FilledTonalButton({proOpen=true},modifier=Modifier.heightIn(min=48.dp).testTag("terminal-pro-open"),
                contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text("Terminal Pro")}
            TextButton({renaming=active.id;name=active.label}){Text("Rename")}
            if(records!=null)TextButton({captureShell=active},modifier=Modifier.testTag("pty-capture-open")){Text("Session recorder")}
            if(active.id!=1)TextButton({if(active.terminal.session?.isRunning==true&&!active.terminal.ended)closing=active.id else workspace.remove(active.id)}){Text("Close named shell")}
            if(secondary!=null)TextButton({workspace.split(null)}){Text("Single pane")}
            else workspace.sessions.filter{it.id!=active.id}.forEach{s->
                TextButton({workspace.split(s.id)}){Text("Split with "+s.label)}
            }
        }
        if(error.isNotBlank())Note(error)
        Note("Independent shell sessions stay active when hidden. Closing the workspace ends all sessions. No terminal input is replayed automatically.")
        if(secondary==null){
            LaunchedEffect(active.id){if(active.terminal.session==null)active.terminal.start(directory,options.terminalScrollback)}
            key(active.id){TerminalPane(active.terminal,directory,Modifier.fillMaxWidth().weight(1f),options)}
        }else{
            LaunchedEffect(active.id,secondary.id){
                if(active.terminal.session==null)active.terminal.start(directory,options.terminalScrollback)
                if(secondary.terminal.session==null)secondary.terminal.start(directory,options.terminalScrollback)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)){
                if(maxWidth>=600.dp){
                    Row(Modifier.fillMaxSize()){
                        key(active.id){TerminalPane(active.terminal,directory,Modifier.weight(1f).fillMaxHeight(),options)}
                        key(secondary.id){TerminalPane(secondary.terminal,directory,Modifier.weight(1f).fillMaxHeight(),options)}
                    }
                }else Column(Modifier.fillMaxSize()){
                    key(active.id){TerminalPane(active.terminal,directory,Modifier.weight(1f).fillMaxWidth(),options,compact=true)}
                    key(secondary.id){TerminalPane(secondary.terminal,directory,Modifier.weight(1f).fillMaxWidth(),options,compact=true)}
                }
            }
        }
    }
    if(proOpen)TerminalProDialog(primary,{proOpen=false},taskGate=taskGate)
    if(records!=null)captureShell?.let{selected->PtyCaptureDialog(selected,records){captureShell=null}}
    closing?.let{id->AlertDialog(onDismissRequest={closing=null},title={Text("End active named shell?")},text={Text("Its running command may be interrupted. Other sessions are unaffected.")},confirmButton={TextButton({workspace.remove(id);closing=null}){Text("End shell")}},dismissButton={TextButton({closing=null}){Text("Cancel")}})}
    renaming?.let{id->
        AlertDialog(onDismissRequest={renaming=null},title={Text("Rename shell")},text={
            OutlinedTextField(name,{name=it.take(32)},label={Text("Name")},singleLine=true)
        },confirmButton={TextButton({
            try{workspace.rename(id,name);error="";renaming=null}catch(e:Exception){error=e.message.orEmpty()}
        }){Text("Save")}},dismissButton={TextButton({renaming=null}){Text("Cancel")}})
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
