package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

private fun terminalRunMessage(error:Throwable):String{
    val message=error.message.orEmpty()
    return if(terminalRetentionSensitive("",message))"Operation failed; sensitive details withheld."
        else safeTerminalDisplay(message).take(250).ifBlank{"Operation failed."}
}
@Composable
private fun RunConfigCard(title:String,detail:String="",modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    OutlinedCard(shape=RoundedCornerShape(18.dp),modifier=modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,style=MaterialTheme.typography.titleMedium)
            if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
@Composable
internal fun TerminalRunConfigsPanel(primary:EmbeddedTerminal,runtime:TermuxShell?,taskGate:TerminalProjectTaskGate?,onTaskRunning:(Boolean)->Unit){
    val context=LocalContext.current
    val root=primary.projectDirectory()
    val store=remember(root){TerminalRunStore(context,root)}
    val scope=rememberCoroutineScope()
    val currentGate by rememberUpdatedState(taskGate)
    val runningChange by rememberUpdatedState(onTaskRunning)
    var loading by remember(root){mutableStateOf(true)}
    var loadError by remember(root){mutableStateOf(false)}
    var configs by remember(root){mutableStateOf(emptyList<TerminalRunConfig>())}
    var receipts by remember(root){mutableStateOf(emptyList<TerminalRunReceipt>())}
    var keepHistory by remember(root){mutableStateOf(true)}
    var page by remember(root){mutableStateOf("Library")}
    var editing by remember(root){mutableStateOf<TerminalRunConfig?>(null)}
    var expected by remember(root){mutableStateOf<TerminalRunConfig?>(null)}
    var confirm by remember(root){mutableStateOf<TerminalRunConfig?>(null)}
    var delete by remember(root){mutableStateOf<TerminalRunConfig?>(null)}
    var clear by remember(root){mutableStateOf(false)}
    var checkConfig by remember(root){mutableStateOf<TerminalRunConfig?>(null)}
    var readiness by remember(root){mutableStateOf(emptyList<TerminalRunReadiness>())}
    var work by remember(root){mutableStateOf<Job?>(null)}
    var job by remember(root){mutableStateOf<Job?>(null)}
    var message by remember(root){mutableStateOf("")}
    val flow=remember(root){MutableStateFlow<TerminalRunProgress?>(null)}
    val progress by flow.collectAsState()
    val inTask=job!=null
    fun refresh(){
        work=scope.launch{
            loading=true;loadError=false
            try{
                val result=withContext(Dispatchers.IO){Triple(store.configs(),store.receipts(),store.historyEnabled())}
                configs=result.first;receipts=result.second;keepHistory=result.third
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){loadError=true;message=terminalRunMessage(error)}
            finally{loading=false;work=null}
        }
    }
    LaunchedEffect(store){refresh()}
    fun run(config:TerminalRunConfig){
        if(job!=null||work!=null)return
        val activeRuntime=runtime
        if(activeRuntime==null){message="Install a compatible shell toolchain first.";return}
        val gate=currentGate
        if(gate==null){message="Open this tool from the active private project.";return}
        if(!config.connected&&config.steps.any(::terminalStepNeedsNetwork)){message="This saved configuration needs a connected profile. Edit and explicitly enable it before running.";return}
        if(config.connected&&AstraOfflineNetwork.enabled){message="AstraOffline blocks connected run configurations.";return}
        if(!runCatching{gate.tryBegin()}.getOrDefault(false)){message="Save open drafts and finish other workspace tasks before running.";return}
        runningChange(true)
        flow.value=null;message="Starting reviewed sequence…"
        val launched=scope.launch(start=CoroutineStart.UNDISPATCHED){
            try{
                val result=runInterruptible(Dispatchers.IO){
                    require(store.configs().firstOrNull{it.id==config.id}==config){"Configuration changed. Review again."}
                    val lease=if(config.connected)AstraOfflineNetwork.beginExternal() else null
                    try{
                        TerminalTaskRunner(root,{tool->terminalToolAvailable(activeRuntime,tool)}){step,command,cwd,onLine->
                            primary.projectCommandRunner().execute(command,cwd,timeoutMillis=step.timeoutSeconds*1000L,onOutputLine=onLine)
                        }.run(config,store::record){flow.value=it}
                    }finally{lease?.close()}
                }
                message=result.detail
            }catch(cancel:CancellationException){
                message=flow.value?.detail?.ifBlank{"Cancelled."}?:"Cancelled before any reviewed step started."
                throw cancel
            }catch(error:Exception){message=terminalRunMessage(error)}
            finally{
                // The runner's interruptible process-group cleanup and journal update complete
                // before releasing the busy gate. The hosting workspace controls navigation.
                // Reload actual persisted records instead of implying an in-memory result was saved.
                try{
                    val retained=withContext(NonCancellable+Dispatchers.IO){runCatching{store.receipts()}.getOrNull()}
                    if(retained!=null)receipts=retained
                }finally{
                    try{withContext(NonCancellable){runCatching{gate.finish()}}}
                    finally{runningChange(false);job=null}
                }
            }
        }
        job=launched.takeIf{it.isActive}
    }
    RunConfigCard("Project Runs","Build, test and run repeatable local command sequences. Each invocation is reviewed; no automatic replay, remote worker or AI model is used."){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.PlayCircle,null,tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start=8.dp)){
                Text(root.name,style=MaterialTheme.typography.titleSmall)
                Text(configs.size.toString()+" configurations · "+receipts.size+" receipts",style=MaterialTheme.typography.labelMedium)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilterChip(page=="Library",{page="Library"},{Text("Configurations")},enabled=!inTask)
            FilterChip(page=="Discover",{page="Discover"},{Text("Discover tasks")},enabled=!inTask&&work==null&&editing==null)
            FilterChip(page=="Receipts",{page="Receipts"},{Text("Run receipts")},enabled=!inTask)
        }
        if(loading||work!=null)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(loadError){Note("Could not safely load the local configuration library.");TextButton({refresh()},enabled=work==null){Text("Retry")}}
        if(taskGate==null)Note("Execution is available only through the host workspace's reviewed task gate.")
    }
    progress?.let{run->
        TerminalRunProgressCard(run,inTask,{job?.cancel()},taskGate?.openSource)
    }
    if(message.isNotBlank())Note(message)
    if(loading||loadError)return
    // Keep confirmation in the same scrolling window. Stacking an AlertDialog inside
    // Terminal Pro's dialog races Android 8 window focus/touch dispatch on some phones.
    confirm?.let{config->
        RunConfigCard("Execute reviewed sequence?","Review every exact invocation before running.",Modifier.testTag("terminal-run-review-card")){
            Text(config.name,style=MaterialTheme.typography.titleMedium)
            Note(if(config.connected)"This connected profile holds a managed network lease and is blocked in AstraOffline mode."
                else "Local profile blocks recognized direct network commands. Trusted project programs or scripts can still request network access; use airplane mode for strict disconnection.")
            Note("Programs run with AstraCode's Android permissions. They may modify project files, run script code or affect other authorized local resources. Each one-shot Bash launch applies the current non-secret project terminal environment; steps have independent shell state.")
            config.steps.forEachIndexed{i,step->
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text((i+1).toString()+". "+step.label,style=MaterialTheme.typography.titleSmall)
                    SelectionContainer{Text(terminalRunCommand(step),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                    Text("Folder: "+step.directory.ifBlank{"workspace root"}+" · Timeout "+step.timeoutSeconds+" s",style=MaterialTheme.typography.labelSmall)
                }
            }
            if(config.connected&&AstraOfflineNetwork.enabled)Note("AstraOffline is currently enabled. This connected configuration cannot start.")
            val requiresConnected=config.steps.any(::terminalStepNeedsNetwork)
            if(requiresConnected&&!config.connected)Note("This older saved configuration contains a recognized connected command. Cancel and edit it to enable the connected profile, or use an installed offline tool.")
            config.origin?.let{Note("Manifest source: "+it.path+". Any byte change requires rediscovery and fresh review; referenced source files, includes and dependencies are not fingerprinted.")}
            Note("Execution uses the exact saved argv after a new readiness check and stops on failure, cancellation or timeout.")

            Button({confirm=null;run(config)},enabled=job==null&&work==null&&runtime!=null&&taskGate!=null&&(!requiresConnected||config.connected)&&(!config.connected||!AstraOfflineNetwork.enabled),
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("terminal-run-confirm")){Text("Run locally")}
            TextButton({confirm=null},modifier=Modifier.fillMaxWidth()){Text("Cancel")}
        }
        return
    }
    if(page=="Discover"){
        TerminalTaskDiscoveryPanel(root,enabled=!inTask&&work==null&&configs.size<20,onImport={task->
            expected=null;editing=terminalDiscoveredRun(task);page="Library"
        })
    }else if(page=="Library"){
        if(editing==null){
            Button({
                expected=null
                editing=TerminalRunConfig(newTerminalRunId(),"New run",false,listOf(TerminalRunStep("Inspect","pwd",emptyList(),"",30)))
            },enabled=!inTask&&work==null&&configs.size<20,modifier=Modifier.testTag("terminal-run-new")){Text("New configuration")}
            if(configs.isEmpty())Note("Create a named configuration to run the same local steps without retyping commands.")
            configs.forEach{config->
                RunConfigCard(config.name,config.steps.size.toString()+" ordered step(s) · "+config.steps.sumOf{it.timeoutSeconds}+" s maximum · "+if(config.connected)"Connected profile"else"Local profile"){
                    // Primary action stays in the vertical document, never inside a nested horizontal scroller.
                    Button({confirm=config},enabled=!inTask&&work==null&&runtime!=null&&taskGate!=null,
                        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("terminal-run-review-"+config.id)){Text("Review run")}
                    config.origin?.let{Note("Discovered from "+it.path+" · rechecked before execution")}
                    if(!config.connected&&config.steps.any(::terminalStepNeedsNetwork))Note("Connected profile now required; edit before running.")
                    config.steps.forEachIndexed{i,step->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text((i+1).toString(),Modifier.width(26.dp),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)){
                                Text(step.label,style=MaterialTheme.typography.titleSmall)
                                Text(step.executable+" · "+step.arguments.size+" literal arg(s) · "+step.directory.ifBlank{"root"},
                                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                    }
                    if(checkConfig==config){
                        readiness.forEach{row->
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Text(row.label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                                Text(if(row.ready)"Ready"else if(!row.executableReady&&!row.directoryReady)"Missing tool + folder"else if(!row.executableReady)"Missing tool"else"Missing folder",
                                    color=if(row.ready)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelMedium)
                            }
                        }
                        Note("Readiness checks the installed executable and folder only. It does not guarantee project dependencies, script behavior or success.")
                    }
                    OutlinedButton({
                            val activeRuntime=runtime?:return@OutlinedButton
                            checkConfig=null;readiness=emptyList()
                            work=scope.launch{
                                try{readiness=withContext(Dispatchers.IO){terminalRunPreflight(config,root){terminalToolAvailable(activeRuntime,it)}};checkConfig=config}
                                catch(cancel:CancellationException){throw cancel}catch(error:Exception){message=terminalRunMessage(error)}
                                finally{work=null}
                            }
                    },enabled=!inTask&&work==null&&runtime!=null,modifier=Modifier.fillMaxWidth()){Text("Check readiness")}
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        TextButton({expected=config;editing=config},enabled=!inTask&&work==null){Text("Edit")}
                        TextButton({delete=config},enabled=!inTask&&work==null){Text("Remove")}
                    }
                }
            }
        }
        editing?.let{draft->
            TerminalRunConfigEditor(draft,{editing=it},enabled=!inTask&&work==null,
                save={
                    val previous=expected;val edited=editing
                    if(edited!=null)work=scope.launch{
                        try{
                            val result=withContext(Dispatchers.IO){store.upsert(edited,previous);store.configs()}
                            configs=result;editing=null;expected=null;checkConfig=null;readiness=emptyList();message="Configuration saved."
                        }catch(cancel:CancellationException){throw cancel}catch(error:Exception){message=terminalRunMessage(error)}
                        finally{work=null}
                    }
                },cancel={editing=null;expected=null})
        }
    }else TerminalRunReceiptLibrary(receipts,keepHistory,inTask||work!=null,
        toggle={enabled->
            work=scope.launch{
                try{withContext(Dispatchers.IO){store.setHistoryEnabled(enabled)};keepHistory=enabled;message=if(enabled)"Local metadata receipts enabled."else"New runs will not keep receipts."}
                catch(cancel:CancellationException){throw cancel}catch(error:Exception){message=terminalRunMessage(error)}
                finally{work=null}
            }
        },clear={clear=true})

    delete?.let{config->
        AlertDialog(onDismissRequest={delete=null},title={Text("Remove configuration?")},
            text={Text("Remove "+config.name+" from the local library. No project file or metadata receipt is deleted.")},
            confirmButton={TextButton({
                delete=null
                work=scope.launch{
                    try{configs=withContext(Dispatchers.IO){store.remove(config);store.configs()};message="Configuration removed.";checkConfig=null}
                    catch(cancel:CancellationException){throw cancel}catch(error:Exception){message=terminalRunMessage(error)}
                    finally{work=null}
                }
            }){Text("Remove")}},dismissButton={TextButton({delete=null}){Text("Cancel")}})
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("Clear local run receipts?")},
        text={Text("Remove all saved run metadata for this project. Named configurations and project files stay unchanged.")},
        confirmButton={TextButton({
            clear=false
            work=scope.launch{
                try{withContext(Dispatchers.IO){store.clearHistory()};receipts=emptyList();message="Local run receipts cleared."}
                catch(cancel:CancellationException){throw cancel}catch(error:Exception){message=terminalRunMessage(error)}
                finally{work=null}
            }
        }){Text("Clear receipts")}},dismissButton={TextButton({clear=false}){Text("Cancel")}})
}

