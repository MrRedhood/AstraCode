package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.terminal.TerminalCommandRunner
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.*

@Composable
internal fun TerminalProDialog(primary:EmbeddedTerminal,close:()->Unit,quickCommand:String="",edit:((String)->Unit)?=null,
    taskGate:TerminalProjectTaskGate?=null){
    val context=LocalContext.current
    val store=primary.proStore
    val group=primary.workspaceSessions
    var page by remember{mutableStateOf(if(edit==null)"Sessions" else "Commands")}
    var runtime by remember{mutableStateOf<TermuxShell?>(null)}
    var runtimeError by remember{mutableStateOf("")}
    var tick by remember{mutableIntStateOf(0)}
    var taskRunning by remember{mutableStateOf(false)}
    LaunchedEffect(primary,tick){
        try{runtime=withContext(Dispatchers.IO){TermuxShell.get(context)};runtimeError=""}
        catch(e:CancellationException){throw e}catch(e:Exception){runtimeError="Local shell runtime is unavailable."}
    }
    AlertDialog(onDismissRequest={if(!taskRunning)close()},modifier=Modifier.testTag("terminal-pro-dialog"),
        title={Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Terminal,null,tint=MaterialTheme.colorScheme.primary)
            Column{Text("Terminal Pro");Text("Local shell workstation",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }},
        text={Column(Modifier.heightIn(max=540.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("Sessions","Runs","Profiles","Commands","Debugger").forEach{section->
                    FilterChip(page==section,{page=section},{Text(section)},enabled=!taskRunning,modifier=Modifier.testTag("terminal-pro-tab-"+section.lowercase()))
                }
            }
            if(runtimeError.isNotBlank()){Note(runtimeError);TextButton({tick++}){Text("Retry runtime")}}
            else if(runtime==null)LinearProgressIndicator(Modifier.fillMaxWidth())
            when(page){
                "Sessions"->TerminalProSessions(group)
                "Profiles"->TerminalProProfiles(store,runtime)
                "Commands"->TerminalProCommands(store,runtime,quickCommand,edit)
                "Debugger"->TerminalProDebugger(primary.projectDirectory(),store,runtime,taskGate){taskRunning=it}
                "Runs"->TerminalRunConfigsPanel(primary,runtime,taskGate){taskRunning=it}
            }
        }},
        confirmButton={TextButton(close,enabled=!taskRunning){Text("Close")}})
}

