package com.astracode.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun Bench.advancedArchitectPanel(access:ChatAccess){
    SectionHeading("AstraArchitect · Architecture studio")
    Note("Local source evidence, not runtime traces or a compiler-wide model. Simple declarations and explicit module references are visualized; unresolved targets, dynamic dependencies, reflection and generated code are omitted.")
    if(!access.privateProject){Note("Use a private project.");return}
    var snapshot by remember{mutableStateOf<ArchitectSnapshot?>(null)}
    var tab by remember{mutableStateOf("UML")}
    var originalScope by remember{mutableStateOf("")}
    var rules by remember{mutableStateOf(cfg["rules"]?:DEFAULT_LAYERS)}
    var violations by remember{mutableStateOf<List<String>?>(null)}
    var journal by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    task("Scan saved architecture sources"){
        authorize(ChatTool.READ,"Analyze bounded saved architecture sources locally.")
        val files=readSources()
        val job=currentCoroutineContext()
        snapshot=withContext(Dispatchers.Default){architectSnapshot(files){job.ensureActive()}}
        originalScope=sourceFingerprint(files);violations=null
        "Scanned ${files.size} eligible source and configuration files. Visual evidence is a snapshot."
    }
    choices(listOf("UML","Modules","Calls","Data flow","Navigation","Boundaries","Complexity","Decisions"),tab){tab=it}
    if(tab=="Decisions"){
        advancedDecisionJournal(journal){journal=it}
        return
    }
    val model=snapshot?:return
    when(tab){
        "UML"->{
            Note("Class/interface declarations and unique simple base-name candidates. Ownership and generic type resolution are not inferred.")
            ArchitectGraph(model.classes,access)
        }
        "Modules"->{
            Note("Recognized Gradle build directories and literal project dependencies only. Dynamic settings mappings and transitive resolution are not modeled.")
            ArchitectGraph(model.modules,access)
            SectionHeading("Observed dependency cycles")
            if(model.cycles.isEmpty())Note("No cycle in the supported observed edges; not a proof of an acyclic project.")
            model.cycles.forEach{loop->
                Surface(color=MaterialTheme.colorScheme.errorContainer,shape=MaterialTheme.shapes.small){
                    Text(loop.joinToString(" → "),Modifier.fillMaxWidth().padding(12.dp),color=MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        "Calls"->{
            Note("Unique unqualified function names in supported declaration regions. Overloads, member dispatch, closures and ambiguous names remain candidates or are omitted.")
            ArchitectGraph(model.calls,access)
        }
        "Data flow"->{
            Note("Visual straight-line definition/read/write chains and simple identifier arguments to unique same-arity supported local functions. Kotlin/Java/JS/TS flat function regions only; unsupported control flow or complex expressions stop a chain. No compiler binding, alias/return propagation or security taint analysis. Standalone assignment candidates are unlinked.")
            ArchitectGraph(model.data,access)
        }
        "Navigation"->{
            Note("Visual Android Navigation XML destination/action links. Compose/React/custom runtime navigation is not inferred.")
            ArchitectGraph(model.navigation,access)
            advancedNavigationDesigner()
        }
        "Boundaries"->{
            OutlinedTextField(rules,{rules=it.take(3000);violations=null},label={Text("Forbidden directory pairs (one A/ -> B/ per line)")},
                enabled=idle,minLines=3,modifier=Modifier.fillMaxWidth())
            task("Save and validate architecture boundaries"){
                requireAssetArchitectEdit()
                val current=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
                require(current==originalScope){"Sources changed; rescan before validating."}
                violations=withContext(Dispatchers.Default){architectBoundaryViolations(model,rules)}
                requireAssetArchitectEdit()
                configureBench(mapOf("rules" to rules))
                "${violations.orEmpty().size} observed candidate violations (max 160)."
            }
            violations?.let{hits->
                if(hits.isEmpty())Note("No forbidden edge among the supported observed relationships.")
                hits.take(40).forEach{hit->
                    Surface(color=MaterialTheme.colorScheme.errorContainer,shape=MaterialTheme.shapes.small){
                        Text(hit,Modifier.fillMaxWidth().padding(10.dp),style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        "Complexity"->ArchitectMetrics(model.metrics,model.modules,access)
    }
}

@Composable
private fun ArchitectGraph(graph:ArchitectDiagram,access:ChatAccess){
    var query by remember(graph){mutableStateOf("")}
    var selected by remember(graph){mutableStateOf<String?>(null)}
    val matching=remember(graph,query){
        graph.nodes.filter{query.isBlank()||it.name.contains(query,true)||it.path.contains(query,true)}
    }
    val focus=selected?.let{id->graph.nodes.firstOrNull{it.id==id}}
    val displayed=remember(graph,matching,focus){
        if(focus==null)matching.take(12)
        else {
            val connected=graph.edges.flatMap{edge->
                when(focus.id){edge.from->listOf(edge.to);edge.to->listOf(edge.from);else->emptyList()}
            }.toSet()
            listOf(focus)+graph.nodes.filter{it.id in connected&&it.id!=focus.id}.take(11)
        }
    }
    Text("${graph.nodes.size} nodes · ${graph.edges.size} observed links",style=MaterialTheme.typography.titleMedium)
    OutlinedTextField(query,{query=it.take(120);selected=null},label={Text("Filter nodes")},singleLine=true,
        modifier=Modifier.fillMaxWidth().testTag("advanced-architect-filter"))
    if(displayed.isEmpty()){Note("No supported evidence for this view.");return}
    val nodes=displayed.mapIndexed{i,n->n.id to i}.toMap()
    val lineColor=MaterialTheme.colorScheme.secondary
    val nodeColor=MaterialTheme.colorScheme.primary
    val centerColor=MaterialTheme.colorScheme.tertiary
    val textColor=MaterialTheme.colorScheme.onPrimary.toArgb()
    Canvas(Modifier.fillMaxWidth().height((maxOf(2,(displayed.size+2)/3)*62).dp)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(12.dp)).testTag("advanced-architect-graph")){
        fun pos(i:Int):Offset{
            val columns=3
            val x=(i%columns+0.5f)*size.width/columns
            val rows=maxOf(2,(displayed.size+2)/3)
            val y=(i/columns+0.5f)*size.height/rows
            return Offset(x,y)
        }
        graph.edges.forEach{edge->
            val a=nodes[edge.from];val b=nodes[edge.to]
            if(a!=null&&b!=null&&a!=b){
                val start=pos(a);val end=pos(b)
                val delta=end-start
                val ratio=kotlin.math.sqrt(delta.x*delta.x+delta.y*delta.y)
                if(ratio>0){
                    val unit=delta/ratio
                    val head=end-unit*14.dp.toPx()
                    drawLine(lineColor,start+unit*14.dp.toPx(),head,2.dp.toPx())
                    val side=Offset(-unit.y,unit.x)
                    drawLine(lineColor,head,head-unit*8.dp.toPx()+side*4.dp.toPx(),2.dp.toPx())
                    drawLine(lineColor,head,head-unit*8.dp.toPx()-side*4.dp.toPx(),2.dp.toPx())
                }
            }
        }
        displayed.forEachIndexed{i,node->
            val center=pos(i)
            val shade=if(node.id==focus?.id)centerColor else nodeColor
            drawCircle(shade,14.dp.toPx(),center)
            drawIntoCanvas{canvas->
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                    color=textColor;textSize=11.dp.toPx();textAlign=android.graphics.Paint.Align.CENTER
                }
                canvas.nativeCanvas.drawText((i+1).toString(),center.x,center.y+4.dp.toPx(),paint)
            }
        }
    }
    if(focus!=null) TextButton({selected=null}){Text("Show search results")}
    if(matching.size>12&&focus==null)Note("12 graph nodes shown; filter to locate a different node.")
    displayed.forEachIndexed{index,node->
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer,RoundedCornerShape(8.dp)).padding(8.dp),
            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Badge{Text((index+1).toString())}
            Column(Modifier.weight(1f)){Text(node.name,style=MaterialTheme.typography.titleSmall);Note(node.kind+"\n"+node.path+":"+node.line)}
            TextButton({selected=node.id}){Text("Focus")}
            TextButton({access.jump?.invoke(node.path,node.line)},enabled=access.jump!=null){Text("Open")}
        }
    }
    val related=graph.edges.filter{(focus==null&&it.from in nodes&&it.to in nodes)||(focus!=null&&(it.from==focus.id||it.to==focus.id))}
    val names=remember(graph){graph.nodes.associateBy{it.id}}
    related.take(36).forEach{edge->
        Text((names[edge.from]?.name?:edge.from)+" → "+(names[edge.to]?.name?:edge.to),style=MaterialTheme.typography.bodyMedium)
        Note(edge.evidence)
    }
    if(related.size>36)Note("Showing 36 observed links.")
}

@Composable
private fun ArchitectMetrics(metrics:List<ArchitectMetric>,modules:ArchitectDiagram,access:ChatAccess){
    var aggregate by remember{mutableStateOf(false)}
    val moduleMetrics=remember(metrics,modules){
        val roots=modules.nodes.map{it.path.substringBeforeLast('/',"")}.sortedByDescending{it.length}
        metrics.groupBy{m->roots.firstOrNull{r->r.isEmpty()||m.path.startsWith(r+"/")}?:m.path.substringBefore('/')}
            .map{(root,group)->ArchitectMetric(root.ifBlank{"(root module)"},group.sumOf{it.lines},group.sumOf{it.decisions},group.sumOf{it.todos},group.sumOf{it.outgoing},group.sumOf{it.incoming})}
    }
    val shown=if(aggregate)moduleMetrics else metrics
    var tab by remember{mutableStateOf("Decision tokens")}
    val labels=listOf("Decision tokens","Source lines","TODO markers","Cross-file call candidates")
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f)){
            Text("${metrics.sumOf{it.decisions}}",style=MaterialTheme.typography.headlineMedium)
            Note("Decision tokens")
        }
        Column(Modifier.weight(1f)){
            Text("${metrics.sumOf{it.todos}}",style=MaterialTheme.typography.headlineMedium)
            Note("TODO/FIXME/HACK markers")
        }
    }
    Note("Bounded saved file metrics (up to 240). Decision-token count is not cyclomatic complexity; hotspots are evidence for manual review, not debt severity.")
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(!aggregate,{aggregate=false},{Text("Files")})
        FilterChip(aggregate,{aggregate=true},{Text("Module estimates")})
    }
    labels.forEach{label->FilterChip(tab==label,{tab=label},{Text(label)})}
    fun score(item:ArchitectMetric)=when(tab){"Source lines"->item.lines;"TODO markers"->item.todos;"Cross-file call candidates"->item.outgoing+item.incoming;else->item.decisions}
    val rank=shown.sortedByDescending(::score)
    val maximum=(rank.firstOrNull()?.let(::score)?:0).coerceAtLeast(1)
    rank.take(30).forEach{metric->
        val proportion=score(metric).toFloat()/maximum
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f)){
                Text(metric.path,style=MaterialTheme.typography.titleSmall)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Box(Modifier.weight(1f).height(12.dp).background(MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(3.dp))){
                        if(proportion>0)Box(Modifier.fillMaxWidth(proportion).fillMaxHeight().background(
                            if(proportion>=.75f)MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,RoundedCornerShape(3.dp)))
                    }
                    Text(score(metric).toString())
                }
                Note("${metric.lines} lines · ${metric.decisions} decision tokens · ${metric.todos} markers")
            }
            if(!aggregate)TextButton({access.jump?.invoke(metric.path,1)},enabled=access.jump!=null){Text("Open")}
        }
    }
}

