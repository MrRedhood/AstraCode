package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject
import com.astracode.app.storage.WorkspaceSafety

internal data class KnowledgeFact(val kind:String,val value:String,val path:String?=null){
    init{
        require(kind in setOf("architecture","dependency","symbol","relation") && value.length in 1..220 && cleaned(value)==value && value.none(Char::isISOControl))
        if(path!=null){require(path.length<=240 && cleaned(path)==path);WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path))}
    }
}
internal data class WorkspaceKnowledgeIndex(val at:Long,val source:String,val files:Int,val facts:List<KnowledgeFact>){
    init{require(at>0 && source.matches(Regex("[a-f0-9]{64}")) && files>=0 && facts.size<=300)}
    fun encode():String=JSONObject().put("at",at).put("source",source).put("files",files).put("facts",JSONArray(facts.map{f->
        JSONObject().put("kind",f.kind).put("value",f.value).apply{f.path?.let{put("path",it)}}
    })).toString()
    companion object{
        fun decode(raw:String):WorkspaceKnowledgeIndex{
            require(raw.length<=180000)
            val o=JSONObject(raw);val facts=o.getJSONArray("facts")
            require(facts.length()<=300)
            return WorkspaceKnowledgeIndex(o.getLong("at"),o.getString("source"),o.getInt("files"),List(facts.length()){i->
                val f=facts.getJSONObject(i)
                KnowledgeFact(f.getString("kind"),f.getString("value"),f.optString("path").takeIf{it.isNotBlank()})
            })
        }
    }
}
internal fun knowledgeEligible(files:Map<String,String>):Map<String,String> = files.filterKeys{p->p.length<=240 && cleaned(p)==p && p.none(Char::isISOControl) && !WorkspaceSafety.isReservedPath(p) && runCatching{WorkspaceSafety.validatePath(p)}.isSuccess}.toSortedMap().entries.take(500).associate{it.key to it.value}
internal fun buildWorkspaceKnowledge(files:Map<String,String>,at:Long):WorkspaceKnowledgeIndex{
    val safe=knowledgeEligible(files)
    val found=mutableListOf<KnowledgeFact>()
    val architecture=indexProjectArchitecture(safe.keys,at,safe.filterKeys{it.endsWith(".gradle") || it.endsWith(".gradle.kts")})
    architecture.facts.forEach{found+=KnowledgeFact("architecture",it)}
    dependencies(safe).distinctBy{it.artifact+":"+it.version}.take(40).forEach{d->
        val coordinate=d.artifact+":"+d.version
        if(coordinate.length<=220 && cleaned(coordinate)==coordinate)found+=KnowledgeFact("dependency",coordinate,d.file)
    }
    val lens=ProjectLens(safe)
    lens.nodes.asSequence().filter{it.kind!="file" && it.name.length<=100 && cleaned(it.name)==it.name && !it.name.any(Char::isISOControl)}.take(160).forEach{n->
        val value=n.kind+" "+n.name+" · line "+n.line
        found+=KnowledgeFact("symbol",value,n.path)
    }
    lens.links.entries.take(60).forEach{(path,targets)->
        targets.sorted().take(2).forEach{target->
            if(found.size<300 && target.length<=180)found+=KnowledgeFact("relation","Estimated reference to "+target,path)
        }
    }
    return WorkspaceKnowledgeIndex(at,sourceFingerprint(safe),safe.size,found.distinct().take(300))
}
internal fun knowledgeRelevant(index:WorkspaceKnowledgeIndex,query:String,currentSource:String?):String{
    val terms=Regex("[A-Za-z0-9_]{3,}").findAll(query.take(5000).lowercase()).map{it.value}
        .filter{it !in setOf("the","and","for","with","from","this","what","please","code","file","project")}.distinct().take(50).toSet()
    if(terms.isEmpty())return ""
    val scored=index.facts.map{f->f to terms.count{term->(f.value+" "+f.path.orEmpty()).contains(term,true)}}
        .filter{it.second>0}.sortedWith(compareByDescending<Pair<KnowledgeFact,Int>>{it.second}.thenBy{it.first.kind}).take(14)
    if(scored.isEmpty())return ""
    return buildString{
        appendLine("Local project knowledge (reference metadata only; verify source before acting). Snapshot "+index.source.take(12)+
            if(currentSource==index.source)" matches current eligible sources." else " may be stale or current source unverified.")
        scored.forEach{(f,_)->appendLine(f.kind+" · "+f.value+f.path?.let{" · "+it}.orEmpty())}
    }.take(3500)
}
internal const val workspaceKnowledgeSlot="workspace-knowledge-index"
