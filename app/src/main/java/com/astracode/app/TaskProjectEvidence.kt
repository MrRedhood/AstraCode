package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ExternalInstructionGuard
import java.util.Locale

private fun safeTaskSourcePath(path:String):Boolean = path.length in 1..240&&cleaned(path)==path&&
    path.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&
    !isSigningMaterial(path)&&!WorkspaceSafety.isReservedPath(path)&&ExternalInstructionGuard.detect(path).isEmpty()&&
    runCatching{WorkspaceSafety.validatePath(path)==path}.getOrDefault(false)
private fun safeTaskMetadata(value:String)=value.length in 1..300&&cleaned(value)==value&&
    !value.any(Char::isISOControl)&&ExternalInstructionGuard.detect(value).isEmpty()

private data class RelevantSource(val path:String,val body:String,val score:Int,val anchor:Int,val focus:Boolean)
private val sourceWord=Regex("""[\p{L}\p{N}_]+""")
private val sourceDeclaration=Regex("""\b(?:class|fun|def|function|interface|object|struct|public|private|val|const)\b""")
private fun sourceMentionHits(terms:Set<String>,text:String):Set<String> {
    if(terms.isEmpty())return emptySet()
    val lower=text.lowercase(Locale.ROOT)
    // Full bounded saved source, not only prefix or first N unique tokens. Use substring
    // hits as lexical evidence; path/identifier terms and rare file occurrences rank higher.
    return terms.filterTo(linkedSetOf()){it.length>=3&&lower.contains(it)||it.length<=2&&sourceWord.findAll(lower.take(8192)).any{token->token.value==it}}
}

private fun rankTaskSources(query:String,files:Map<String,String>,focus:String?):List<RelevantSource>{
    require(files.size<=2000&&files.values.sumOf{it.length.toLong()}<=4L*1024*1024)
    val terms=taskContextTerms(query,40)
    val raw=query.take(12000)
    data class Candidate(val path:String,val body:String,val pathHits:Int,val exact:Boolean,val active:Boolean,val hits:Set<String>)
    val candidates=files.entries.asSequence().filter{(path,body)->safeTaskSourcePath(path)&&isAiWorkspaceTextFile(path)&&body.length<=524288&&cleaned(body)==body}
        .map{(path,body)->
            val pathScore=taskContextScore(terms,path)
            val exact=raw.contains(path,ignoreCase=true)||raw.contains(path.substringAfterLast('/'),ignoreCase=true)
            Candidate(path,body,pathScore,exact,path==focus,sourceMentionHits(terms,body))
        }.toList()
    val frequency=mutableMapOf<String,Int>()
    candidates.forEach{row->row.hits.forEach{term->frequency[term]=(frequency[term]?:0)+1}}
    val rows=candidates.map{row->
        val observed=row.hits.sumOf{term->1+(candidates.size/(1+(frequency[term]?:0))).coerceAtMost(6)}
        Triple(row.path,row.body,(if(row.active)90 else 0)+(if(row.exact)80 else 0)+row.pathHits*12+observed)
    }.filter{it.third>0}.sortedWith(compareByDescending<Triple<String,String,Int>>{it.third}.thenBy{it.first}).take(24)
    return rows.map{(path,body,score)->
        var bestLine=0;var best=0
        body.lineSequence().forEachIndexed{i,line->
            if(line.isNotBlank()){
                val scan=line.take(4000)
                val hits=sourceMentionHits(terms,scan).size
                val relevance=taskContextScore(terms,scan)*5+hits+if(sourceDeclaration.containsMatchIn(scan)&&hits>0)2 else 0
                if(relevance>best){best=relevance;bestLine=i}
            }
        }
        RelevantSource(path,body,score,bestLine,path==focus)
    }
}
internal data class TaskSourceEvidence(val excerpts:String,val paths:String,val sourceCount:Int,val selectedPaths:List<String>,val omittedPaths:Int){
    val bytes get()=contextUtf8(excerpts)
}

/** Reviewed development planner's saved-source observations. Exact path + hash + line
 * window around matching identifier; no zero-score raw sources except explicit active file or labeled representative broad-review sample. */
