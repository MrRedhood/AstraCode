package com.astracode.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun VisualBuildReceipt(running:Boolean,complete:Boolean,artifacts:Int,problems:Int,hasResult:Boolean,
    session:ManualBuildDisplay?=null,unsaved:Boolean=false){
    val colors=MaterialTheme.colorScheme
    val status=session?.stage?.label?:when{running->"Executing";complete->"Build exited successfully";hasResult->"Result available";else->"Ready"}
    val active=session?.stage?.active?:running
    val success=session?.stage==ManualBuildStage.SUCCEEDED||session==null&&complete&&!running
    val failed=session?.stage in setOf(ManualBuildStage.BLOCKED,ManualBuildStage.FAILED,ManualBuildStage.TIMED_OUT)
    var now by remember(session?.beganAt,session?.stage){mutableLongStateOf(android.os.SystemClock.elapsedRealtime())}
    LaunchedEffect(session?.beganAt,session?.stage){
        if(session?.stage?.active==true){
            while(true){now=android.os.SystemClock.elapsedRealtime();delay(1000)}
        }
    }
    Column(Modifier.fillMaxWidth().glass(active=active,radius=16).padding(12.dp).testTag("build-visual-summary"),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Icon(when{success->Icons.Outlined.CheckCircle;failed->Icons.Outlined.WarningAmber;else->Icons.Outlined.Build},
                null,tint=when{success->colors.secondary;failed->colors.error;else->colors.primary},modifier=Modifier.size(27.dp))
            Column(Modifier.weight(1f)){
                Text("Build session",style=MaterialTheme.typography.titleMedium)
                Text(status,style=MaterialTheme.typography.labelMedium,color=if(failed)colors.error else colors.onSurfaceVariant,
                    modifier=Modifier.testTag("manual-build-stage"))
                session?.elapsedAt(now)?.let{elapsed->
                    Text("Elapsed "+manualBuildElapsedLabel(elapsed),style=MaterialTheme.typography.labelSmall,
                        modifier=Modifier.testTag("manual-build-elapsed"))
                }
                session?.exitCode?.let{Text("Process exit "+it,style=MaterialTheme.typography.labelSmall)}
            }
            if(active&&LocalAstraMotionAllowed.current)CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f).glass(radius=10).padding(9.dp)){
                Icon(Icons.Outlined.Inventory2,null,tint=colors.secondary);Text(artifacts.toString(),style=MaterialTheme.typography.headlineSmall);Note("Valid archives")
            }
            Column(Modifier.weight(1f).glass(radius=10).padding(9.dp)){
                Icon(Icons.Outlined.BugReport,null,tint=colors.tertiary);Text(problems.toString(),style=MaterialTheme.typography.headlineSmall);Note("Diagnostics")
            }
        }
        session?.source?.let{evidence->
            Text(evidence.label,style=MaterialTheme.typography.bodySmall,
                color=if(evidence==ManualBuildSourceEvidence.CHANGED)colors.error else colors.onSurfaceVariant,
                modifier=Modifier.testTag("manual-build-source-receipt"))
        }
        if(success&&unsaved)Note("Unsaved editor changes are not included in this recorded build.")
        Note("Archive counts describe the last inspection, not signing, installation or the current project bytes.")
    }
}

@Composable
private fun StatBar(name:String,count:Int,total:Int){
    Column(Modifier.fillMaxWidth().padding(vertical=4.dp)){
        Row { Text(name,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium);Text(count.toString()) }
        LinearProgressIndicator(progress={if(total==0)0f else count.toFloat()/total},modifier=Modifier.fillMaxWidth().height(6.dp))
    }
}

@Composable
internal fun Bench.kernelPage(open:(String)->Unit){
    var receipts by remember(run.workspace){mutableStateOf<List<AstraOperation>>(emptyList())}
    var unavailable by remember{mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        while(true){runCatching{run.operationLedger.read()}.onSuccess{receipts=it;unavailable=false}.onFailure{unavailable=true};delay(if(run.active)1000 else 4000)}
    }
    Column(Modifier.fillMaxWidth().glass(radius=18).padding(14.dp)){
        Text("Execution journal",style=MaterialTheme.typography.titleMedium)
        if(unavailable)Note("Journal unavailable; counts may be stale.")
        else Note("${receipts.size} retained audited operation receipts · not all native processes are tracked.")
        AstraOperationPhase.entries.forEach{phase->StatBar(phase.name.lowercase().replaceFirstChar{it.uppercase()},receipts.count{it.phase==phase},receipts.size)}
    }
    operatingLayerPage(open)
}