@Composable
private fun Bench.advancedNavigationDesigner(){
    var path by remember{mutableStateOf("")}
    var source by remember{mutableStateOf<Pair<String,String>?>(null)}
    var graph by remember{mutableStateOf<ArchitectDiagram?>(null)}
    var from by remember{mutableStateOf("")};var to by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("action_go")}
    var change by remember{mutableStateOf<Revision?>(null)}
    SectionHeading("Edit an XML navigation action")
    Note("Add a local action between two existing supported destinations. Existing graph source is compared before application. This does not edit the app manifest or verify runtime navigation.")
    OutlinedTextField(path,{path=it.take(220);source=null;graph=null;change=null},label={Text("res/navigation/*.xml")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Load navigation XML",path.isNotBlank()){
        val selected=advancedAssetPath(path,setOf("xml"))
        require(Regex("""(?:[^/]+/)*res/navigation(?:-[^/]+)?/[a-z][a-z0-9_]*\.xml""").matches(selected))
        authorize(ChatTool.READ,"Read the selected Android navigation XML locally.")
        val base=withContext(Dispatchers.IO){requireNotNull(projectText(storage,selected))}
        graph=withContext(Dispatchers.Default){architectNavigation(selected,base)}
        source=selected to base;from="";to="";change=null
        "Loaded supported navigation elements."
    }
    graph?.let{g->
        Text("From destination")
        choices(g.nodes.filter{it.kind!="navigation"}.map{it.name},from){from=it;change=null}
        Text("To destination")
        choices(g.nodes.map{it.name},to){to=it;change=null}
        OutlinedTextField(name,{name=it.take(64);change=null},label={Text("New action resource ID")},enabled=idle,modifier=Modifier.fillMaxWidth())
        task("Preview new link",from.isNotBlank()&&to.isNotBlank()&&from!=to){
            val selected=requireNotNull(source)
            val updated=withContext(Dispatchers.Default){architectAddNavigationAction(selected.first,selected.second,from,to,name)}
            val revision=Revision(selected.first,selected.second,updated)
            exactDroidReviewDiff(revision)
            change=revision
            "Proposed $from → $to"
        }
    }
    change?.let{revision->
        SelectionContainer{Text(exactDroidReviewDiff(revision),style=MaterialTheme.typography.bodySmall)}
        task("Review and apply navigation link"){
            requireAssetArchitectEdit()
            require(change==revision&&withContext(Dispatchers.IO){projectText(storage,revision.path)==revision.before}){"Source changed"}
            check(gate.review("Apply navigation source edit?",exactDroidReviewDiff(revision),"Apply"))
            requireAssetArchitectEdit()
            checkpoint();applyBatch(listOf(revision),true)
            source=null;graph=null;change=null
            "Saved navigation action. Build and test before relying on it."
        }
    }
}

