package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineAutomationPanel(){
    var name by remember(run.workspace){mutableStateOf("Local verification")}
    var nodes by remember(run.workspace){mutableStateOf(listOf(OfflineNode(OfflineAction.GIT_CHECKPOINT),OfflineNode(OfflineAction.CHECK,after=setOf(1)),OfflineNode(OfflineAction.GRADLE_TEST,after=setOf(2)),OfflineNode(OfflineAction.GRADLE_APK,after=setOf(3))))}
    var kind by remember(run.workspace){mutableStateOf(OfflineAction.CHECK)}
    var argument by remember(run.workspace){mutableStateOf("")}
    var saved by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var last by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var trigger by remember(run.workspace){mutableStateOf(false)}
    var triggerMinutes by remember(run.workspace){mutableIntStateOf(0)}
    var pendingReason by remember(run.workspace){mutableStateOf("")}
    var outgoing by remember(run.workspace){mutableStateOf("")}
    val context=run.app
    val recipe=remember(name,nodes){OfflineRecipe(name,nodes)}
    val valid=runCatching{recipe.validate()}.isSuccess
    LaunchedEffect(run.workspace){
        try{
            val records=withContext(Dispatchers.IO){listOf(run.records.read("offline-flow-library"),run.records.read("offline-flow-last"),run.records.read("offline-flow-trigger"))}
            saved=records[0];last=records[1]
            trigger=records[2]["watch"]=="yes"
            triggerMinutes=records[2]["minutes"]?.toIntOrNull()?.takeIf{it in setOf(15,60,1440)}?:0
            pendingReason=records[2]["pending"].orEmpty()
            loaded=true
        }catch(e:CancellationException){throw e}catch(_:Exception){report="Offline workflow records could not be read."}
    }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Inspect imported local workflow"){
            val raw=withContext(Dispatchers.IO){
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use{reader->
                    val content=CharArray(24001);var n=0
                    while(n<content.size){val got=reader.read(content,n,content.size-n);if(got<=0)break;n+=got}
                    require(n<=24000);String(content,0,n)
                }
            }
            val imported=OfflineRecipe.decode(raw)
            name=imported.name;nodes=imported.nodes
            "Imported as inactive draft. Review each node before saving or running."
        }
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Export local workflow"){
            val value=OfflineRecipe.decode(outgoing).encode()
            withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(value.toByteArray(Charsets.UTF_8))}}
            "Local workflow exported, not executed."
        }
    }
    // Only a foreground review queue: never execute imported commands merely
    // because the source changed or a timer fired.
    LaunchedEffect(run.workspace,loaded,trigger,triggerMinutes){
        if(!loaded || (!trigger && triggerMinutes==0))return@LaunchedEffect
        while(isActive){
            delay(60_000)
            if(!idle||run.dirty()||run.latest?.invoke()?.privateProject!=true||ChatTool.READ !in run.enabled())continue
            try{
                val digest=sourceFingerprint(run.readSources())
                val settings=withContext(Dispatchers.IO){run.records.read("offline-flow-trigger")}
                if((settings["watch"]=="yes")!=trigger || settings["minutes"]?.toIntOrNull()!=triggerMinutes)break
                if(!run.dirty()){
                    val now=System.currentTimeMillis()
                    val changed=trigger&&offlineTriggerChanged(settings["fingerprint"],digest)
                    val due=triggerMinutes>0&&vaultDue(settings["time"]?.toLongOrNull(),now,triggerMinutes)
                    val reason=when{changed&&due->"Saved source changed; scheduled time reached";changed->"Saved source changed";due->"Scheduled time reached";else->settings["pending"].orEmpty()}
                    val next=settings+mapOf("fingerprint" to digest,"pending" to reason)+
                        if(due)mapOf("time" to now.toString()) else emptyMap()
                    if(next!=settings)withContext(Dispatchers.IO){run.records.save("offline-flow-trigger",next)}
                    pendingReason=reason
                }
            }catch(e:CancellationException){throw e}catch(_:Exception){pendingReason="Watch paused: eligible source scan unavailable";break}
        }
    }
    offlineRepairPanel()
    automaticLocalTestPanel()
    scheduledAuditPanel()
    SectionHeading("AstraAutomation · local workflow")
    Note("Fixed local checks and reviewed script steps, no AI model. Imported scripts are inert until reviewed. Trusted project code may use network; airplane mode is the device network boundary. Failed prerequisites block downstream work. No automatic release publication.")
    if(!loaded)return
    OutlinedTextField(name,{name=it.take(60)},label={Text("Workflow name")},singleLine=true,enabled=idle)
    choices(OfflineAction.entries.map{it.label},kind.label){label->kind=OfflineAction.entries.first{it.label==label};argument=""}
    if(kind in setOf(OfflineAction.FORMAT_JSON,OfflineAction.REPAIR_JSON,OfflineAction.SCRIPT))
        OutlinedTextField(argument,{argument=it.take(1024)},label={Text(if(kind==OfflineAction.SCRIPT)"Exact trusted shell script" else "JSON file path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    button("Add dependent step",nodes.size<12&&runCatching{OfflineRecipe("Draft",listOf(OfflineNode(kind,argument))).validate()}.isSuccess){
        nodes=nodes+OfflineNode(kind,argument,if(nodes.isEmpty())emptySet() else setOf(nodes.size));argument=""
    }
    button("Remove last step",nodes.size>1){nodes=nodes.dropLast(1)}
    WorkflowGraphDesigner(recipe.graph(),idle,"Local review"){graph->
        nodes=nodes.mapIndexed{i,node->node.copy(after=graph[i].after)}
    }
    button("Import inactive script workflow"){pick.launch(arrayOf("application/json","text/plain"))}
    button("Export workflow",valid){outgoing=recipe.encode();export.launch(name+".astra-flow.json")}
    operatingTask(AstraSystem.CORE,"Save local workflow",valid && (saved.size<12||name in saved)){
        val encoded=recipe.encode()
        if(name in saved)check(gate.review("Replace saved workflow?",name,"Replace"))
        val next=withContext(Dispatchers.IO){
            val prior=records.read("offline-flow-library")
            require(prior.size<12||name in prior)
            (prior+(name to encoded)).also{records.save("offline-flow-library",it)}
        }
        saved=next;"Saved inactive local workflow."
    }
    saved.keys.sorted().forEach{key->
        TextButton({val item=OfflineRecipe.decode(saved.getValue(key));name=item.name;nodes=item.nodes},enabled=idle){Text("Load $key")}
    }
    if(last.isNotEmpty())Note("Last local workflow: "+last["name"]+" · "+if(last["phase"]=="RUNNING")"Interrupted; do not replay automatically" else last["phase"].orEmpty())
    if(pendingReason.isNotBlank())Note("Awaiting review · "+pendingReason)
    operatingTask(AstraSystem.CORE,"Review and run local workflow",valid){
        val result=executeOfflineRecipe(recipe)
        last=withContext(Dispatchers.IO){records.read("offline-flow-last")}
        withContext(Dispatchers.IO){val settings=records.read("offline-flow-trigger");records.save("offline-flow-trigger",settings+("pending" to ""))}
        pendingReason=""
        check(last["phase"]=="COMPLETED"){result}
        result
    }
    fun configure(watch:Boolean,minutes:Int){
        actionFor(AstraSystem.CORE,"Configure local trigger"){
            if(watch||minutes>0){
                require(ChatTool.READ in enabled() && latest?.invoke()?.privateProject==true)
                check(gate.review("Enable local review triggers?","While Automation is open and idle, check saved eligible text every minute. Source changes or selected schedule queue a reminder, not a shell command. No external requests.","Enable"))
            }
            val initial=if(watch)sourceFingerprint(readSources()) else ""
            withContext(Dispatchers.IO){records.save("offline-flow-trigger",mapOf("watch" to if(watch)"yes" else "no","minutes" to minutes.toString(),"time" to System.currentTimeMillis().toString(),"fingerprint" to initial,"pending" to ""))}
            trigger=watch;triggerMinutes=minutes;pendingReason=""
            "Local trigger updated."
        }
    }
    Row{Checkbox(trigger,{configure(it,triggerMinutes)},enabled=idle);Text("Queue review when eligible saved files change")}
    choices(listOf("Off","15 min","1 hour","Daily"),when(triggerMinutes){15->"15 min";60->"1 hour";1440->"Daily";else->"Off"}){choice->
        val minutes=when(choice){"15 min"->15;"1 hour"->60;"Daily"->1440;else->0}
        if(minutes!=triggerMinutes)configure(trigger,minutes)
    }
    Note("Open-page timers only; Android may suspend or terminate the app. No background continuity guarantee.")
}
