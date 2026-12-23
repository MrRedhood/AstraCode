package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal suspend fun DevelopmentRun.refreshDigitalTwin():DigitalTwinSnapshot{
    val draftGoal=goal;val criteria=mission?.spec?.criteria.orEmpty();val settings=benchSettings
    return withContext(Dispatchers.IO){
        val source=projectSources(storage)
        val previous=records.read(digitalTwinSlot)["snapshot"]?.let{DigitalTwinSnapshot.decode(it)}
        val graph=records.read("typed-project-context-graph")["graph"]?.let{DevelopmentContextGraph.decode(it)}?:DevelopmentContextGraph()
        val history=readHealth(records.read("health-runs")["entries"])
        val record=records.read("build-record")
        val health=readUnifiedHealth(settings["unifiedHealthTrend"])
        val bugs=readHunterFindings(settings["hunterFindings"])
        val next=withContext(Dispatchers.Default){buildDigitalTwin(source,previous,graph,history,record,health,bugs,draftGoal,criteria,System.currentTimeMillis())}
        records.save(digitalTwinSlot,mapOf("snapshot" to next.encode()));next
    }
}
@Composable
internal fun Bench.digitalTwinPage(openSource:(String,Int)->Unit){
    var open by remember(run.workspace){mutableStateOf(false)}
    var twin by remember(run.workspace){mutableStateOf<DigitalTwinSnapshot?>(null)}
    var stale by remember(run.workspace){mutableStateOf(true)}
    var generation by remember(run.workspace){mutableIntStateOf(0)}
    var filter by remember{mutableStateOf("All")}
    var query by remember{mutableStateOf("")}
    var target by remember{mutableStateOf("")}
    var proposal by remember{mutableStateOf("")}
    var page by remember{mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    DisposableEffect(open,run.workspace){
        val listener=if(open)runCatching{run.storage.addChangeListener{scope.launch{stale=true;generation++}}}.getOrNull() else null
        onDispose{listener?.close()}
    }
    LaunchedEffect(open,generation,run.active,run.pending){
        if(!open||run.active||run.pending)return@LaunchedEffect
        delay(500)
        try{twin=run.refreshDigitalTwin();stale=false}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){stale=true;report="Digital Twin refresh unavailable; previous snapshot, if any, is not represented as current."}
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide Digital Twin" else "Astra Digital Twin")}
    if(!open)return
    Note("Incrementally reuses unchanged per-file structural observations, connects current project files/declarations/dependencies, literal API/DB schemas, screens and navigation, test sources, curated requirements/decisions/errors, recorded build/test/health and bug findings. Estimated lexical relationships are not compiler or live application truth. Refreshes locally when saved source changes while this panel is open and idle; no API needed.")
    operatingTask(AstraSystem.MIND,"Refresh local Digital Twin"){
        twin=refreshDigitalTwin();stale=false
        "Digital Twin refreshed from bounded saved source and historical evidence."
    }
    val sharing=cfg["digitalTwinShare"]=="on"
    FilterChip(sharing,{
        actionFor(AstraSystem.MIND,if(sharing)"Disable Digital Twin context sharing" else "Review Digital Twin context sharing"){
            if(!sharing)check(gate.review("Use related Digital Twin reference metadata in selected model requests?",
                "Only bounded matching structural labels and existing project evidence, stale labels included. Chat and Development require Read scope and their normal provider permission. No raw source, provider credentials, extra calls or background sharing.","Enable metadata sharing"))
            configureBench(mapOf("digitalTwinShare" to if(sharing)"off" else "on"))
            if(sharing)"Digital Twin sharing disabled." else "Related Twin metadata may be included in future explicitly sent model prompts."
        }
    },{Text("Share relevant Twin metadata")},enabled=idle)
    twin?.let{current->
        Note("Source "+current.source.take(12)+" · "+current.files.size+" files · "+current.changed+" changed/removed since last snapshot · "+current.omitted+" outside bounded coverage"+if(stale)" · stale" else " · observed saved snapshot")
        Row(Modifier.horizontalScroll(rememberScrollState())){(listOf("All")+TwinKind.entries.map{it.name}).forEach{kind->FilterChip(filter==kind,{filter=kind;page=0},{Text(kind)})}}
        OutlinedTextField(query,{query=it.take(160);page=0},label={Text("Search architecture, schema, screen or evidence")})
        val matches=(current.files.flatMap{f->f.facts.map{Triple(it,f.path,f.references)}}+current.evidence.map{Triple(it,"",emptyList<String>())})
            .filter{(fact,path,_)->(filter=="All"||fact.kind.name==filter)&&(query.isBlank()||fact.label.contains(query,true)||path.contains(query,true))}
        Note(matches.size.toString()+" matching observations")
        matches.drop(page*30).take(30).forEach{(fact,path,refs)->
            if(path.isNotBlank())TextButton({openSource(path,fact.line?:1)}){Text(fact.kind.name+" · "+fact.label+" · "+path)}
            else Note(fact.kind.name+" · "+fact.label+if(fact.current)"" else " · historical/stale")
            if(refs.isNotEmpty()&&filter=="SYMBOL")Note("Estimated dependencies: "+refs.take(5).joinToString())
        }
        Row{TextButton({page--},enabled=page>0){Text("Previous")};TextButton({page++},enabled=(page+1)*30<matches.size){Text("Next")}}
        if(current.curated.links.isNotEmpty()){
            SectionHeading("Explicit requirement and evidence connections")
            val map=current.curated.nodes.associateBy{it.id}
            current.curated.links.take(20).forEach{link->Note(map[link.from]?.title.orEmpty()+" → "+link.relation+" → "+map[link.to]?.title.orEmpty())}
        }
        SectionHeading("Predict change impact")
        OutlinedTextField(target,{target=it.take(240)},label={Text("Saved relative source path")})
        OutlinedTextField(proposal,{proposal=it.take(50000)},modifier=Modifier.fillMaxWidth().heightIn(min=80.dp,max=200.dp),label={Text("Proposed replacement source (not applied)")})
        operatingTask(AstraSystem.MIND,"Estimate affected files and tests",target.isNotBlank()){
            require(ChatTool.READ in enabled())
            val files=readSources()
            estimateChangeImpact(files,target,proposal,current.curated).report()
        }
    }
    operatingTask(AstraSystem.MIND,"Erase stored Twin metadata"){
        check(gate.review("Erase local Digital Twin?", "Remove encrypted Twin metadata only and turn off model sharing. Source, curated graph and project history remain.", "Erase"))
        withContext(Dispatchers.IO){records.save(digitalTwinSlot,emptyMap())};configureBench(mapOf("digitalTwinShare" to "off"))
        twin=null;open=false;stale=true
        "Twin metadata erased."
    }
}