@Composable
internal fun Bench.sandboxPage(){
    Column(Modifier.fillMaxWidth().glass(radius=18).padding(14.dp)){
        Text("Project boundary",style=MaterialTheme.typography.titleMedium)
        Note("Workspace identity controls private records, tool permissions and local execution. The compatible Linux environment and native process limit panels below share the existing run gate. These are app-level controls, not a new Android kernel, strong untrusted-code sandbox or root access.")
        Row(verticalAlignment=Alignment.CenterVertically){Icon(Icons.Outlined.Lock,null,tint=MaterialTheme.colorScheme.secondary);Spacer(Modifier.width(8.dp));Text(run.workspace.take(100))}
    }
    isolatedLinuxPanel()
    pocketResourcePanel()
}

@Composable
internal fun Bench.doctorPage(){
    var sample by remember(run.workspace){mutableStateOf<PocketResourceSample?>(null)}
    var problems by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var checked by remember(run.workspace){mutableStateOf(false)}
    task("Run local diagnostics"){
        authorize(ChatTool.READ,"Inspect workspace metadata and measured device resources.")
        val resources=withContext(Dispatchers.IO){pocketResourceSample(app)}
        val source=readSources()
        val allocation=pocketBuildAllocation(resources,pocketLowMemoryEnabled(prefs,workspace))
        val findings=mutableListOf<String>()
        allocation.blocked?.let{findings+=it}
        if(source.keys.any{it.endsWith("build.gradle")||it.endsWith("build.gradle.kts")}&&
            pocketGradleVersion(source["gradle/wrapper/gradle-wrapper.properties"].orEmpty())==null)
            findings+="Gradle project has no supported pinned wrapper version."
        val interrupted=operationLedger.read().count{it.phase==AstraOperationPhase.INTERRUPTED}
        if(interrupted>0)findings+="${interrupted} interrupted operation receipt(s); review recovery before resuming."
        if(source.isEmpty())findings+="No eligible saved source detected."
        sample=resources;problems=findings;checked=true
        "Local diagnostic scan finished. No source modified, no network contacted."
    }
    if(checked){
        Column(Modifier.fillMaxWidth().glass(radius=18).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Review findings",style=MaterialTheme.typography.titleMedium)
            if(problems.isEmpty())Note("No matching findings in these bounded checks. This is not a full toolchain health guarantee.")
            problems.forEach{finding->Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Icon(Icons.Outlined.WarningAmber,null,tint=MaterialTheme.colorScheme.tertiary);Text(finding)}}
            sample?.let{Note("${it.availableMiB} MiB available RAM · ${it.storageFreeMiB} MiB free app storage")}
        }
    }
    pocketResourcePanel()
    SectionHeading("Offline tool readiness and recovery")
    pocketOfflineBuildPanel(cfg)
    offlineRepairPanel()
}

