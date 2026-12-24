package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineRepairPanel(){
    var enabled by remember(run.workspace){mutableStateOf(run.prefs.getBoolean(offlineFormatKey(run.workspace),false))}
    var path by remember(run.workspace){mutableStateOf("")}
    var proposal by remember(run.workspace){mutableStateOf<Revision?>(null)}
    installedFormatterPanel()
    SectionHeading("Deterministic offline code repairs")
    Note("Supported JSON formatting changes only insignificant whitespace and never blocks saving invalid drafts. Trailing comma repair only when strict parsing identifies a repairable JSON file; preview and approve before writing.")
    Row{
        Checkbox(enabled,{next->
            actionFor(AstraSystem.CORE,"Configure format-on-save"){
                if(next)check(gate.review("Enable offline JSON format-on-save?","Valid saved private-workspace JSON is formatted locally. Invalid drafts, recognized protected text, imported external-copy edits and other languages are left unchanged.","Enable"))
                check(prefs.edit().putBoolean(offlineFormatKey(workspace),next).commit())
                enabled=next
                if(next)"Offline JSON format-on-save enabled." else "Offline JSON format-on-save disabled."
            }
        },enabled=idle)
        Text("Format compatible JSON when saving")
    }
    OutlinedTextField(path,{path=it.take(512);proposal=null},label={Text("Saved JSON path")},modifier=Modifier.fillMaxWidth(),enabled=idle,singleLine=true)
    operatingTask(AstraSystem.CORE,"Find recognized trailing-comma repair",path.endsWith(".json",true)){
        authorize(ChatTool.READ,"Inspect exact saved JSON "+path)
        check(!dirty())
        val prior=withContext(Dispatchers.IO){projectText(storage,path)}?:error("File missing")
        val fixed=withContext(Dispatchers.Default){repairOfflineJsonTrailingComma(prior)}
        proposal=fixed?.let{Revision(path,prior,it)}
        proposal?.diff()?:"No unambiguous supported repair found."
    }
    proposal?.let{edit->
        operatingTask(AstraSystem.CORE,"Review and apply validated repair"){
            check(!prefs.getBoolean("chat-plan-$workspace",false))
            check(gate.review("Apply locally validated JSON fix?",offlineJsonReviewText(edit,"Remove only trailing commas immediately before closing delimiters outside strings; strict parse verifies result. No other text changes."),"Apply"))
            checkpoint()
            applyBatch(listOf(edit),true)
            proposal=null
            "Strict JSON validation passed before write. A source checkpoint supports recovery."
        }
    }
}