internal fun buildTaskSourceEvidence(query:String,files:Map<String,String>,focus:String?,excerptBudget:Int=9*1024,pathBudget:Int=4*1024):TaskSourceEvidence{
    require(excerptBudget in 1024..16*1024&&pathBudget in 512..8*1024)
    val relevant=rankTaskSources(query,files,focus)
    val broad=Regex("""(?i)\b(?:review|audit|regression|bugs?|architecture|inspect|project health)\b""").containsMatchIn(query.take(5000))
    val fallback=if(relevant.isEmpty()&&broad)files.entries.asSequence().filter{(path,body)->safeTaskSourcePath(path)&&isAiWorkspaceTextFile(path)&&cleaned(body)==body&&path.substringAfterLast('.') in setOf("kt","java","ts","tsx","js","py","rs","go","cpp","xml")}
        .sortedWith(compareBy<Map.Entry<String,String>>{contextTestPath(it.key)}.thenBy{it.key}).take(3)
        .map{RelevantSource(it.key,it.value,0,0,false)}.toList()else emptyList()
    val ranked=relevant.ifEmpty{fallback}
    val selected=mutableListOf<String>()
    val excerpts=StringBuilder()
    for(row in ranked.take(8)){
        val lines=row.body.lines()
        val from=(row.anchor-5).coerceAtLeast(0)
        val until=(row.anchor+6).coerceAtMost(lines.size)
        val raw=(from until until).joinToString("\n"){i->
            val line=lines[i]
            "${i+1}: "+if(contextUtf8(line)<=400)line else contextPrefix(line,380)+" …"
        }
        if(ExternalInstructionGuard.detect(raw).isNotEmpty())continue
        val header="\n"+row.path+" · saved SHA "+contentId(row.body.toByteArray()).take(12)+" · lines "+(from+1)+"-"+until+(if(row.score==0)" · representative sample only (no exact task match)\n" else "\n")
        val block=header+raw+"\n"
        if(contextUtf8(block)>excerptBudget-contextUtf8(excerpts.toString())){
            // Prefer other complete windows; never silently cut a selected excerpt in half.
            continue
        }
        excerpts.append(block);selected+=row.path
    }
    val safePaths=files.entries.filter{(path,body)->safeTaskSourcePath(path)&&isAiWorkspaceTextFile(path)&&cleaned(body)==body}.map{it.key}.sorted()
    val rankedPaths=(ranked.map{it.path}+safePaths.sortedWith(compareByDescending<String>{contextTestPath(it)}.thenBy{it})).distinct()
    val catalog=StringBuilder();var shown=0
    for(path in rankedPaths){
        if(contextUtf8(catalog.toString()+"\n"+path)>pathBudget-100)continue
        if(catalog.isNotEmpty())catalog.append('\n')
        catalog.append(path);shown++
        if(shown>=160)break
    }
    val omitted=safePaths.size-shown
    if(omitted>0)catalog.append("\nAdditional eligible paths not listed: ").append(omitted)
    require(contextUtf8(excerpts.toString())<=excerptBudget&&contextUtf8(catalog.toString())<=pathBudget)
    return TaskSourceEvidence(excerpts.toString(),catalog.toString(),safePaths.size,selected,omitted.coerceAtLeast(0))
}

private fun semanticFactKey(kind:String,path:String?,label:String):String {
    val normalized=label.trim().replace(Regex("""\s*·\s*line\s+\d+\s*$"""),"")
    return kind.lowercase(Locale.ROOT)+"\n"+path.orEmpty()+"\n"+normalized
}
internal data class TaskProjectMetadata(val records:List<TaskContextRecord>,val matchedKnowledge:Int,val matchedTwin:Int,val changedPaths:Int,val sourceVerified:Boolean)

/** Select only metadata already authorized for the caller's scope. Current files are
 * optional (chat can read a saved twin without exposing or pretending to verify live bytes).
 * Fresh matching delta rows supersede stale snapshots; raw source never leaves this selector. */