@Composable
private fun TerminalProCard(title:String,subtitle:String="",content:@Composable ColumnScope.()->Unit){
    OutlinedCard(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,style=MaterialTheme.typography.titleMedium)
            if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun TerminalProSessions(group:TerminalWorkspaceSessions){
    var status by remember{mutableStateOf("")}
    var saved by remember{mutableStateOf(group.savedLayout()!=null)}
    var drafts by remember{mutableStateOf<List<TerminalSessionDraft>?>(null)}
    var observed by remember{mutableStateOf(emptySet<Int>())}
    var terminating by remember{mutableStateOf<Pair<NamedTerminalSession,String>?>(null)}
    TerminalProCard("Managed processes","Only the local PTYs owned by this workspace are listed."){
        group.sessions.forEach{s->
            val shell=s.terminal.session
            val running=shell?.isRunning==true&&!s.terminal.ended
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Column(Modifier.weight(1f)){
                        Text(s.label,style=MaterialTheme.typography.titleSmall)
                        Text(if(running)"PID "+shell?.pid+" · Running" else if(shell!=null)"Exited" else "Not started",
                            color=if(running)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style=MaterialTheme.typography.labelMedium)
                    }
                    TextButton({s.terminal.captureRunId?.let{terminating=s to it}},enabled=running&&s.terminal.captureRunId!=null,
                        modifier=Modifier.testTag("terminal-pro-stop-"+s.id)){Text("Stop")}
                }
            }
        }
    }
    TerminalProCard("Session recovery","Save launch directories, names, active shell and split selection. Relaunching starts new processes; live jobs, credentials, command history and transient shell variables are never restored."){
        Button({
            val snapshots=group.sessions.map{s->s to s.terminal.reviewedDirectory()}
            drafts=snapshots.map{(s,cwd)->TerminalSessionDraft(s.id,s.label,cwd.first)}
            observed=snapshots.filter{it.second.second}.map{it.first.id}.toSet()
        },modifier=Modifier.testTag("terminal-pro-save-layout")){Text("Review and save shell layout")}
        if(saved){Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton({runCatching{group.restoreSavedLayout()}.onSuccess{status="Saved launch layout restored."}.onFailure{status=it.message.orEmpty()}},
                enabled=group.sessions.none{it.terminal.session?.isRunning==true}){Text("Restore")}
            TextButton({runCatching{group.forgetLayout()}.onSuccess{saved=false;status="Saved layout removed."}.onFailure{status=it.message.orEmpty()}}){Text("Forget")}
        }}
    }
    if(status.isNotBlank())Note(status)
    drafts?.let{review->
        AlertDialog(onDismissRequest={drafts=null},title={Text("Review saved shell layout")},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                review.forEachIndexed{i,entry->
                    Text(entry.name+if(entry.id in observed)" · observed process directory" else " · launch directory fallback",
                        style=MaterialTheme.typography.labelMedium)
                    OutlinedTextField(entry.relative,{value->drafts=review.toMutableList().apply{set(i,entry.copy(relative=value.take(512)))}},
                        singleLine=true,label={Text("Workspace-relative folder; blank = root")},modifier=Modifier.fillMaxWidth())
                }
            }
        },confirmButton={TextButton({
            runCatching{group.saveReviewedLayout(review)}.onSuccess{saved=true;drafts=null;status="Layout saved. New app sessions restore it."}
                .onFailure{status=it.message.orEmpty();drafts=null}
        }){Text("Save layout")}},dismissButton={TextButton({drafts=null}){Text("Cancel")}})
    }
    terminating?.let{(item,token)->AlertDialog(onDismissRequest={terminating=null},title={Text("Stop "+item.label+"?")},
        text={Text("End this exact shell and interrupt its running command. Other sessions are unaffected.")},
        confirmButton={TextButton({
            if(item in group.sessions&&item.terminal.captureRunId==token){item.terminal.close();status="Shell closed."}
            else status="Shell changed; no process was stopped."
            terminating=null
        }){Text("Stop shell")}},dismissButton={TextButton({terminating=null}){Text("Cancel")}})}
}

