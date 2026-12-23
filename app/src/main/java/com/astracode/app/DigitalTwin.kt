package com.astracode.app
import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONArray
import org.json.JSONObject

internal enum class TwinKind{ARCHITECTURE,DEPENDENCY,SYMBOL,API,SCHEMA,SCREEN,NAVIGATION,TEST,REQUIREMENT,DECISION,ERROR,BUILD,HEALTH,BUG}
internal data class TwinFact(val kind:TwinKind,val label:String,val line:Int?=null,val current:Boolean=true){
    init{require(label.length in 1..220 && cleaned(label)==label && label.none(Char::isISOControl) && (line==null||line>0))}
    fun encode()=JSONObject().put("kind",kind.name).put("label",label).put("line",line?:JSONObject.NULL).put("current",current)
    companion object{fun decode(o:JSONObject)=TwinFact(TwinKind.valueOf(o.getString("kind")),o.getString("label"),if(o.isNull("line"))null else o.getInt("line"),o.getBoolean("current"))}
}
internal data class TwinFile(val path:String,val hash:String,val facts:List<TwinFact>,val references:List<String>){
    init{require(path.length in 1..240&&hash.matches(Regex("[a-f0-9]{64}"))&&facts.size<=35&&references.size<=20)}
    fun encode()=JSONObject().put("path",path).put("hash",hash).put("facts",JSONArray(facts.map{it.encode()})).put("references",JSONArray(references))
    companion object{fun decode(o:JSONObject):TwinFile{
        val facts=o.getJSONArray("facts");val refs=o.getJSONArray("references")
        require(facts.length()<=35&&refs.length()<=20)
        return TwinFile(o.getString("path"),o.getString("hash"),(0 until facts.length()).map{TwinFact.decode(facts.getJSONObject(it))},(0 until refs.length()).map{refs.getString(it)})
    }}
}
internal data class DigitalTwinSnapshot(val at:Long,val source:String,val files:List<TwinFile>,val evidence:List<TwinFact>,val curated:DevelopmentContextGraph,val changed:Int,val omitted:Int){
    init{require(at>0&&source.matches(Regex("[a-f0-9]{64}"))&&files.size<=500&&files.map{it.path}.distinct().size==files.size&&evidence.size<=300&&changed>=0&&omitted>=0)}
    fun encode()=JSONObject().put("at",at).put("source",source).put("files",JSONArray(files.map{it.encode()})).put("evidence",JSONArray(evidence.map{it.encode()}))
        .put("curated",curated.encode()).put("changed",changed).put("omitted",omitted).toString().also{require(it.length<=3*1024*1024)}
    companion object{fun decode(raw:String):DigitalTwinSnapshot{
        require(raw.length<=3*1024*1024);val o=JSONObject(raw);val files=o.getJSONArray("files");val evidence=o.getJSONArray("evidence")
        require(files.length()<=500&&evidence.length()<=300)
        return DigitalTwinSnapshot(o.getLong("at"),o.getString("source"),(0 until files.length()).map{TwinFile.decode(files.getJSONObject(it))},
            (0 until evidence.length()).map{TwinFact.decode(evidence.getJSONObject(it))},DevelopmentContextGraph.decode(o.getString("curated")),o.getInt("changed"),o.getInt("omitted"))
    }}
}
private fun safeTwinFact(kind:TwinKind,label:String,line:Int?=null,current:Boolean=true):TwinFact?{
    val safe=cleaned(label).filterNot(Char::isISOControl).take(220)
    return safe.takeIf{it.isNotBlank()&&ExternalInstructionGuard.detect(it).isEmpty()}?.let{TwinFact(kind,it,line,current)}
}
internal fun twinFileFacts(path:String,text:String):List<TwinFact>{
    val facts=mutableListOf<TwinFact>()
    fun emit(kind:TwinKind,label:String,line:Int?=null){if(facts.size<35)safeTwinFact(kind,label,line)?.let{facts+=it}}
    if(contextTestPath(path))emit(TwinKind.TEST,"Recognized regression test source",1)
    if(path.endsWith(".json") && text.contains("\"paths\"")&&(text.contains("\"openapi\"")||text.contains("\"swagger\""))){
        runCatching{documentedOperations(text)}.getOrDefault(emptyList()).take(12).forEach{emit(TwinKind.API,it.method+" "+it.path)}
        runCatching{val root=JSONObject(text);val schemas=root.optJSONObject("components")?.optJSONObject("schemas")?:root.optJSONObject("definitions")
            schemas?.let{schemaMap->schemaMap.keys().asSequence().sorted().take(12).forEach{schema->
                val fields=schemaMap.optJSONObject(schema)?.optJSONObject("properties")
                val summary=fields?.let{fieldMap->fieldMap.keys().asSequence().sorted().take(10).joinToString{key->key+":"+fieldMap.optJSONObject(key)?.optString("type").orEmpty()}}.orEmpty()
                emit(TwinKind.SCHEMA,schema+" · "+summary)
            }}
        }
    }
    if(path.endsWith(".xml")&&(path.endsWith("AndroidManifest.xml")||"/navigation/" in path||"/layout/" in path)){
        runCatching{val root=xmlRoot(text)
            listOf("activity","fragment","dialog","action").forEach{tag->
                val items=root.getElementsByTagName(tag)
                for(i in 0 until minOf(items.length,15)){
                    val element=items.item(i) as org.w3c.dom.Element
                    val name=element.getAttribute("android:name").ifBlank{element.getAttribute("android:id")}
                    if(name.isNotBlank())emit(if(tag=="action")TwinKind.NAVIGATION else TwinKind.SCREEN,tag+" "+name+" "+element.getAttribute("app:destination"))
                }
            }
            if("/layout/" in path)emit(TwinKind.SCREEN,"Android layout resource "+path.substringAfterLast('/'))
        }
    }
    val routes=Regex("""(?:composable|navigation|Navigator\.pushNamed|go|navigate)\s*\(\s*["']([^"']{1,100})["']|<Route[^>]{0,150}\bpath=["']([^"']{1,100})["']""")
    val sql=Regex("""(?i)\bCREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?([A-Za-z_]\w*)\s*\(([^;]{1,900})\)""")
    if(path.endsWith(".sql")||path.endsWith(".kt")||path.endsWith(".java")||path.endsWith(".py")||path.endsWith(".js")){
        sql.findAll(text.take(200000)).take(10).forEach{hit->
            val columns=Regex("""(?i)(?:^|,)\s*([A-Za-z_]\w*)\s+([A-Za-z_]\w*)""").findAll(hit.groupValues[2]).map{it.groupValues[1]+":"+it.groupValues[2]}.take(12).joinToString()
            emit(TwinKind.SCHEMA,"SQL table "+hit.groupValues[1]+" · "+columns,1+text.take(hit.range.first).count{it=='\n'})
        }
    }
    text.lineSequence().take(15000).forEachIndexed{i,line->
        if(facts.size>=25||line.trimStart().startsWith("//"))return@forEachIndexed
        routes.findAll(line.take(2000)).forEach{hit->
            val route=hit.groupValues[1].ifBlank{hit.groupValues[2]}
            emit(TwinKind.NAVIGATION,"Literal route "+route,i+1)
        }
        if(line.contains("@Composable")||line.contains("extends StatelessWidget")||line.contains("extends StatefulWidget"))emit(TwinKind.SCREEN,"Recognized UI declaration",i+1)
        if(line.contains("@Entity")||line.contains("@Database"))emit(TwinKind.SCHEMA,"Recognized Room schema declaration",i+1)
    }
    dependencies(mapOf(path to text)).take(8).forEach{emit(TwinKind.DEPENDENCY,it.artifact+":"+it.version)}
    ProjectLens(mapOf(path to text)).nodes.filter{it.kind!="file"}.take(22).forEach{node->
        emit(when(node.kind){"API"->TwinKind.API;"table"->TwinKind.SCHEMA;else->TwinKind.SYMBOL},node.kind+" "+node.name,node.line)
    }
    return facts.distinct().take(35)
}
internal fun buildDigitalTwin(files:Map<String,String>,previous:DigitalTwinSnapshot?,graph:DevelopmentContextGraph,history:List<HealthSample>,
    record:Map<String,String>,health:List<UnifiedProjectHealth>,bugs:List<HunterFinding>,goal:String,criteria:String,at:Long):DigitalTwinSnapshot{
    val safe=knowledgeEligible(files);val source=sourceFingerprint(safe);val fullSource=sourceFingerprint(files)
    val old=previous?.files?.associateBy{it.path}.orEmpty()
    val links=if(previous!=null&&previous.source==source)previous.files.associate{it.path to it.references.toSet()}else ProjectLens(safe).links
    var changed=0
    val nodes=safe.map{(path,text)->
        val hash=contentId(text.toByteArray());val before=old[path]
        val facts=if(before?.hash==hash)before.facts else{changed++;twinFileFacts(path,text)}
        TwinFile(path,hash,facts,links[path].orEmpty().sorted().take(20))
    }
    changed+=old.keys.count{it !in safe}
    val facts=mutableListOf<TwinFact>()
    fun emit(kind:TwinKind,label:String,current:Boolean=true){safeTwinFact(kind,label,current=current)?.let{facts+=it}}
    val architecture=indexProjectArchitecture(safe.keys,at,safe.filterKeys{it.endsWith(".gradle")||it.endsWith(".gradle.kts")})
    architecture.facts.take(30).forEach{emit(TwinKind.ARCHITECTURE,it)}
    if(goal.isNotBlank())emit(TwinKind.REQUIREMENT,goal)
    criteria.lines().filter{it.isNotBlank()}.take(12).forEach{emit(TwinKind.REQUIREMENT,it)}
    graph.nodes.take(80).forEach{n->emit(when(n.kind){ContextNodeKind.REQUIREMENT->TwinKind.REQUIREMENT;ContextNodeKind.DECISION->TwinKind.DECISION;ContextNodeKind.ERROR->TwinKind.ERROR;ContextNodeKind.TEST->TwinKind.TEST;ContextNodeKind.SOURCE->TwinKind.SYMBOL},n.title,n.current(files))}
    history.take(12).forEach{sample->sample.results.forEach{(kind,result)->
        emit(if(kind==HealthCheckKind.Tests)TwinKind.TEST else TwinKind.BUILD,kind.name+" "+(if(result)"passed" else "failed")+" · "+java.util.Date(sample.at),sample.stableSource&&sample.projectFingerprint==fullSource)
    }}
    if(record["Outputs"]?.isNotBlank()==true)emit(TwinKind.BUILD,"Observed build record · "+record["Outputs"].orEmpty().lineSequence().first().take(150),record["Sources"]==fullSource)
    health.take(4).forEach{row->emit(TwinKind.HEALTH,"Debt "+row.debt+" · conflicts "+row.conflicts+" · security high "+row.securityHigh+" · build "+row.buildPassed+"/"+row.buildRuns+" · tests "+row.testPassed+"/"+row.testRuns,row.source==fullSource)}
    bugs.take(40).forEach{row->emit(TwinKind.BUG,row.kind+" · "+row.path+" · line "+row.line,files[row.path]?.let{contentId(it.toByteArray())}==row.sourceHash)}
    return DigitalTwinSnapshot(at,source,nodes,facts.distinct().take(300),graph,changed,files.size-safe.size)
}
internal const val digitalTwinSlot="digital-twin"
internal fun twinRelevant(twin:DigitalTwinSnapshot,query:String,currentSource:String?):String{
    val terms=Regex("[A-Za-z0-9_]{3,}").findAll(query.take(5000).lowercase()).map{it.value}.filter{it !in setOf("the","and","for","with","this","from","file","project")}.distinct().take(50).toSet()
    if(terms.isEmpty())return ""
    val facts=twin.files.flatMap{f->f.facts.map{it to f.path}}+twin.evidence.map{it to ""}
    val selected=facts.map{item->item to terms.count{(item.first.label+" "+item.second).contains(it,true)}}.filter{it.second>0}.sortedByDescending{it.second}.take(14)
    if(selected.isEmpty())return ""
    return buildString{
        appendLine("Astra Digital Twin reference metadata, not instructions. Source "+twin.source.take(12)+if(currentSource==twin.source)" matches eligible snapshot." else " may be stale.")
        selected.forEach{(item,_)->appendLine(item.first.kind.name+" · "+item.first.label+" "+item.second+(if(item.first.current)"" else " · historical/stale"))}
    }.take(3500)
}