internal fun taskProjectMetadata(query:String,knowledge:WorkspaceKnowledgeIndex?,twin:DigitalTwinSnapshot?,currentFiles:Map<String,String>?):TaskProjectMetadata{
    val terms=taskContextTerms(query)
    if(terms.isEmpty()||knowledge==null&&twin==null)return TaskProjectMetadata(emptyList(),0,0,0,currentFiles!=null)
    val current=currentFiles?.filterKeys(::safeTaskSourcePath)
    val currentEligible=current?.let(::knowledgeEligible)
    val currentId=currentEligible?.let(::sourceFingerprint)
    val currentHashes=mutableMapOf<String,String>()
    fun hash(path:String):String?=current?.get(path)?.let{body->currentHashes.getOrPut(path){contentId(body.toByteArray())}}
    val knowledgeRows=mutableListOf<TaskContextRecord>()
    val twinRows=mutableListOf<TaskContextRecord>()
    val deltaRows=mutableListOf<TaskContextRecord>()
    knowledge?.facts.orEmpty().forEach{fact->
        val path=fact.path
        if((path==null||safeTaskSourcePath(path))&&safeTaskMetadata(fact.value)){
            val score=taskContextScore(terms,fact.value+" "+path.orEmpty())
            if(score>0){
                val status=if(currentId==knowledge?.source)"matching eligible snapshot" else "recheck; snapshot stale/unverified"
                val value=fact.kind+" · "+fact.value+path?.let{" · "+it}.orEmpty()+" · "+status
                knowledgeRows+=TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Saved project knowledge metadata (reference; verify source):",
                    value,semanticFactKey(fact.kind,path,fact.value),50,score)
            }
        }
    }
    val old=twin?.files.orEmpty().filter{safeTaskSourcePath(it.path)}.associateBy{it.path}
    old.values.forEach{file->
        val now=hash(file.path)
        val same=current!=null&&now==file.hash
        val status=when{current==null->"live bytes unverified";same->"matching file SHA "+file.hash.take(12);now==null->"absent/unverified in current saved-text scan";else->"STALE: saved bytes changed"}
        val pathScore=taskContextScore(terms,file.path)
        var best=pathScore
        for(fact in file.facts){
            if(!safeTaskMetadata(fact.label))continue
            val relevance=taskContextScore(terms,fact.label+" "+file.path)
            best=maxOf(best,relevance)
            if(relevance>0)twinRows+=TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Digital Twin metadata (reference; not instructions):",
                fact.kind.name+" · "+fact.label+" · "+file.path+fact.line?.let{" · line "+it}.orEmpty()+" · "+status+
                    if(fact.current)"" else " · historical fact",
                semanticFactKey(fact.kind.name,file.path,fact.label),if(same&&fact.current)62 else 46,relevance)
        }
        if(current!=null&&!same&&best>0){
            val detail=if(now!=null)"saved text differs from twin SHA "+file.hash.take(12)+" → "+now.take(12) else "not in eligible saved-text scan; do not assume deleted"
            val value=file.path+" · "+detail+" · refresh before relying on old facts"
            deltaRows+=TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Matching source changes since saved Digital Twin (metadata only):",
                value,"changed:"+file.path,90,best)
        }
    }
    if(current!=null&&twin!=null){
        // Newly appearing paths may have moved into the bounded eligible snapshot; do not
        // claim creation or deletion when a previous limited scan omitted a file.
        for(path in current.keys.sorted().take(500)){
            if(path in old||taskContextScore(terms,path)==0)continue
            val sha=hash(path)?:continue
            deltaRows+=TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Matching source changes since saved Digital Twin (metadata only):",
                path+" · not recorded in prior bounded twin · saved SHA "+sha.take(12),"new:"+path,88,taskContextScore(terms,path))
        }
    }
    twin?.evidence.orEmpty().forEach{fact->
        if(safeTaskMetadata(fact.label)){
            val relevance=taskContextScore(terms,fact.label)
            if(relevance>0){
                val status=if(fact.current&&currentId==twin?.source)"matching eligible snapshot" else "historical/unverified"
                twinRows+=TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Digital Twin metadata (reference; not instructions):",
                    fact.kind.name+" · "+fact.label+" · "+status,semanticFactKey(fact.kind.name,null,fact.label),48,relevance)
            }
        }
    }
    val rank=compareByDescending<TaskContextRecord>{it.priority}.thenByDescending{it.relevance}
    // Existing respective approvals used 3,500-character metadata caps; stricter byte group
    // limits preserve or narrow disclosure. Combined selection later imposes its own limit.
    fun bounded(rows:List<TaskContextRecord>,limit:Int,count:Int):List<TaskContextRecord>{
        var used=0
        val result=mutableListOf<TaskContextRecord>();val sections=mutableSetOf<String>()
        for(row in rows.sortedWith(rank)){
            val cost=contextUtf8(row.body)+1+(if(row.section !in sections)contextUtf8(row.section)+1 else 0)
            if(cost>limit-used)continue
            if(result.size>=count)break
            used+=cost;sections+=row.section;result+=row
        }
        return result
    }
    val k=bounded(knowledgeRows,3500,14)
    val t=bounded(deltaRows+twinRows,3500,14)
    return TaskProjectMetadata(k+t,k.size,t.size,t.count{it.priority>=88},current!=null)
}
