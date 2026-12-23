package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.persistentKnowledgePanel(){
    var expanded by remember{mutableStateOf(false)}
    var index by remember(run.workspace){mutableStateOf<WorkspaceKnowledgeIndex?>(null)}
    var query by remember(run.workspace){mutableStateOf("")}
    var preview by remember(run.workspace){mutableStateOf("")}
    var localGuidance by remember(run.workspace){mutableStateOf("")}
    OutlinedButton({expanded=!expanded},enabled=idle){Text(if(expanded)"Close project knowledge" else "Persistent project knowledge")}
    if(!expanded)return
    Note("Encrypted workspace memory indexes bounded saved architecture, dependencies, declarations and estimated source references. Saved coding/testing rules, corrections and previous verified repair lessons stay in their existing separately controlled memory layers. This index stores only metadata and source fingerprints; no raw source, credentials or provider requests from indexing. Recheck stale knowledge before acting.")
    LaunchedEffect(run.workspace){
        index=withContext(Dispatchers.IO){runCatching{run.records.read(workspaceKnowledgeSlot)["index"]?.let{WorkspaceKnowledgeIndex.decode(it)}}.getOrNull()}
    }
    task("Refresh persistent project knowledge"){
        require(ChatTool.READ in enabled())
        val files=readSources()
        val fresh=withContext(Dispatchers.Default){buildWorkspaceKnowledge(files,System.currentTimeMillis())}
        withContext(Dispatchers.IO){records.save(workspaceKnowledgeSlot,mapOf("index" to fresh.encode()))}
        index=fresh;preview=""
        "Saved "+fresh.facts.size+" metadata facts for "+fresh.files+" eligible saved files."
    }
    val automatic=cfg["knowledgeRefresh"]=="on"
    task(if(automatic)"Disable daily knowledge refresh" else "Enable daily knowledge refresh"){
        if(!automatic)check(gate.review("Refresh knowledge while workspace is open?","Once daily while idle, review local architecture/source metadata only. No provider or network call.","Enable local refresh"))
        configureBench(mapOf("knowledgeRefresh" to if(automatic)"off" else "on"))
        if(automatic)"Automatic knowledge refresh disabled." else "Daily open-workspace refresh enabled."
    }
    val share=cfg["knowledgeShare"]=="on"
    task(if(share)"Disable knowledge sharing" else "Share relevant indexed metadata in development"){
        if(!share){
            check(gate.review("Share relevant project knowledge with development models?","Future authorized development model requests may include matching architecture, dependency, declaration and estimated relationship metadata (bounded 3,500 characters), labeled if stale. No additional provider or request is made. Existing correction/rule/lesson settings remain separate.","Allow metadata context"))
        }
        configureBench(mapOf("knowledgeShare" to if(share)"off" else "on"))
        if(share)"Knowledge stays local." else "Related metadata may be included in authorized development requests."
    }
    index?.let{snapshot->
        Note("Captured "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.at))+" · "+snapshot.files+" eligible files · "+snapshot.facts.size+" facts · SHA "+snapshot.source.take(12))
        OutlinedTextField(query,{query=it.take(1000);preview="";localGuidance=""},label={Text("Development question")},modifier=Modifier.fillMaxWidth(),enabled=idle)
        task("Retrieve matching project knowledge",query.isNotBlank()){
            require(ChatTool.READ in enabled())
            val current=withContext(Dispatchers.IO){sourceFingerprint(knowledgeEligible(projectSources(storage)))}
            preview=knowledgeRelevant(snapshot,query,current)
            val rules=withContext(Dispatchers.IO){ProjectAiRuleMemory(app,workspace).read()}
            val corrections=withContext(Dispatchers.IO){ProjectCorrectionMemory(app,workspace).list()}
            localGuidance=buildString{
                appendLine("Existing local guidance (not automatically shared unless its own setting allows):")
                if(rules.architecture.isNotBlank())appendLine("Architecture: "+rules.architecture)
                if(rules.coding.isNotBlank())appendLine("Coding: "+rules.coding)
                if(rules.testing.isNotBlank())appendLine("Testing: "+rules.testing)
                appendLine(projectCorrectionContext(corrections,query))
                appendLine(relevantLessons(repairLessons,query))
            }.take(3000)
            "Retrieved matching metadata and separately controlled guidance; no model call."
        }
        if(preview.isNotBlank())SelectionContainer{Text(preview)}
        if(localGuidance.isNotBlank())SelectionContainer{Text(localGuidance)}
        task("Remove persisted knowledge index"){
            check(gate.review("Remove project knowledge metadata?","Only the encrypted metadata index is removed. Existing rules, corrections, source files and repair lessons remain.","Remove index"))
            withContext(Dispatchers.IO){records.save(workspaceKnowledgeSlot,emptyMap())}
            index=null;preview="";localGuidance=""
            configureBench(mapOf("knowledgeRefresh" to "off","knowledgeShare" to "off"))
            "Removed index and disabled its refresh/sharing."
        }
    }
}
