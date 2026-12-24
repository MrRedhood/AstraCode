package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.timeMachinePage(){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var label by rememberSaveable(run.workspace){mutableStateOf("")}
    var alternative by rememberSaveable(run.workspace){mutableStateOf("")}
    var entries by remember(run.workspace){mutableStateOf<List<TimeMachineEntry>>(emptyList())}
    var origin by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var chosen by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace,open){
        if(open)runCatching{withContext(Dispatchers.IO){listTimeMachine(run.records) to run.records.read("time-machine-origin")}}.onSuccess{entries=it.first;origin=it.second}.onFailure{report="Time Machine index unavailable; no snapshot changed."}
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide Time Machine" else "Astra Time Machine")}
    if(!open)return
    Note("Local encrypted snapshots of eligible project files/assets, retained chat text and historical action labels, workspace tasks, validated offline UI layouts including unsaved design previews, workspace presentation preferences, safe project configuration, development draft and historical mission/checkpoint. Keep up to three snapshots. No Git history, caches, signing material, common credential paths, recognized text secrets, provider charges/approvals, live process state or rollback of external side effects. Detection is not comprehensive; older snapshots can contain private files. Restore only to a fresh alternative workspace; original stays open and unchanged. No API or network.")
    if(origin.isNotEmpty()){
        SectionHeading("Restored alternative")
        Note(origin["label"].orEmpty()+" · "+origin["sourceSnapshot"].orEmpty()+"\n"+origin["note"].orEmpty())
        operatingTask(AstraSystem.CORE,"Inspect historical mission evidence"){
            val prior=withContext(Dispatchers.IO){records.read("time-machine-historical-mission")}
            if(prior.isEmpty())"Snapshot contained no active mission record." else "Historical only; new approvals and tests required.\n"+prior.entries.joinToString("\n"){it.key+" · "+cleaned(it.value).take(400)}.take(12000)
        }
    }
    OutlinedTextField(label,{label=it.take(80)},label={Text("Snapshot label")},enabled=idle,singleLine=true)
    operatingTask(AstraSystem.CORE,"Capture encrypted Time Machine snapshot",label.isNotBlank()&&entries.size<3){
        val result=captureTimeMachine(label.trim())
        entries=withContext(Dispatchers.IO){listTimeMachine(records)}
        chosen=result.id;alternative=result.label+" alternative"
        "Encrypted snapshot verified; "+result.files+" eligible files, "+result.skipped+" excluded entries."
    }
    entries.forEach{entry->
        key(entry.id){
            FilterChip(chosen==entry.id,{chosen=entry.id;alternative=entry.label+" alternative"},{Text(entry.label+" · "+entry.id.take(8))},enabled=idle)
            Note(entry.files.toString()+" files · "+entry.skipped+" excluded · SHA "+entry.digest.take(16)+" · "+java.util.Date(entry.created))
        }
    }
    val selected=entries.singleOrNull{it.id==chosen}?:return
    OutlinedTextField(alternative,{alternative=it.take(80)},label={Text("New alternative workspace name")},enabled=idle,singleLine=true)
    operatingTask(AstraSystem.CORE,"Review and restore as new alternative",alternative.isNotBlank()&&run.restoreTimeMachine!=null){
        require(ChatTool.CREATE in enabled() && ChatTool.READ in enabled())
        check(!dirty()&&!pending)
        check(gate.review("Restore snapshot as new alternative?",selected.label+" · "+selected.files+" eligible files · SHA "+selected.digest+
            "\nNew workspace: "+alternative+"\nRetained chats are inherited historical turns without usage or replay. Safe settings restored, changed model sharing off, no provider or active mission state inherited. Original workspace remains unchanged.","Create alternative"))
        requireNotNull(restoreTimeMachine).invoke(TimeMachineRestoreRequest(workspace,selected.id,alternative.trim()))
    }
    operatingTask(AstraSystem.CORE,"Review remove selected snapshot"){
        removeTimeMachine(selected.id);entries=withContext(Dispatchers.IO){listTimeMachine(records)};chosen=""
        "Local snapshot removed; original project and alternatives unchanged."
    }
}