@Composable
private fun TerminalRunConfigEditor(config:TerminalRunConfig,change:(TerminalRunConfig)->Unit,enabled:Boolean,save:()->Unit,cancel:()->Unit){
    var selected by remember(config.id){mutableIntStateOf(0)}
    val active=selected.coerceIn(0,config.steps.lastIndex)
    val step=config.steps[active]
    fun edit(next:TerminalRunStep)=change(config.copy(steps=config.steps.toMutableList().apply{set(active,next)}))
    RunConfigCard("Edit run configuration","Use a non-secret name, an installed program, and independent literal arguments. For shell scripts, select Bash or sh and pass the script file as an argument."){
        val editableInvocation=enabled&&config.origin==null
        config.origin?.let{Note("Discovered from "+it.path+". Invocation is fixed to the reviewed candidate; use a manual configuration to customize arguments or steps.")}
        OutlinedTextField(config.name,{change(config.copy(name=it.take(48)))},enabled=enabled,modifier=Modifier.fillMaxWidth(),
            singleLine=true,label={Text("Configuration name")},)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("Connected profile");Text("Required for recognized network commands and Gradle wrapper bootstrap",style=MaterialTheme.typography.bodySmall)
            }
            Switch(config.connected,{change(config.copy(connected=it))},enabled=enabled)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            config.steps.forEachIndexed{i,item->FilterChip(active==i,{selected=i},{Text((i+1).toString()+": "+item.label)},enabled=enabled)}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton({
                selected=config.steps.size
                change(config.copy(steps=config.steps+TerminalRunStep("Step "+(config.steps.size+1),"pwd",emptyList(),"",120)))
            },enabled=editableInvocation&&config.steps.size<6){Text("Add step")}
            TextButton({
                change(config.copy(steps=config.steps.filterIndexed{i,_->i!=active}));selected=(active-1).coerceAtLeast(0)
            },enabled=editableInvocation&&config.steps.size>1){Text("Remove step")}
            TextButton({
                val rows=config.steps.toMutableList();rows.removeAt(active);rows.add(active-1,step);selected=active-1;change(config.copy(steps=rows))
            },enabled=editableInvocation&&active>0){Text("Move up")}
            TextButton({
                val rows=config.steps.toMutableList();rows.removeAt(active);rows.add(active+1,step);selected=active+1;change(config.copy(steps=rows))
            },enabled=editableInvocation&&active<config.steps.lastIndex){Text("Move down")}
        }
        OutlinedTextField(step.label,{edit(step.copy(label=it.take(48)))},enabled=enabled,singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text("Step label")})
        OutlinedTextField(step.executable,{edit(step.copy(executable=it.take(64)))},enabled=editableInvocation,singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text("Executable name")})
        OutlinedTextField(step.directory,{edit(step.copy(directory=it.take(300)))},enabled=editableInvocation,singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text("Workspace-relative folder (blank = root)")})
        var timeoutText by remember(config.id,active){mutableStateOf(step.timeoutSeconds.toString())}
        OutlinedTextField(timeoutText,{value->
            val clean=value.filter(Char::isDigit).take(3)
            timeoutText=clean
            edit(step.copy(timeoutSeconds=clean.toIntOrNull()?:0))
        },enabled=enabled,singleLine=true,label={Text("Timeout seconds (5–900)")},modifier=Modifier.fillMaxWidth())
        Text("Literal arguments",style=MaterialTheme.typography.titleSmall)
        step.arguments.forEachIndexed{i,arg->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                OutlinedTextField(arg,{value->edit(step.copy(arguments=step.arguments.toMutableList().apply{set(i,value.take(512))}))},
                    enabled=editableInvocation,singleLine=true,label={Text("Argument "+(i+1))},modifier=Modifier.weight(1f))
                TextButton({edit(step.copy(arguments=step.arguments.filterIndexed{j,_->j!=i}))},enabled=editableInvocation){Text("Remove")}
            }
        }
        OutlinedButton({edit(step.copy(arguments=step.arguments+""))},enabled=editableInvocation&&step.arguments.size<24){Text("Add argument")}
        val valid=remember(config){runCatching{validateTerminalRunConfig(config)}.exceptionOrNull()}
        if(valid!=null)Note(terminalRunMessage(valid))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Button(save,enabled=enabled&&valid==null,modifier=Modifier.testTag("terminal-run-save")){Text("Save configuration")}
            TextButton(cancel,enabled=enabled){Text("Discard")}
        }
    }
}
private fun terminalRunPhaseLabel(phase:TerminalRunPhase)=phase.name.lowercase().replace('_',' ').replaceFirstChar{it.uppercase()}
@Composable
private fun TerminalRunProgressCard(progress:TerminalRunProgress,running:Boolean,cancel:()->Unit,openSource:((String,Int)->Unit)?){
    var expanded by remember(progress.receipt.id){mutableIntStateOf(-1)}
    val receipt=progress.receipt
    val finished=receipt.steps.count{it.phase!=TerminalRunPhase.PENDING&&it.phase!=TerminalRunPhase.RUNNING}
    RunConfigCard(receipt.configName,terminalRunPhaseLabel(receipt.phase)+" · "+finished+" / "+receipt.steps.size+" step(s) resolved"){
        LinearProgressIndicator(progress={finished.toFloat()/receipt.steps.size},modifier=Modifier.fillMaxWidth())
        receipt.steps.forEachIndexed{i,step->
            val detail=progress.outputs.firstOrNull{it.index==i}
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text((i+1).toString()+". "+step.label,style=MaterialTheme.typography.titleSmall)
                            Text(terminalRunPhaseLabel(step.phase)+step.exit?.let{" · exit "+it}.orEmpty()+if(step.millis>0)" · "+step.millis+" ms"else"",
                                style=MaterialTheme.typography.labelMedium,
                                color=when(step.phase){
                                    TerminalRunPhase.SUCCEEDED->MaterialTheme.colorScheme.primary
                                    TerminalRunPhase.FAILED,TerminalRunPhase.TIMED_OUT->MaterialTheme.colorScheme.error
                                    else->MaterialTheme.colorScheme.onSurfaceVariant
                                })
                        }
                        if(detail!=null)TextButton({expanded=if(expanded==i)-1 else i}){Text(if(expanded==i)"Hide"else "Output")}
                    }
                    if(step.phase==TerminalRunPhase.RUNNING)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(progress.liveIndex==i&&progress.liveStdout.isNotBlank()){
                        Text("Observed stdout (latest lines)",style=MaterialTheme.typography.labelSmall)
                        SelectionContainer{Text(progress.liveStdout,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                    }
                    if(expanded==i&&detail!=null){
                        if(detail.truncated)Note("Captured output is bounded; showing retained tail.")
                        SelectionContainer{Text(detail.text.ifBlank{"No captured output"},fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                        if(openSource!=null&&!running)detail.links.forEach{link->TextButton({openSource(link.path,link.line)}){Text("Open "+link.path+":"+link.line)}}
                    }
                }
            }
        }
        if(progress.detail.isNotBlank())Note(progress.detail)
        if(running)Button(cancel,modifier=Modifier.testTag("terminal-run-cancel")){Text("Cancel sequence")}
    }
}
@Composable
private fun TerminalRunReceiptLibrary(receipts:List<TerminalRunReceipt>,keep:Boolean,busy:Boolean,toggle:(Boolean)->Unit,clear:()->Unit){
    var query by remember{mutableStateOf("")}
    var expanded by remember{mutableStateOf<String?>(null)}
    RunConfigCard("Run receipts","Only configuration/step names, observed exit states and times are retained. No command arguments, file paths, stdout/stderr, environment values or credentials are saved in receipts."){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("Keep local metadata",Modifier.weight(1f));Switch(keep,toggle,enabled=!busy)
        }
        if(!keep)Note("New runs will not retain restart recovery metadata. Existing receipts remain until cleared.")
        OutlinedTextField(query,{query=it.take(120)},label={Text("Search runs, steps or state")},singleLine=true,modifier=Modifier.fillMaxWidth())
        TextButton(clear,enabled=!busy&&receipts.isNotEmpty()){Text("Clear all receipts")}
        val filtered=receipts.asReversed().filter{receipt->
            receipt.configName.contains(query,true)||receipt.phase.name.contains(query,true)||receipt.steps.any{it.label.contains(query,true)||it.phase.name.contains(query,true)}
        }
        if(filtered.isEmpty())Note("No matching local receipts.")
        filtered.take(50).forEach{receipt->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(10.dp)){
                    TextButton({expanded=if(expanded==receipt.id)null else receipt.id}){Text(receipt.configName+" · "+terminalRunPhaseLabel(receipt.phase))}
                    Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(receipt.startedMillis))+" · "+receipt.elapsedMillis+" ms",style=MaterialTheme.typography.labelMedium)
                    if(receipt.phase==TerminalRunPhase.INTERRUPTED)Note("Execution was interrupted; no command was assumed complete or replayed.")
                    if(expanded==receipt.id)receipt.steps.forEach{step->
                        Text(step.label+" · "+terminalRunPhaseLabel(step.phase)+step.exit?.let{" · exit "+it}.orEmpty()+" · "+step.millis+" ms",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
