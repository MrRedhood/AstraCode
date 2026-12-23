package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
internal fun DroidHeapAnalyzerPanel(){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var baseline by remember{mutableStateOf<DroidHeapHistogram?>(null)}
    var latest by remember{mutableStateOf<DroidHeapHistogram?>(null)}
    var task by remember{mutableStateOf<Job?>(null)}
    var status by remember{mutableStateOf("")}
    var query by remember{mutableStateOf("")}
    val select=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&task==null)task=scope.launch{
            try{
                val histogram=withContext(Dispatchers.IO){
                    val co=currentCoroutineContext()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->droidHeapHistogram(input){co.ensureActive()}}
                }
                if(baseline==null)baseline=histogram else latest=histogram
                status="Imported only class histogram metadata; heap values skipped and no dump copied."
            }catch(e:CancellationException){throw e}catch(e:Exception){status=cleaned(e.message.orEmpty()).take(180)}
            finally{task=null}
        }
    }
    SectionHeading("AstraDebug · Memory retention candidates")
    Note("Choose two authorized HPROF snapshots from the same test app and comparable checkpoints, ideally after the same GC conditions. This offline stream parser never exports or decodes object values or claims a proven leak. It compares actual object counts and encoded field/array payload bytes; not retained size or process PSS. Only supported HPROF subrecords up to 128 MiB. Unsupported formats fail explicitly.")
    Row{
        Button({select.launch(arrayOf("*/*"))},enabled=task==null){
            Text(if(baseline==null)"Choose baseline heap" else "Choose later heap")
        }
        if(task!=null)TextButton({task?.cancel()}){Text("Stop")}
        else if(baseline!=null)TextButton({baseline=null;latest=null;status="Histograms cleared"}){Text("Reset")}
    }
    if(status.isNotBlank())Note(status)
    baseline?.let{first->Note("Baseline: "+first.objectRecords+" object records · "+first.unresolvedClassCount+" unresolved class identifiers")}
    latest?.let{last->
        Note("Later: "+last.objectRecords+" object records · "+last.unresolvedClassCount+" unresolved class identifiers")
        OutlinedTextField(query,{query=it.take(120)},label={Text("Filter growing class names")},singleLine=true,modifier=Modifier.fillMaxWidth())
        val previous=baseline
        if(previous!=null){
            val changes=remember(previous,last){compareDroidHeaps(previous,last)}
            if(changes.isEmpty())Note("No growth among resolved classes; this does not rule out leaks.")
            changes.filter{it.klass.contains(query,true)}.take(60).forEach{growth->
                SelectionContainer{Text(growth.klass+"\nObjects "+growth.before.instances+" → "+growth.after.instances+
                    " · payload "+growth.before.payloadBytes+" → "+growth.after.payloadBytes+" bytes",style=MaterialTheme.typography.bodySmall)}
            }
        }
    }
}
