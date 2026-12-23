package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.functionalSearchPanel(open:(String,Int)->Unit){
    var expanded by remember{mutableStateOf(false)}
    var index by remember(run.workspace){mutableStateOf<FunctionalCodeIndex?>(null)}
    var query by remember(run.workspace){mutableStateOf("")}
    var hits by remember(run.workspace){mutableStateOf<List<SemanticFunctionalHit>>(emptyList())}
    OutlinedButton({expanded=!expanded},enabled=idle){Text(if(expanded)"Close semantic code search" else "Semantic code search")}
    if(!expanded)return
    Note("Search by functionality, such as remember data after restart, request internet resources, screen-reader labels, or periodically retry work. Offline concept-vector ranking maps natural-language functionality to recognized implementation signals and ranks evidence by inverse frequency. Bounded first 300 saved sources, first 80,000 characters and 2,500 lines each; no model or internet needed. Approximate, not a learned language-model embedding or proof of behavior.")
    task("Index saved code functionality"){
        require(ChatTool.READ in enabled())
        val files=withContext(Dispatchers.IO){projectSources(storage)}
        index=withContext(Dispatchers.Default){FunctionalCodeIndex(files)}
        hits=emptyList()
        "Indexed recognized implementation signals in "+index!!.indexedCount+" source files."
    }
    OutlinedTextField(query,{query=it.take(1000);hits=emptyList()},label={Text("What does the code do?")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    task("Find matching functionality",index!=null && query.isNotBlank()){
        val exact=index ?:error("Index first")
        hits=withContext(Dispatchers.Default){exact.search(query)}
        if(hits.isEmpty())"No matching offline concept signals. Try a different functional question or regular symbol search."
        else "Found "+hits.size+" ranked candidate files."
    }
    hits.forEach{hit->
        Text(hit.path,style=MaterialTheme.typography.titleSmall)
        Note(hit.concepts.joinToString()+" · evidence lines "+hit.evidenceLines.joinToString())
        TextButton({open(hit.path,hit.evidenceLines.firstOrNull() ?:1)},enabled=idle){Text("Open candidate source")}
    }
}
