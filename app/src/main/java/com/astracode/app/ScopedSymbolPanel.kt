package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Bench.scopedSymbolPanel(open:(String,Int)->Unit){
    val station=this
    val uiScope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var index by remember(run.workspace){mutableStateOf<LargeScopedProjectIndex?>(null)}
    var query by remember(run.workspace){mutableStateOf("")}
    var matches by remember(run.workspace){mutableStateOf<List<ScopedProjectSymbol>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<ScopedProjectSymbol?>(null)}
    var refs by remember(run.workspace){mutableStateOf<LargeScopedReferences?>(null)}
    var sameLanguage by remember(run.workspace){mutableStateOf(true)}
    var peek by remember(run.workspace){mutableStateOf<ScopedSourceReceipt?>(null)}
    var pendingOpen by remember(run.workspace){mutableStateOf<ScopedSourceReceipt?>(null)}
    var visibleHits by remember{mutableIntStateOf(40)}
    var visibleSymbols by remember{mutableIntStateOf(40)}
    fun resetSearch(){matches=emptyList();selected=null;refs=null;peek=null;pendingOpen=null;visibleSymbols=40;visibleHits=40}
    fun openCurrent(receipt:ScopedSourceReceipt){
        uiScope.launch{
            if(ChatTool.READ !in run.enabled()){station.report="Project read is disabled.";return@launch}
            val current=withContext(Dispatchers.IO){scopeReceiptCurrent(run.storage,receipt)}
            // Revocation and stale data can occur while the fresh read runs.
            if(current&&ChatTool.READ in run.enabled())open(receipt.path,receipt.line)
            else station.report="Indexed source changed, is protected, or read is disabled. Refresh the project symbol index."
        }
    }
    LaunchedEffect(run.active,pendingOpen,expanded){
        val receipt=pendingOpen
        if(!run.active&&receipt!=null){
            pendingOpen=null
            if(expanded)openCurrent(receipt)
        }
    }
    fun inspect(path:String,line:Int,column:Int,name:String,confidence:String,jump:Boolean){
        action(if(jump)"Verify and open indexed source" else "Inspect indexed source token"){
            authorize(ChatTool.READ,"Read the exact current saved indexed location in "+path)
            val expected=requireNotNull(index?.expectedDigest(path)){"Refresh project index"}
            val observed=withContext(Dispatchers.IO){inspectScopedSource(storage,path,expected,name,line,column,confidence)}
            peek=observed
            if(jump)pendingOpen=observed
            "Verified saved lexical token at "+path+":"+line+":"+column+". This is not compiler-resolved ownership."
        }
    }
    OutlinedButton({expanded=!expanded;if(!expanded){pendingOpen=null;peek=null}},enabled=idle){Text(if(expanded)"Close scoped symbol index" else "Project-wide scoped symbols")}
    if(!expanded)return
    XStudioCard("Project symbol explorer","Definitions, lexical token candidates and checked saved excerpts",Icons.Outlined.AccountTree){
        Note("Index current saved Kotlin/Java, JS/TS and Python declarations, nested owners, methods and properties where recognized. Streams up to 10,000 compatible files, 64 MiB and 100,000 declarations. Unchanged declarations are reused. References are lexical candidates, not compiler-resolved calls. For language-semantic navigation use a compatible language server.")
        task("Refresh project symbol index"){
            authorize(ChatTool.READ,"Index saved eligible project sources")
            run.checkResources();val previous=index
            index=withContext(Dispatchers.IO){buildLargeScopedIndex(storage,previous)}
            resetSearch()
            val observed=requireNotNull(index)
            "Indexed "+observed.declarations+" declarations across "+observed.files.size+" / "+observed.candidates+" compatible saved files; "+observed.refreshed+" refreshed, "+observed.reused+" reused."
        }
        index?.let{observed->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.secondaryContainer){
                    Column(Modifier.padding(9.dp)){Text(observed.declarations.toString(),style=MaterialTheme.typography.headlineSmall);Text("Declarations",style=MaterialTheme.typography.labelSmall)}
                }
                Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    Column(Modifier.padding(9.dp)){Text(observed.files.size.toString()+"/"+observed.candidates,style=MaterialTheme.typography.headlineSmall);Text("Eligible files indexed",style=MaterialTheme.typography.labelSmall)}
                }
            }
            Note((if(observed.completeInventory)"Complete observed eligible inventory" else "Partial index; skipped/limited sources remain")+" · "+observed.skipped+" skipped · "+observed.inputBytes+" bytes · "+observed.reused+" reused")
        }
        OutlinedTextField(query,{query=it.take(160);resetSearch()},label={Text("Class, method, qualified owner or path")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("scoped-symbol-query"))
        task("Search scoped declarations",index!=null){
            require(ChatTool.READ in enabled())
            val current=requireNotNull(index)
            val result=withContext(Dispatchers.Default){current.search(query)}
            matches=result.displayed;selected=null;refs=null;peek=null;visibleSymbols=40
            "Found "+result.total+" declaration candidates; showing "+matches.size+"."
        }
        Note("Reference scope")
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilterChip(sameLanguage,{sameLanguage=true;refs=null;peek=null;visibleHits=40},{Text("Same language")},enabled=idle,modifier=Modifier.testTag("scoped-reference-same-language"))
            FilterChip(!sameLanguage,{sameLanguage=false;refs=null;peek=null;visibleHits=40},{Text("All indexed languages")},enabled=idle,modifier=Modifier.testTag("scoped-reference-all-languages"))
        }
        matches.take(visibleSymbols).forEachIndexed{ordinal,symbol->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest,modifier=Modifier.fillMaxWidth().testTag("indexed-symbol-"+ordinal)){
                Column(Modifier.padding(9.dp)){
                    Text(symbol.qualified,style=MaterialTheme.typography.titleSmall)
                    Text(symbol.kind+" · "+symbol.path+":"+symbol.line+":"+symbol.column,style=MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        TextButton({inspect(symbol.path,symbol.line,symbol.column,symbol.name,"Indexed declaration",true)},enabled=idle){Text("Open")}
                        TextButton({inspect(symbol.path,symbol.line,symbol.column,symbol.name,"Indexed declaration",false)},enabled=idle){Text("Inspect")}
                        TextButton({
                            action("Find scoped reference candidates"){
                                authorize(ChatTool.READ,"Inspect current same-name tokens in indexed project sources")
                                selected=symbol;peek=null;visibleHits=40
                                val observed=requireNotNull(index)
                                val mode=sameLanguage
                                refs=withContext(Dispatchers.IO){observed.references(storage,symbol,sameLanguageOnly=mode)}
                                "Reference tokens are candidates, not resolved compiler calls."
                            }
                        },enabled=idle){Text("References")}
                    }
                }
            }
        }
        if(matches.size>visibleSymbols)TextButton({visibleSymbols=(visibleSymbols+40).coerceAtMost(200)},enabled=idle){Text("Show more declarations")}
    }
    refs?.let{result->
        val symbol=selected
        if(symbol!=null){
            XStudioCard("Reference candidates",symbol.qualified,Icons.Outlined.FindInPage){
                Note((if(result.sameLanguageOnly)(scopedReferenceFamily(symbol.path)?:"Same-language")+" only" else "Across all indexed languages")+
                    if(result.ambiguous)" · multiple same-name declarations" else " · lexical candidates")
                if(result.excludedLanguageFiles>0)Note(result.excludedLanguageFiles.toString()+" other-language indexed files excluded by scope.")
                if(result.unindexedEligibleFiles>0)Note(result.unindexedEligibleFiles.toString()+" currently eligible files are absent from the index. Refresh for broader coverage.")
                if(result.truncated)Note("More candidates omitted at the bounded reference limit; later files were not inspected.")
                if(result.staleFiles>0)Note(result.staleFiles.toString()+" changed/missing inspected files omitted; refresh before relying on references.")
                val declaration=result.hits.count{it.confidence=="Indexed declaration"}
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.secondaryContainer){
                        Column(Modifier.padding(10.dp)){Text(declaration.toString(),style=MaterialTheme.typography.headlineMedium);Text("Selected declaration",style=MaterialTheme.typography.labelSmall)}
                    }
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                        Column(Modifier.padding(10.dp)){Text((result.hits.size-declaration).toString(),style=MaterialTheme.typography.headlineMedium);Text("Other token candidates",style=MaterialTheme.typography.labelSmall)}
                    }
                }
                result.hits.take(visibleHits).forEachIndexed{ordinal,hit->
                    Surface(onClick={inspect(hit.path,hit.line,hit.column,symbol.name,hit.confidence,false)},enabled=idle,
                        modifier=Modifier.fillMaxWidth().testTag("scoped-reference-row-"+ordinal),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surface){
                        Row(Modifier.padding(9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Icon(Icons.Outlined.Code,null,tint=MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)){
                                Text(hit.path+":"+hit.line+":"+hit.column,style=MaterialTheme.typography.titleSmall)
                                Text(hit.confidence,style=MaterialTheme.typography.bodySmall)
                            }
                            Text("Peek",style=MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if(result.hits.size>visibleHits)TextButton({visibleHits=(visibleHits+40).coerceAtMost(250)},enabled=idle){Text("Show more candidates")}
            }
        }
    }
    peek?.let{receipt->
        XStudioCard("Verified saved token",receipt.name+" · "+receipt.path+":"+receipt.line+":"+receipt.column,Icons.Outlined.Code){
            Note(receipt.confidence+" · digest "+receipt.digest.take(12))
            Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                SelectionContainer{Text(receipt.excerpt,Modifier.fillMaxWidth().padding(10.dp).testTag("scoped-reference-excerpt"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
            TextButton({openCurrent(receipt)},enabled=idle,modifier=Modifier.testTag("scoped-reference-open")){Text("Open verified source line")}
            Note("The opened line is checked again against the same exact saved digest. This does not establish semantic reference ownership.")
        }
    }
}