private const val ARCH_DECISION_SLOT="advanced-architect-decisions-v1"
@Composable
private fun Bench.advancedDecisionJournal(entries:Map<String,String>,update:(Map<String,String>)->Unit){
    var title by remember{mutableStateOf("")}
    var body by remember{mutableStateOf("")}
    Note("Private encrypted project journal. Store architecture decisions, rationale and tradeoffs. Never include credentials.")
    task("Load decision journal"){
        update(withContext(Dispatchers.IO){records.read(ARCH_DECISION_SLOT)})
        "Loaded saved architecture decisions"
    }
    entries.toSortedMap(compareByDescending<String>{it}).entries.take(50).forEach{(id,value)->
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
            Column(Modifier.fillMaxWidth().padding(10.dp)){
                Text(value.substringBefore('\n'),style=MaterialTheme.typography.titleSmall)
                SelectionContainer{Text(value.substringAfter('\n',""))}
                task("Remove this decision"){
                    requireAssetArchitectEdit()
                    check(gate.review("Remove architecture decision?",value.substringBefore('\n'),"Remove"))
                    requireAssetArchitectEdit()
                    val next=withContext(Dispatchers.IO){
                        val current=records.read(ARCH_DECISION_SLOT)
                        require(current[id]==value){"Journal changed; reload"}
                        (current-id).also{records.save(ARCH_DECISION_SLOT,it)}
                    }
                    update(next);"Removed saved decision"
                }
            }
        }
    }
    OutlinedTextField(title,{title=it.take(120)},label={Text("Decision title")},enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(body,{body=it.take(2000)},label={Text("Decision, rationale and alternatives")},enabled=idle,minLines=4,modifier=Modifier.fillMaxWidth())
    task("Save architecture decision",title.isNotBlank()&&body.isNotBlank()){
        requireAssetArchitectEdit()
        val value=title.trim().replace('\n',' ')+"\n"+body.trim()
        require(value==cleaned(value)){"Remove credentials before saving."}
        val id=System.currentTimeMillis().toString()+"-"+java.util.UUID.randomUUID()
        val next=withContext(Dispatchers.IO){
            val old=records.read(ARCH_DECISION_SLOT)
            require(old.size<50){"Journal limit reached; remove an old decision first."}
            (old+(id to value)).also{records.save(ARCH_DECISION_SLOT,it)}
        }
        update(next);title="";body=""
        "Saved private decision"
    }
}
