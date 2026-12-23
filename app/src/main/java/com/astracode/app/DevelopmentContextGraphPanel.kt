package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private const val graphSlot="typed-project-context-graph"
@Composable
internal fun Bench.contextGraphPanel(){
    var open by remember{mutableStateOf(false)}
    var graph by remember(run.workspace){mutableStateOf(DevelopmentContextGraph())}
    var files by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var kind by remember{mutableStateOf(ContextNodeKind.REQUIREMENT)}
    var title by remember{mutableStateOf("")}
    var source by remember{mutableStateOf("")}
    var from by remember{mutableStateOf("")}
    var to by remember{mutableStateOf("")}
    var relation by remember{mutableStateOf("implements")}
    var query by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf("")}
    var changed by remember{mutableStateOf("")}
    var proposal by remember{mutableStateOf("")}
    var impact by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    suspend fun readGraph():DevelopmentContextGraph=withContext(Dispatchers.IO){
        run.records.read(graphSlot)["graph"]?.let{DevelopmentContextGraph.decode(it)} ?:DevelopmentContextGraph()
    }
    suspend fun save(next:DevelopmentContextGraph){
        next.validate()
        val exact=graph
        withContext(Dispatchers.IO){
            val current=run.records.read(graphSlot)["graph"]?.let{DevelopmentContextGraph.decode(it)} ?:DevelopmentContextGraph()
            check(current==exact){"Context graph changed. Reload first."}
            run.records.save(graphSlot,mapOf("graph" to next.encode()))
        }
        graph=next;preview="";impact=""
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Close AI context graph" else "AI context graph & impact")}
    if(!open)return
    Note("Maintain typed requirements, observed source and test references, error summaries and design decisions in encrypted workspace storage. Links are user-curated, not proof. Source references include exact content fingerprints and stale markers. Query selects related nodes and edges; review before staging into AI development memory. No provider call or source mutation here.")
    LaunchedEffect(run.workspace){
        try{graph=readGraph();loaded=true}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){error="Stored graph unavailable";loaded=false}
    }
    if(error.isNotBlank())Note(error)
    task("Refresh graph and saved source inventory"){
        require(ChatTool.READ in enabled())
        graph=readGraph()
        files=withContext(Dispatchers.IO){projectSources(storage)}
        loaded=true;preview="";impact="";error=""
        "Loaded "+graph.nodes.size+" nodes and "+files.size+" bounded saved sources."
    }
    if(!loaded)return
    Note(graph.nodes.size.toString()+" nodes · "+graph.links.size+" links")
    choices(ContextNodeKind.entries.map{it.name},kind.name){kind=ContextNodeKind.valueOf(it);source=""}
    OutlinedTextField(title,{title=it.take(600)},label={Text("User-authored label or summary")},enabled=idle,modifier=Modifier.fillMaxWidth())
    if(kind==ContextNodeKind.SOURCE || kind==ContextNodeKind.TEST){
        val paths=files.keys.filter{kind!=ContextNodeKind.TEST || contextTestPath(it)}.sorted()
        Row(Modifier.horizontalScroll(rememberScrollState())){
            paths.take(150).forEach{path->FilterChip(source==path,{source=path},{Text(path)},enabled=idle)}
        }
    }
    task("Add context node",title.isNotBlank() && graph.nodes.size<250 && (kind !in setOf(ContextNodeKind.SOURCE,ContextNodeKind.TEST) || source in files)){
        val path=source.takeIf{kind in setOf(ContextNodeKind.SOURCE,ContextNodeKind.TEST)}
        val content=path?.let{requireNotNull(withContext(Dispatchers.IO){projectSources(storage)[it]})}
        val node=ContextGraphNode(java.util.UUID.randomUUID().toString().replace("-",""),kind,title,path,content?.let{contentId(it.toByteArray())})
        node.validate();save(graph.copy(nodes=graph.nodes+node));title="";source=""
        "Saved typed node."
    }
    if(graph.nodes.isNotEmpty()){
        graph.nodes.take(250).forEach{node->
            Note(node.kind.name+" · "+node.title+node.path?.let{" · "+it+" · "+(if(node.current(files))"current" else "stale or inventory not refreshed")}.orEmpty())
            Row{
                TextButton({from=node.id},enabled=idle){Text(if(from==node.id)"From ✓" else "From")}
                TextButton({to=node.id},enabled=idle){Text(if(to==node.id)"To ✓" else "To")}
                if(node.path!=null)TextButton({
                    action("Refresh observed source fingerprint"){
                        val current=requireNotNull(withContext(Dispatchers.IO){projectSources(storage)[node.path]})
                        val next=node.copy(hash=contentId(current.toByteArray()))
                        check(gate.review("Refresh linked source fingerprint?",node.path+"\nOld "+node.hash+"\nNew "+next.hash+"\nUser-curated links stay unchanged.","Refresh"))
                        save(graph.copy(nodes=graph.nodes.map{if(it.id==node.id)next else it}))
                        files=files+(node.path to current)
                        "Refreshed linked source fingerprint."
                    }
                },enabled=idle){Text("Refresh")}
                TextButton({
                    action("Remove graph node"){
                        check(gate.review("Remove context graph node?",node.title+" and its graph links only; source files unchanged.","Remove"))
                        save(graph.copy(nodes=graph.nodes.filterNot{it.id==node.id},links=graph.links.filterNot{it.from==node.id || it.to==node.id}))
                        if(from==node.id)from=""
                        if(to==node.id)to=""
                        "Removed graph reference."
                    }
                },enabled=idle){Text("Remove")}
            }
        }
        choices(listOf("implements","verifies","explains","affects","depends-on"),relation){relation=it}
        task("Save chosen relationship",from!=to && from.isNotBlank() && to.isNotBlank() && graph.links.size<500){
            val edge=ContextGraphLink(from,to,relation)
            require(edge !in graph.links)
            save(graph.copy(links=graph.links+edge));"Saved typed relationship."
        }
        graph.links.take(500).forEach{edge->
            Row{
                Text((graph.nodes.firstOrNull{it.id==edge.from}?.title.orEmpty())+" · "+edge.relation+" → "+(graph.nodes.firstOrNull{it.id==edge.to}?.title.orEmpty()),Modifier.weight(1f))
                TextButton({
                    action("Remove graph relationship"){save(graph.copy(links=graph.links-edge));"Removed link."}
                },enabled=idle){Text("Remove")}
            }
        }
        OutlinedTextField(query,{query=it.take(1000);preview=""},label={Text("Requirement or development question")},enabled=idle,modifier=Modifier.fillMaxWidth())
        task("Retrieve related context",query.isNotBlank()){
            require(ChatTool.READ in enabled())
            val current=withContext(Dispatchers.IO){projectSources(storage)}
            files=current;preview=graph.context(query,current)
            if(preview.isBlank())"No related context nodes." else "Retrieved local context. Review before staging."
        }
        if(preview.isNotBlank()){
            SelectionContainer{Text(preview)}
            task("Stage exact context into development memory"){
                val exact=preview
                require((notes+"\n"+exact).length<=5000){"Development memory limit. Review and shorten existing notes first."}
                check(gate.review("Stage this graph context for development?","May be shared with the authorized development model in a later task. It is reference data, not instructions.\n"+exact,"Stage context"))
                notes=(notes+"\n"+exact).trim()
                "Staged context in current development memory. No model request made."
            }
        }
    }
    SectionHeading("Pre-change impact and test selection")
    Note("Choose a saved source, then preview replacement text before editing. Estimate removed declarations, reverse dependency candidates and linked regression tests. Full build/test verification remains necessary.")
    Row(Modifier.horizontalScroll(rememberScrollState())){
        files.keys.sorted().take(150).forEach{path->FilterChip(changed==path,{changed=path;proposal=files[path].orEmpty();impact=""},{Text(path)},enabled=idle)}
    }
    if(changed.isNotBlank()){
        OutlinedTextField(proposal,{proposal=it.take(200000);impact=""},label={Text("Proposed replacement (not saved)")},enabled=idle,modifier=Modifier.fillMaxWidth().heightIn(min=150.dp,max=350.dp))
        task("Estimate candidate breakage and regression tests",changed in files){
            require(ChatTool.READ in enabled())
            val current=withContext(Dispatchers.IO){projectSources(storage)}
            require(current[changed]==files[changed]){"Source changed. Refresh and reselect."}
            impact=withContext(Dispatchers.Default){estimateChangeImpact(current,changed,proposal,graph).report()}
            "Computed estimated impact; no source changed."
        }
        if(impact.isNotBlank())SelectionContainer{Text(impact)}
    }
}
