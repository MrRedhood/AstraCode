package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.scopedSymbolPanel(open:(String,Int)->Unit){
    var expanded by remember{mutableStateOf(false)}
    var index by remember(run.workspace){mutableStateOf<ScopedProjectSymbolIndex?>(null)}
    var query by remember(run.workspace){mutableStateOf("")}
    var matches by remember(run.workspace){mutableStateOf<List<ScopedProjectSymbol>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<ScopedProjectSymbol?>(null)}
    var refs by remember(run.workspace){mutableStateOf<ScopedReferenceReport?>(null)}
    OutlinedButton({expanded=!expanded},enabled=idle){Text(if(expanded)"Close scoped symbol index" else "Project-wide scoped symbols")}
    if(!expanded)return
    Note("Index current saved Kotlin/Java, JS/TS and Python declarations, nested owners, methods and properties where recognized, with clickable source lines. Owner-qualified and ambiguous bare reference candidates are distinguished. Bounded up to 1,000 compatible sources and 40,000 declarations; lexical scopes are approximate, not compiler type resolution. Use connected language server navigation for exact supported definitions/references.")
    task("Refresh project symbol index"){
        require(ChatTool.READ in enabled())
        val files=readSources()
        index=withContext(Dispatchers.Default){ScopedProjectSymbolIndex(files)}
        selected=null;refs=null;matches=emptyList()
        "Indexed "+index!!.symbols.size+" declarations across "+index!!.indexedFiles+" compatible files."
    }
    OutlinedTextField(query,{query=it.take(160);matches=emptyList();selected=null;refs=null},label={Text("Class, method, qualified owner or path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Search scoped declarations",index!=null){
        val current=requireNotNull(index)
        matches=withContext(Dispatchers.Default){current.search(query)}
        selected=null;refs=null
        "Found "+matches.size+" displayed declaration candidates."
    }
    matches.forEach{symbol->
        Text(symbol.qualified,style=MaterialTheme.typography.titleSmall)
        Note(symbol.kind+" · "+symbol.path+":"+symbol.line)
        Row{
            TextButton({open(symbol.path,symbol.line)},enabled=idle){Text("Open")}
            TextButton({
                action("Find scoped reference candidates"){
                    selected=symbol;refs=withContext(Dispatchers.Default){requireNotNull(index).references(symbol)}
                    "Reference tokens are candidates, not resolved compiler calls."
                }
            },enabled=idle){Text("References")}
        }
    }
    refs?.let{report->
        Note("References for "+selected?.qualified.orEmpty()+if(report.ambiguous)" · same-name declarations exist" else "")
        if(report.truncated)Note("More candidates omitted at the bounded reference limit.")
        report.hits.forEach{hit->
            TextButton({open(hit.path,hit.line)},enabled=idle){Text(hit.path+":"+hit.line+":"+hit.column+" · "+hit.confidence)}
        }
    }
}
