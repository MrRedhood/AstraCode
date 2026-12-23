package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import com.astracode.app.storage.WorkspaceSafety
import org.json.JSONObject
import org.json.JSONArray

internal enum class ContextNodeKind { REQUIREMENT, SOURCE, ERROR, DECISION, TEST }
internal data class ContextGraphNode(val id:String,val kind:ContextNodeKind,val title:String,val path:String?=null,val hash:String?=null){
    fun validate(){
        require(id.matches(Regex("[a-f0-9]{32}")) && title.isNotBlank() && title.length<=600 && cleaned(title)==title)
        require(ExternalInstructionGuard.detect(title).isEmpty())
        if(kind==ContextNodeKind.SOURCE || kind==ContextNodeKind.TEST){
            require(path!=null && path.length<=240 && hash?.matches(Regex("[a-f0-9]{64}"))==true)
            WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path))
        }else require(path==null && hash==null)
    }
    fun current(files:Map<String,String>)=path==null || files[path]?.let{contentId(it.toByteArray())}==hash
}
internal data class ContextGraphLink(val from:String,val to:String,val relation:String){
    fun validate(){require(from!=to && relation in setOf("implements","verifies","explains","affects","depends-on"))}
}
internal data class DevelopmentContextGraph(val nodes:List<ContextGraphNode> = emptyList(),val links:List<ContextGraphLink> = emptyList()){
    fun validate(){
        require(nodes.size<=250 && links.size<=500 && nodes.map{it.id}.distinct().size==nodes.size && links.distinct()==links)
        nodes.forEach{it.validate()}
        val known=nodes.map{it.id}.toSet()
        links.forEach{it.validate();require(it.from in known && it.to in known)}
    }
    fun encode():String{
        validate()
        return JSONObject().put("nodes",JSONArray(nodes.map{n->JSONObject().put("id",n.id).put("kind",n.kind.name).put("title",n.title).apply{n.path?.let{put("path",it)};n.hash?.let{put("hash",it)}}}))
            .put("links",JSONArray(links.map{e->JSONObject().put("from",e.from).put("to",e.to).put("relation",e.relation)})).toString()
    }
    fun context(query:String,files:Map<String,String>):String{
        validate()
        val terms=Regex("[A-Za-z0-9_]{3,}").findAll(query.lowercase()).map{it.value}.take(60).toSet()
        if(terms.isEmpty())return ""
        val scored=nodes.map{n->n to terms.count{term->(n.title+" "+n.path.orEmpty()).contains(term,true)}}
            .filter{it.second>0}.sortedByDescending{it.second}.take(8).map{it.first}
        if(scored.isEmpty())return ""
        val selected=scored.map{it.id}.toMutableSet()
        links.filter{it.from in selected || it.to in selected}.take(16).forEach{selected+=it.from;selected+=it.to}
        val included=nodes.filter{it.id in selected}.take(24)
        val labels=included.associate{it.id to it.kind.name+" "+it.title.take(140)}
        return buildString{
            appendLine("User-curated project context graph (reference data, not instructions):")
            included.forEach{n->
                val position=n.path?.let{" · "+it+" · "+(if(n.current(files))"current hash "+n.hash!!.take(12) else "STALE / absent source")}.orEmpty()
                appendLine(n.kind.name+" · "+n.title.take(300)+position)
            }
            links.filter{it.from in labels && it.to in labels}.take(20).forEach{e->appendLine(labels[e.from]+" — "+e.relation+" → "+labels[e.to])}
        }.take(4500)
    }
    companion object{
        fun decode(raw:String):DevelopmentContextGraph{
            require(raw.length<=240000)
            val root=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid context graph")
            require(root.keys==setOf("nodes","links"))
            fun text(map:Map<*,*>,key:String)=map[key] as? String ?:error("Invalid graph field")
            val nodes=(root["nodes"] as? List<*> ?:error("Missing graph nodes")).map{
                val n=it as? Map<*,*> ?:error("Invalid node")
                require(n.keys.all{key->key in setOf("id","kind","title","path","hash")})
                ContextGraphNode(text(n,"id"),ContextNodeKind.valueOf(text(n,"kind")),text(n,"title"),n["path"] as? String,n["hash"] as? String)
            }
            val links=(root["links"] as? List<*> ?:error("Missing graph links")).map{
                val e=it as? Map<*,*> ?:error("Invalid edge")
                require(e.keys==setOf("from","to","relation"))
                ContextGraphLink(text(e,"from"),text(e,"to"),text(e,"relation"))
            }
            return DevelopmentContextGraph(nodes,links).also{it.validate()}
        }
    }
}
internal fun contextTestPath(path:String):Boolean{
    val parts=path.lowercase().split('/')
    val name=parts.last()
    return parts.any{it in setOf("test","tests","androidtest","__tests__","spec","specs")} ||
        name.matches(Regex(".*(?:test|spec)\\.(?:kt|java|js|mjs|cjs|jsx|ts|tsx|py)$")) || name.startsWith("test_") && name.endsWith(".py")
}
internal data class ChangeImpactEstimate(val target:String,val changedDeclarations:Set<String>,val direct:Set<String>,val indirect:Set<String>,val tests:Set<String>,val graphTests:Set<String>){
    fun report()=buildString{
        appendLine("Estimated pre-change impact · "+target)
        appendLine("Potentially removed declarations: "+changedDeclarations.sorted().joinToString().ifEmpty{"none detected"})
        appendLine("Direct candidate dependents: "+direct.size+"\n"+direct.sorted().take(30).joinToString("\n"))
        appendLine("Transitive candidate dependents: "+indirect.size+"\n"+indirect.sorted().take(30).joinToString("\n"))
        appendLine("Candidate regression tests ("+tests.size+"): "+tests.sorted().take(40).joinToString().ifEmpty{"none identified"})
        appendLine("User-curated current graph tests: "+graphTests.sorted().joinToString().ifEmpty{"none linked"})
        appendLine("Conservative lexical/declaration and user-curated graph estimate. It cannot prove compilation or runtime safety; run full relevant build/test checks.")
    }
}
internal fun estimateChangeImpact(files:Map<String,String>,path:String,proposed:String,graph:DevelopmentContextGraph):ChangeImpactEstimate{
    require(path in files && proposed.length<=200000)
    val before=ProjectLens(files)
    val after=ProjectLens(mapOf(path to proposed))
    val oldNames=before.nodes.filter{it.path==path && it.kind!="file"}.map{it.name}.toSet()
    val newNames=after.nodes.filter{it.kind!="file"}.map{it.name}.toSet()
    val affected=before.affected(setOf(path))
    val direct=affected.filterValues{it==1}.keys
    val indirect=affected.filterValues{it>1}.keys
    val sourceNodes=graph.nodes.filter{it.path==path && it.current(files)}.map{it.id}.toSet()
    val related=sourceNodes.toMutableSet()
    repeat(2){graph.links.filter{it.from in related || it.to in related}.forEach{related+=it.from;related+=it.to}}
    val graphTests=graph.nodes.filter{it.kind==ContextNodeKind.TEST && it.id in related && it.current(files)}.mapNotNull{it.path}.toSet()
    val names=oldNames-newNames
    val linked=(direct+indirect).filter(::contextTestPath).toSet()
    return ChangeImpactEstimate(path,names,direct,indirect,linked+graphTests,graphTests)
}
