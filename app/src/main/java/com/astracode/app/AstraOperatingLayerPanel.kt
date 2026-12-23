package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun Bench.operatingLayerPage(open:(String)->Unit){
    var rows by remember(run.workspace){mutableStateOf<List<AstraOperation>>(emptyList())}
    var failed by remember(run.workspace){mutableStateOf(false)}
    var filter by remember{mutableStateOf("All")}
    LaunchedEffect(run.workspace){
        while(true){
            runCatching{run.operationLedger.read()}.onSuccess{rows=it;failed=false}.onFailure{failed=true}
            delay(if(run.active)750 else 2500)
        }
    }
    SectionHeading("Astra AI Operating Layer")
    Note("One local workspace execution and permission view. Actual audited Workbench/Develop tasks and ToolSession calls share start/finish/interruption records, named scopes and existing review/intervention gates. A completed task means its operation returned, not automatically a successful build, safe change, remote deployment or verified acceptance. No raw command arguments, source or provider keys retained in this audit.")
    if(failed)Note("Audit unavailable; no missing operation is represented as complete.")
    val enabled=run.enabled()
    AstraSystem.entries.forEach{system->
        Text(system.title,style=MaterialTheme.typography.titleSmall)
        Note(system.scopes.joinToString(" · "){it.label+": "+if(it in enabled)"enabled (existing review rules apply)" else "disabled"})
    }
    SectionHeading("Shared project context and recovery")
    Note("Workspace source knowledge and context graph are retrieved in Project tools. Guarded source revisions and paired chat checkpoints use existing transaction recovery. Interrupted operations are never automatically replayed; check Mission recovery, agent intervention or hybrid queue before resuming.")
    Row(Modifier.horizontalScroll(rememberScrollState())){
        listOf("Project","Agents","Builds","Snapshots").forEach{page->TextButton({open(page)}){Text(page)}}
    }
    SectionHeading("Actual local operation receipts")
    Row(Modifier.horizontalScroll(rememberScrollState())){
        (listOf("All")+AstraSystem.entries.map{it.title}).forEach{label->FilterChip(filter==label,{filter=label},{Text(label)})}
    }
    val visible=rows.filter{filter=="All"||it.system.title==filter}.take(60)
    if(visible.isEmpty())Note("No recorded operations in this selected view yet.")
    visible.forEach{row->
        key(row.id){
            Text(row.system.title+" · "+row.label,style=MaterialTheme.typography.titleSmall)
            Note(row.kind+" · "+row.phase.name+" · "+java.util.Date(row.at)+(row.elapsed?.let{" · "+it+" ms"}?:""))
        }
    }
    Note("Up to 200 recent private workspace operation records. Native provider internals and manually run external processes are not inferred.")
}
