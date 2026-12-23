package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.scopedSymbolPanel(open:(String,Int)->Unit){
    val uiScope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var index by remember(run.workspace){mutableStateOf<LargeScopedProjectIndex?>(null)}
    var query by remember(run.workspace){mutableStateOf("")}
    var matches by remember(run.workspace){mutableStateOf<List<ScopedProjectSymbol>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<ScopedProjectSymbol?>(null)}
    var refs by remember(run.workspace){mutableStateOf<LargeScopedReferences?>(null)}
    OutlinedButton({expanded=!expanded},enabled=idle){Text(if(expanded)"Close scoped symbol index" else "Project-wide scoped symbols")}
    if(!expanded)return
    Note("Index current saved Kotlin/Java, JS/TS and Python declarations, nested owners, methods and properties where recognized, with clickable source lines. Owner-qualified and ambiguous bare reference candidates are distinguished. Streams saved sources file by file (up to 10,000 compatible files, 64 MiB scanned input and 100,000 declarations), retaining only declaration metadata and exact source digests. Unchanged file declarations are reused on refresh. Coverage and skipped/limited sources are explicit. Lexical scopes are approximate, not compiler type resolution. Use connected language server navigation for exact supported definitions/references.")
    task("Refresh project symbol index"){
        require(ChatTool.READ in enabled())
        run.checkResources();val previous=index
        index=withContext(Dispatchers.IO){buildLargeScopedIndex(storage,previous)}
        selected=null;refs=null;matches=emptyList()
        val observed=requireNotNull(index)
        "Indexed "+observed.declarations+" declarations across "+observed.files.size+" / "+observed.candidates+" compatible saved files; "+observed.refreshed+" refreshed, "+observed.reused+" reused."
    }
    index?.let{observed->Note((if(observed.completeInventory)"All observed eligible compatible files indexed" else "Partial index; skipped/limited sources remain")+" · "+observed.files.size+"/"+observed.candidates+" files · "+observed.skipped+" skipped · "+observed.declarations+" declarations · "+observed.inputBytes+" bytes observed · "+observed.reused+" reused")}
    OutlinedTextField(query,{query=it.take(160);matches=emptyList();selected=null;refs=null},label={Text("Class, method, qualified owner or path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Search scoped declarations",index!=null){
        val current=requireNotNull(index)
        val result=withContext(Dispatchers.Default){current.search(query)}
        matches=result.displayed
        selected=null;refs=null
        "Found "+result.total+" declaration candidates; showing "+matches.size+"."
    }
    fun openIfCurrent(path:String,line:Int){
        val expected=index?.expectedDigest(path) ?:return
        uiScope.launch{
            try{
                if(withContext(Dispatchers.IO){currentScopedDigest(run.storage,path)}==expected)open(path,line)
                else report="Source changed. Refresh the project symbol index."
            }catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){report="Current source not readable. Refresh the project symbol index."}
        }
    }
    matches.forEach{symbol->
        Text(symbol.qualified,style=MaterialTheme.typography.titleSmall)
        Note(symbol.kind+" · "+symbol.path+":"+symbol.line)
        Row{
            TextButton({openIfCurrent(symbol.path,symbol.line)},enabled=idle){Text("Open")}
            TextButton({
                action("Find scoped reference candidates"){
                    selected=symbol;refs=withContext(Dispatchers.IO){requireNotNull(index).references(storage,symbol)}
                    "Reference tokens are candidates, not resolved compiler calls."
                }
            },enabled=idle){Text("References")}
        }
    }
    refs?.let{report->
        Note("References for "+selected?.qualified.orEmpty()+if(report.ambiguous)" · same-name declarations exist" else "")
        if(report.truncated)Note("More candidates omitted at the bounded reference limit.")
        if(report.staleFiles>0)Note(report.staleFiles.toString()+" changed/missing files omitted; refresh before relying on references.")
        report.hits.forEach{hit->
            TextButton({openIfCurrent(hit.path,hit.line)},enabled=idle){Text(hit.path+":"+hit.line+":"+hit.column+" · "+hit.confidence)}
        }
    }
}
