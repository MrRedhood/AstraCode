package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ManualBuildJournalPanel(journal:ManualBuildJournal,revision:Int,busy:Boolean,onPrepare:(String)->Unit){
    var expanded by remember(journal){mutableStateOf(false)}
    var rows by remember(journal){mutableStateOf<List<ManualBuildReceipt>>(emptyList())}
    var problem by remember(journal){mutableStateOf("")}
    var pending by remember(journal){mutableStateOf<ManualBuildReceipt?>(null)}
    val scope=rememberCoroutineScope()
    var refresh by remember(journal){mutableIntStateOf(0)}
    OutlinedButton({expanded=!expanded},Modifier.fillMaxWidth().testTag("manual-build-journal-open")){
        Icon(Icons.Outlined.History,null,Modifier.size(20.dp));Spacer(Modifier.width(8.dp));Text(if(expanded)"Hide local Gradle history" else "Local Gradle history & comparison")
    }
    if(!expanded)return
    LaunchedEffect(journal,revision,refresh){
        try{rows=withContext(Dispatchers.IO){journal.read()};problem=""}
        catch(cancel:CancellationException){throw cancel}
        catch(_:Exception){problem="Build records unavailable; previous results are not inferred."}
    }
    Note("Saved local task metadata, elapsed time, source and verified new/changed artifact hashes only. No console output or credentials are stored. Reuse a task explicitly; no automatic rerun.")
    if(problem.isNotBlank())Text(problem,color=MaterialTheme.colorScheme.error)
    if(rows.isEmpty()&&problem.isBlank())Note("No retained manual Gradle records yet.")
    rows.forEachIndexed{index,row->key(row.id){
        Column(Modifier.fillMaxWidth().glass(radius=16).padding(12.dp).testTag("manual-build-record-"+index),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Icon(when(row.phase){ManualBuildPhase.SUCCEEDED->Icons.Outlined.CheckCircle;ManualBuildPhase.STARTED->Icons.Outlined.Build;else->Icons.Outlined.Info},null,
                    tint=if(row.phase==ManualBuildPhase.SUCCEEDED)MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)){Text(row.tasks.joinToString(" "),style=MaterialTheme.typography.titleSmall);Note(row.phase.label+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(row.at)))}
            }
            Note(row.sourceRelation+" · "+(row.elapsed?.let{"${it} ms"}?:"duration unknown")+" · ${row.diagnostics} diagnostics")
            val previous=rows.drop(index+1).firstOrNull{it.tasks==row.tasks}
            Note(comparisonManualBuild(row,previous))
            if(row.artifacts.isNotEmpty()){
                SelectionContainer{Text(row.artifacts.joinToString("\n"){item->item.name+" · "+item.sha.take(16)+"… · "+(item.bytes/1024)+" KiB"},style=MaterialTheme.typography.bodySmall)}
            }
            Row{TextButton({onPrepare(row.tasks.joinToString(" "))},enabled=!busy&&row.phase!=ManualBuildPhase.STARTED){Text("Prepare tasks")}
                TextButton({pending=row},enabled=!busy&&row.phase!=ManualBuildPhase.STARTED){Text("Remove receipt")}}
        }
    }}
    pending?.let{row->AlertDialog(onDismissRequest={pending=null},title={Text("Remove build receipt?")},text={Text("Only this local metadata record is removed. Source files and APKs are kept.")},
        confirmButton={TextButton({
            pending=null
            scope.launch{
                try{withContext(Dispatchers.IO){journal.remove(row.id)};refresh++}
                catch(cancel:CancellationException){throw cancel}catch(_:Exception){problem="Receipt not removed."}
            }
        }){Text("Remove")}},dismissButton={TextButton({pending=null}){Text("Cancel")}})}
}