@Composable
private fun TerminalProProfiles(store:TerminalProStore,runtime:TermuxShell?){
    var selected by remember{mutableStateOf(store.profile())}
    var values by remember{mutableStateOf(store.environment())}
    var name by remember{mutableStateOf("")}
    var value by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    TerminalProCard("Shell profile","Applied to newly started interactive sessions. Existing sessions stay unchanged. Optional shells must be installed."){
        TerminalShellProfile.entries.forEach{profile->
            val executable=runtime?.profileExecutable(profile)
            val installed=executable!=null
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                RadioButton(selected==profile,{runCatching{store.saveProfile(profile)}.onSuccess{selected=profile;status="Saved for next shell."}.onFailure{status=it.message.orEmpty()}},
                    enabled=installed,modifier=Modifier.testTag("terminal-pro-profile-"+profile.tool))
                Column(Modifier.weight(1f)){
                    Text(profile.title)
                    Text(when{
                        executable!=null&&executable.source==TerminalToolSource.DIRECT->"Installed · native package"
                        executable!=null->"Installed · APK bundle"
                        runtime==null->"Checking runtime"
                        profile in setOf(TerminalShellProfile.ZSH,TerminalShellProfile.FISH)&&!runtime.developer->"Requires Direct Release"
                        else->"Not installed · use Toolchains"
                    },style=MaterialTheme.typography.labelMedium,
                        color=if(installed)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    TerminalProCard("Project environment","Non-secret variables for new interactive shells, reviewed direct Quick Run and this debugger. Runtime keys are protected. This is local configuration, not a credential vault."){
        values.toSortedMap().forEach{(key,data)->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(key,fontFamily=FontFamily.Monospace);Text(data.take(100),style=MaterialTheme.typography.bodySmall)}
                TextButton({runCatching{store.saveEnvironment(values-key)}.onSuccess{values=values-key;status="Variable removed."}.onFailure{status=it.message.orEmpty()}}){Text("Remove")}
            }
        }
        OutlinedTextField(name,{name=it.take(50)},label={Text("Variable name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(value,{value=it.take(1024)},label={Text("Non-secret value")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Button({
            val key=name.trim();val next=values+(key to value)
            runCatching{store.saveEnvironment(next)}.onSuccess{values=next;name="";value="";status="Variable saved."}.onFailure{status=it.message.orEmpty()}
        },enabled=name.isNotBlank(),modifier=Modifier.testTag("terminal-pro-env-save")){Text("Save variable")}
    }
    if(status.isNotBlank())Note(status)
}

@Composable
private fun TerminalProCommands(store:TerminalProStore,runtime:TermuxShell?,quick:String,edit:((String)->Unit)?){
    val scope=rememberCoroutineScope()
    var name by remember{mutableStateOf("")}
    var command by remember{mutableStateOf(quick.take(2048))}
    var argument by remember{mutableStateOf("")}
    var bookmarks by remember{mutableStateOf(store.bookmarks())}
    var dependencyInput by remember{mutableStateOf(quick.take(2048))}
    var tools by remember{mutableStateOf(emptyList<Pair<String,TerminalToolSource>>())}
    var status by remember{mutableStateOf("")}
    var checking by remember{mutableStateOf(false)}
    TerminalProCard("Command dependency checker","Inspect tool names used by the reviewed Bash/Quick Run environment. Presence is not a runtime or compatibility test; scripts, substitutions and transitive dependencies need manual inspection."){
        OutlinedTextField(dependencyInput,{dependencyInput=it.take(2048);tools=emptyList()},label={Text("Command or pipeline")},
            modifier=Modifier.fillMaxWidth(),maxLines=3,enabled=!checking)
        Button({
            val active=runtime?:return@Button;val input=dependencyInput
            checking=true;tools=emptyList();status=""
            scope.launch{try{
                tools=withContext(Dispatchers.IO){terminalDependencyNames(input).map{it to terminalToolSource(active,it)}}
            }catch(e:CancellationException){throw e}catch(e:Exception){status=e.message.orEmpty()}finally{checking=false}}
        },enabled=runtime!=null&&!checking&&dependencyInput.isNotBlank(),modifier=Modifier.testTag("terminal-pro-check-tools")){Text("Check installed tools")}
        if(checking)LinearProgressIndicator(Modifier.fillMaxWidth())
        tools.forEach{(tool,source)->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(tool,Modifier.weight(1f),fontFamily=FontFamily.Monospace)
            Text(source.label,color=if(source.available)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style=MaterialTheme.typography.labelMedium)
        }}
        if(tools.any{!it.second.available})Note("Install missing supported native tools in Toolchains. The standard APK can use its bundled tools and Android commands; new native packages require Direct Release.")
    }
    TerminalProCard("Command bookmarks","Save a command template without credentials. Optional {{arg}} must be a standalone unquoted placeholder. Loading only fills Quick Run; it never executes."){
        OutlinedTextField(name,{name=it.take(40)},label={Text("Bookmark name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(command,{command=it.take(2048)},label={Text("Command template")},modifier=Modifier.fillMaxWidth(),maxLines=3)
        Button({
            val entry=CommandBookmark(name.trim(),command.trim())
            val next=bookmarks.filterNot{it.name==entry.name}+entry
            runCatching{validateCommandBookmark(entry);terminalBookmarkDraft(entry,"sample");store.saveBookmarks(next)}
                .onSuccess{bookmarks=next;name="";status="Bookmark saved."}.onFailure{status=it.message.orEmpty()}
        },enabled=name.isNotBlank()&&command.isNotBlank(),modifier=Modifier.testTag("terminal-pro-bookmark-save")){Text("Save bookmark")}
        if(bookmarks.any{"{{arg}}" in it.command})OutlinedTextField(argument,{argument=it.take(512)},label={Text("Literal argument")},singleLine=true,modifier=Modifier.fillMaxWidth())
        bookmarks.forEach{bookmark->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(10.dp)){
                    Text(bookmark.name,style=MaterialTheme.typography.titleSmall)
                    Text(bookmark.command,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                    Row{
                        if(edit!=null)TextButton({
                            runCatching{terminalBookmarkDraft(bookmark,argument)}.onSuccess{edit(it);status="Loaded into Quick Run. Review before running."}
                                .onFailure{status=it.message.orEmpty()}
                        }){Text("Load command")}
                        TextButton({runCatching{store.saveBookmarks(bookmarks-bookmark)}.onSuccess{bookmarks=bookmarks-bookmark;status="Bookmark removed."}
                            .onFailure{status=it.message.orEmpty()}}){Text("Remove")}
                    }
                }
            }
        }
    }
    if(status.isNotBlank())Note(status)
}
private data class BashReview(val path:String,val digest:String,val source:String)
private fun terminalBashReview(root:File,path:String):BashReview{
    require(path.matches(Regex("[A-Za-z0-9_.+ /-]{1,220}"))&&path.endsWith(".sh")&&path.split('/').all{it.isNotBlank()&&it!="."&&it!=".."&&it!=".git"&&!it.startsWith(".astracode-")})
    val file=File(root.canonicalFile,path)
    require(file.canonicalFile==file.absoluteFile&&file.isFile&&file.length() in 1..262144){"Choose a saved small shell script"}
    val bytes=Files.newInputStream(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use{input->
        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
        while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=262144);out.write(buffer,0,n)}
        out.toByteArray()
    }
    require(bytes.size<=262144)
    val source=bytes.decodeToString(throwOnInvalidSequence=true)
    require('\u0000' !in source)
    val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    val visible=if(terminalRetentionSensitive("",source))"[Review sensitive source in the editor; tracing is disabled for this script.]" else safeTerminalDisplay(source.take(6000))
    return BashReview(path,digest,visible)
}
@Composable
private fun TerminalProDebugger(root:File,store:TerminalProStore,runtime:TermuxShell?,taskGate:TerminalProjectTaskGate?,taskRunning:(Boolean)->Unit){
    val scope=rememberCoroutineScope()
    var path by remember{mutableStateOf("")}
    var reviewed by remember{mutableStateOf<BashReview?>(null)}
    var confirmation by remember{mutableStateOf(false)}
    var task by remember{mutableStateOf<Job?>(null)}
    var output by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    fun run(trace:Boolean){
        if(task!=null)return
        val active=runtime?:return
        val receipt=reviewed?:return
        val gate=if(trace) taskGate else null
        if(trace){
            if(gate==null){status="Open this tool from the active private project to trace.";return}
            if(!runCatching{gate.tryBegin()}.getOrDefault(false)){status="Save open drafts and finish other workspace tasks before tracing.";return}
            taskRunning(true)
        }
        val launched=scope.launch(start=CoroutineStart.UNDISPATCHED){
            status=if(trace)"Tracing reviewed script…" else "Checking syntax…";output=""
            try{
                val result=runInterruptible(Dispatchers.IO){
                    val fresh=terminalBashReview(root,receipt.path)
                    require(fresh.digest==receipt.digest){"Script changed. Review again."}
                    if(trace)require(!fresh.source.startsWith("[Review sensitive")){"Sensitive script cannot be traced"}
                    val options=if(trace)"-x" else "-n"
                    val command=terminalShellQuote(active.bash)+" "+options+" -- "+terminalShellQuote(receipt.path)
                    TerminalCommandRunner(root,maxOutputCharacters=24000,maximumTimeoutMillis=60_000,
                        shellOverride=active.bash,shellEnvironment=mergeTerminalProjectEnvironment(active.environment(root),store.environment())).execute(command,timeoutMillis=30_000)
                }
                val captured=result.standardOutput+"\n"+result.standardError
                output=if(terminalRetentionSensitive("",captured))"[Possible sensitive trace withheld.]" else safeTerminalDisplay(captured).take(20000)
                status=(if(result.timedOut)"Timed out" else "Exit "+result.exitCode)+" · "+result.durationMillis+" ms"+if(result.outputTruncated)" · truncated"else""
            }catch(e:CancellationException){status="Cancelled.";throw e}catch(e:Exception){status=e.message.orEmpty()}
            finally{
                try{if(gate!=null)withContext(NonCancellable){runCatching{gate.finish()}}}
                finally{if(trace)taskRunning(false);task=null}
            }
        }
        task=launched.takeIf{it.isActive}
    }
    TerminalProCard("Bash script debugger","Syntax check does not execute the script body. Trace executes the reviewed saved script and observes Bash expanded commands, including variables. It is not an OS sandbox or a full step debugger."){
        OutlinedTextField(path,{path=it.take(220);reviewed=null;output=""},label={Text("Workspace script (.sh)")},
            modifier=Modifier.fillMaxWidth().testTag("terminal-pro-script-path"),singleLine=true,enabled=task==null&&!confirmation)
        Button({
            val input=path
            task=scope.launch{try{reviewed=withContext(Dispatchers.IO){terminalBashReview(root,input)};status="Reviewed saved script: "+reviewed?.digest?.take(12)}
                catch(e:CancellationException){throw e}catch(e:Exception){reviewed=null;status=e.message.orEmpty()}finally{task=null}}
        },enabled=task==null&&!confirmation&&path.isNotBlank(),modifier=Modifier.testTag("terminal-pro-script-review")){Text("Review script")}
        reviewed?.let{review->
            Note("First 6,000 source characters. Review the entire file in the editor before tracing.")
            SelectionContainer{Text(review.source,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton({run(false)},enabled=task==null&&!confirmation&&runtime!=null){Text("Syntax check")}
                Button({confirmation=true},enabled=task==null&&!confirmation&&runtime!=null&&taskGate!=null&&!review.source.startsWith("[Review sensitive"),modifier=Modifier.testTag("terminal-pro-script-trace")){Text("Trace script")}
            }
        }
        if(task!=null){LinearProgressIndicator(Modifier.fillMaxWidth());TextButton({task?.cancel()},modifier=Modifier.testTag("terminal-pro-script-cancel")){Text("Cancel")}
        }
        if(taskGate==null)Note("Trace execution is available only through the active private workspace task gate.")
        if(status.isNotBlank())Note(status)
        if(output.isNotBlank())SelectionContainer{Text(output,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
    }
    if(confirmation)TerminalProCard("Execute reviewed script with Bash tracing?","This runs the actual script with AstraCode permissions. It may write files, start processes, or access the network if the script requests it. Expanded variable values may appear locally. Only run your own trusted script."){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Button({confirmation=false;run(true)},enabled=task==null&&taskGate!=null,modifier=Modifier.testTag("terminal-pro-script-confirm")){Text("Run trace")}
            TextButton({confirmation=false}){Text("Cancel")}
        }
    }
}

@Composable
internal fun TerminalVisualOutputPanel(block:LocalCommandBlock){
    var filter by remember(block){mutableStateOf(TerminalFilter.ALL)}
    var query by remember(block){mutableStateOf("")}
    var chart by remember(block){mutableStateOf(false)}
    val metrics=remember(block){terminalMetrics(block.output)}
    val display=remember(block,filter,query){terminalFilteredOutput(block.output,filter,query)}
    TerminalProCard("Output explorer","Actual command output only · "+block.summary+" · up to 300 matching lines"){
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TerminalFilter.entries.forEach{f->FilterChip(f==filter,{filter=f;chart=false},{Text(f.label)})}
            if(metrics.isNotEmpty())FilterChip(chart,{chart=!chart},{Text("Chart")},modifier=Modifier.testTag("terminal-pro-output-chart"))
        }
        if(chart){
            val maximum=if(metrics.all{it.percent})100.0 else metrics.maxOf{it.value}.coerceAtLeast(1.0)
            metrics.forEach{metric->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text(metric.label,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                    Text(metric.value.toString()+if(metric.percent)"%"else"",style=MaterialTheme.typography.labelMedium)
                }
                LinearProgressIndicator(progress={(metric.value/maximum).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            }
            Note(if(metrics.all{it.percent})"Literal percentages in reported output, not independently verified progress." else "Bars compare explicit nonnegative two-column numeric values from the output.")
        }else{
            OutlinedTextField(query,{query=it.take(120)},label={Text("Contains")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            SelectionContainer{Text(display.ifBlank{"No matching lines"},fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
        }
    }
}
