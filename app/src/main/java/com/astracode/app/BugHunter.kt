package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import org.json.JSONArray
import org.json.JSONObject
import com.astracode.app.storage.WorkspaceSafety

internal data class HunterFinding(val id:String,val kind:String,val path:String,val line:Int,val sourceHash:String,val note:String){
    init{
        require(id.matches(Regex("[a-f0-9]{64}")) && sourceHash.matches(Regex("[a-f0-9]{64}")) && path.length<=240 && line>0)
        require(kind.length in 1..100 && note.length in 1..500 && cleaned(note)==note)
        WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path))
    }
}
internal fun huntProjectIssues(files:Map<String,String>):List<HunterFinding>{
    val issues=mutableListOf<HunterFinding>()
    fun add(kind:String,path:String,line:Int,note:String){
        val source=files[path] ?:return
        if(path.length>240 || WorkspaceSafety.isReservedPath(path) || cleaned(path)!=path)return
        val hash=contentId(source.toByteArray())
        val id=contentId("$kind\u0000$path\u0000$line\u0000$hash".toByteArray())
        issues+=HunterFinding(id,kind,path,line,hash,note.take(500))
    }
    scanStaticSecurity(files).findings.take(40).forEach{f->add(f.rule,f.path,f.line,f.note)}
    files.toSortedMap().forEach{(path,body)->
        body.lineSequence().take(10000).forEachIndexed{index,line->
            if(line.startsWith("<<<<<<< ") && issues.size<60)add("MERGE-CONFLICT",path,index+1,"Unresolved merge marker. Review intended behavior before proposing a fix.")
        }
    }
    return issues.distinctBy{it.id}.take(60)
}
internal fun encodeHunterFindings(issues:List<HunterFinding>):String=JSONArray(issues.take(60).map{f->
    JSONObject().put("id",f.id).put("kind",f.kind).put("path",f.path).put("line",f.line).put("source",f.sourceHash).put("note",f.note)
}).toString()
internal fun readHunterFindings(raw:String?):List<HunterFinding> = runCatching{
    val a=JSONArray(raw ?: "[]")
    (0 until minOf(60,a.length())).mapNotNull{i->runCatching{
        val o=a.getJSONObject(i)
        HunterFinding(o.getString("id"),o.getString("kind"),o.getString("path"),o.getInt("line"),o.getString("source"),o.getString("note"))
    }.getOrNull()}
}.getOrDefault(emptyList())
internal data class HunterFixReceipt(val findingId:String,val base:String,val patch:String,val command:String,val observedAt:Long){
    init{
        require(findingId.matches(Regex("[a-f0-9]{64}")) && base.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) && observedAt>0)
        require(command.length in 1..800 && cleaned(command)==command)
        validateComparisonPatch(patch)
    }
    fun encode():String=JSONObject().put("finding",findingId).put("base",base).put("patch",patch).put("command",command).put("at",observedAt).toString()
    companion object{
        fun decode(raw:String):HunterFixReceipt{
            val o=JSONObject(raw)
            return HunterFixReceipt(o.getString("finding"),o.getString("base"),o.getString("patch"),o.getString("command"),o.getLong("at"))
        }
    }
}
internal fun verifiedHunterFix(result:LocalComparisonTestResult):Boolean=result.baselineExit==1 && result.left=="0" && result.right=="0"
internal fun hunterPatch(raw:String,finding:HunterFinding):ComparisonPatch{
    val reviewed=reviewedComparisonReply("Bug hunter",raw)
    val candidate=if(raw.trimStart().startsWith("diff --git "))raw.trimStart() else reviewed.patches.singleOrNull() ?:error("One complete small Git diff required.")
    require(!reviewed.responseClipped && ExternalInstructionGuard.detect(candidate).isEmpty())
    val patch=validateComparisonPatch(candidate)
    require(!contextTestPath(finding.path) && finding.path in patch.paths && patch.paths.all{it==finding.path || contextTestPath(it)}){"Patch must touch the selected non-test issue source and only optional new regression test files."}
    for(path in patch.paths-finding.path){
        val block=patch.text.substringAfter("diff --git a/$path b/$path\n").substringBefore("\ndiff --git ")
        require(block.lines().any{it=="--- /dev/null"}){"Existing regression tests may not be modified."}
    }
    return patch
}