@Composable
internal fun Bench.advancedBlocksPage(){
    var nodes by remember(run.workspace){mutableStateOf(listOf(VisualBlock(VisualBlockKind.TEXT,"Hello"),VisualBlock(VisualBlockKind.APPEND," AstraCode")))}
    var kind by remember{mutableStateOf(VisualBlockKind.APPEND)}
    var argument by remember{mutableStateOf("")}
    var repetitions by remember{mutableStateOf("2")}
    var path by remember(run.workspace){mutableStateOf("astra_blocks.py")}
    var result by remember{mutableStateOf<String?>(null)}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        runCatching{withContext(Dispatchers.IO){run.records.read("advanced-blocks")["draft"]}}.onSuccess{raw->
            if(raw!=null)runCatching{decodeVisualBlocks(raw)}.onSuccess{nodes=it}.onFailure{report="Saved blocks are invalid; nothing executed."}
            loaded=true
        }.onFailure{report="Local block draft unavailable; nothing executed."}
    }
    val valid=runCatching{evaluateVisualBlocks(nodes)}.isSuccess
    SectionHeading("Visual programming")
    Note("Connect deterministic local text, condition and bounded repeat blocks. Preview is actual local execution; generated Python is editable source. The reviewed executable workflow editor below provides file, build, test and shell nodes.")
    choices(VisualBlockKind.entries.map{it.label},kind.label){label->kind=VisualBlockKind.entries.single{it.label==label}}
    if(kind!=VisualBlockKind.REPEAT)OutlinedTextField(argument,{argument=it.take(512)},modifier=Modifier.fillMaxWidth(),label={Text("Text value")},enabled=idle)
    else OutlinedTextField(repetitions,{repetitions=it.take(2)},modifier=Modifier.fillMaxWidth(),label={Text("Repeat count (1–12)")},enabled=idle)
    button("Add block",nodes.size<12&&(kind!=VisualBlockKind.REPEAT||(repetitions.toIntOrNull()?:0) in 1..12)){
        nodes=nodes+VisualBlock(kind,if(kind==VisualBlockKind.REPEAT)"" else argument,if(kind==VisualBlockKind.REPEAT)repetitions.toInt() else 1)
        result=null
    }
    nodes.forEachIndexed{i,n->
        Column(Modifier.fillMaxWidth().glass(radius=14).padding(10.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("${i+1}",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleLarge);Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)){Text(n.kind.label);Note(if(n.kind==VisualBlockKind.REPEAT)"Repeat ${n.repeat}" else n.text.take(90))}
                IconButton({nodes=nodes.toMutableList().also{items->val node=items.removeAt(i);items.add(i-1,node)};result=null},enabled=idle&&i>0){Icon(Icons.Outlined.KeyboardArrowUp,"Move block up")}
                IconButton({nodes=nodes.toMutableList().also{items->val node=items.removeAt(i);items.add(i+1,node)};result=null},enabled=idle&&i<nodes.lastIndex){Icon(Icons.Outlined.KeyboardArrowDown,"Move block down")}
                IconButton({nodes=nodes.toMutableList().also{it.removeAt(i)};result=null},enabled=idle&&nodes.size>1){Icon(Icons.Outlined.Delete,"Remove block")}
            }
        }
        if(i<nodes.lastIndex)Icon(Icons.Outlined.ArrowDownward,null,tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.padding(start=24.dp))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        button("Run local blocks",valid&&loaded){result=evaluateVisualBlocks(nodes)}
        task("Save blocks",valid&&loaded){
            val encoded=encodeVisualBlocks(nodes)
            check(cleaned(encoded)==encoded){"Remove credential-like text before saving a block draft."}
            withContext(Dispatchers.IO){records.save("advanced-blocks",mapOf("draft" to encoded))}
            "Saved editable local block draft."
        }
    }
    result?.let{SelectionContainer{Text(it,Modifier.fillMaxWidth().glass(radius=10).padding(12.dp).testTag("blocks-result"),fontFamily=FontFamily.Monospace)}}
    OutlinedTextField(path,{path=it.take(160)},label={Text("New Python file")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    task("Review and save generated source",valid&&path.endsWith(".py")){
        check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode before writing generated source."}
        val selected=com.astracode.app.storage.WorkspaceSafety.validatePath(path)
        require(isAiWorkspaceTextFile(selected))
        val code=visualBlocksPython(nodes)
        authorize(ChatTool.CREATE,"Create reviewed generated Python source.")
        check(gate.review("Create generated Python file?",selected+"\n\n"+code,"Create"))
        makeFiles(mapOf(selected to code))
        "Generated editable source at "+selected
    }
    offlineAutomationPanel()
}

@Composable
internal fun Bench.advancedBenchmarkPage(){
    var measured by remember(run.workspace){mutableStateOf<WorkstationBenchmark?>(null)}
    var sample by remember(run.workspace){mutableStateOf<PocketResourceSample?>(null)}
    var initialSample by remember(run.workspace){mutableStateOf<PocketResourceSample?>(null)}
    var operations by remember(run.workspace){mutableStateOf<List<AstraOperation>>(emptyList())}
    var queue by remember(run.workspace){mutableStateOf<List<PocketBuildJob>>(emptyList())}
    var frameResult by remember { mutableStateOf<String?>(null) }
    var samplingFrames by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    task("Run short local benchmark"){
        val before=withContext(Dispatchers.IO){pocketResourceSample(app)}
        val allocation=pocketBuildAllocation(before,pocketLowMemoryEnabled(prefs,workspace))
        check(allocation.blocked==null){allocation.blocked.orEmpty()}
        val result=withContext(Dispatchers.IO){runWorkstationBenchmark(app.cacheDir,before.appPssKiB.toLong(),{pocketResourceSample(app).appPssKiB.toLong()})}
        initialSample=before;measured=result;sample=withContext(Dispatchers.IO){pocketResourceSample(app)}
        operations=operationLedger.read()
        queue=pocketQueue()
        "Measured private app cache I/O and SHA-256. Temporary probe removed."
    }
    measured?.let{m->
        val values=listOf("Synced write" to m.mibSecond(m.writeNanos),"Read (may be cached)" to m.mibSecond(m.readNanos),"SHA-256 memory throughput" to m.mibSecond(m.digestNanos))
        Column(Modifier.fillMaxWidth().glass(radius=18).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Measured throughput · 1 MiB",style=MaterialTheme.typography.titleMedium)
            val max=values.maxOf{it.second}.coerceAtLeast(1.0)
            values.forEach{(label,value)->
                Text(label+" · "+String.format(Locale.ROOT,"%.1f MiB/s",value))
                LinearProgressIndicator(progress={(value/max).toFloat()},modifier=Modifier.fillMaxWidth().height(8.dp))
            }
            Note("App PSS before / after: ${m.before/1024} / ${m.after/1024} MiB. These are samples, not isolated allocations.")
            sample?.let{s->val policy=pocketBuildAllocation(s,pocketLowMemoryEnabled(run.prefs,run.workspace));Note("Battery before/after: ${initialSample?.battery?:"unknown"} / ${s.battery?:"unknown"}% · thermal ${initialSample?.thermal?:"unknown"} / ${s.thermal?:"unknown"} · recommended workers ${policy.workers}. Short sample; not battery energy attribution.")}
            Note("Run times from actual activity are available below; task duration is not a compiler-only benchmark.")
            operations.filter{it.elapsed!=null}.take(8).forEach{row->Note(row.label+" · "+row.phase.name+" · "+row.elapsed+" ms")}
        }
    }
    button("Measure live interface frame intervals",!samplingFrames){
        samplingFrames=true;frameResult=null
        scope.launch {
            try{
                val frames=mutableListOf<Long>()
                var prior=withFrameNanos{it}
                repeat(30){val next=withFrameNanos{it};frames+=(next-prior).coerceAtLeast(0);prior=next}
                frameResult=String.format(Locale.ROOT,"%.1f ms average · %.1f ms slowest frame interval",frames.average()/1_000_000,frames.max()/1_000_000.0)
            }finally{samplingFrames=false}
        }
    }
    frameResult?.let{Note(it+". Current station frame cadence only; not a typing latency or sustained editor performance claim.")}
    if(samplingFrames)Note("Sampling 30 real display frame intervals…")
    task("Load local build measurements"){
        queue=pocketQueue()
        "Loaded "+queue.size+" retained queue entries."
    }
    queue.filter{it.receipt.contains("Measured local run:")}.takeLast(8).forEach{job->
        Column(Modifier.fillMaxWidth().glass(radius=14).padding(10.dp)){
            Text(job.target.label+" · "+job.phase.name,style=MaterialTheme.typography.titleSmall)
            Note(job.receipt.substringAfter("Measured local run:").trim())
            Note(if(job.receipt.contains("exact matching prior verified bytes"))"Verified prior output bytes matched; no cache-hit claim." else "New/changed output or separate evidence.")
        }
    }
    pocketResourcePanel()
    SectionHeading("Measure actual local build tasks")
    pocketOfflineBuildPanel(cfg)
}

@Composable
internal fun Bench.zeroPage(){
    var blocked by remember{mutableStateOf(AstraOfflineNetwork.enabled)}
    var active by remember{mutableIntStateOf(AstraOfflineNetwork.activeExternalCount)}
    LaunchedEffect(Unit){while(true){blocked=AstraOfflineNetwork.enabled;active=AstraOfflineNetwork.activeExternalCount;delay(1000)}}
    Column(Modifier.fillMaxWidth().glass(active=blocked,radius=18).padding(14.dp).testTag("astra-zero-status"),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Icon(if(blocked)Icons.Outlined.CloudOff else Icons.Outlined.CloudQueue,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(32.dp))
            Column(Modifier.weight(1f)){Text(if(blocked)"Managed external network blocked" else "Managed external network enabled",style=MaterialTheme.typography.titleMedium);Note("${active} active managed external session(s)")}
        }
        Note("Localhost on supported managed local routes remains available. Trusted arbitrary project code, shells and other apps are not controlled by this policy. Use airplane mode for device-wide offline isolation.")
        AstraOfflineSettingsPanel()
    }
    SectionHeading("Check prerequisites before disconnecting")
    pocketOfflineBuildPanel(cfg)
}
