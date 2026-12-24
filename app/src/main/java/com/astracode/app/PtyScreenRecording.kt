package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

private const val PTY_CAPTURE_SLOT="pty-screen-recordings-v1"
internal data class PtyScreenCapture(val runId:String,val sessionLabel:String,val at:Long,val lines:List<String>)
internal data class SavedPtyCapture(val id:String,val runId:String,val sessionLabel:String,val at:Long,val output:String)
private val ptyRedacted="[Possible sensitive terminal text withheld]"
internal fun reviewedPtyLines(raw:String):List<String>{
    require(raw.length<=64000){"Screen too large to review"}
    return raw.lineSequence().take(120).mapNotNull{line->
        val safe=safeTerminalDisplay(line)
        when{
            safe.isBlank()->null
            terminalRetentionSensitive(line,line)||localClipSensitive(safe)->ptyRedacted
            safe.length>400->"[Long terminal line withheld]"
            else->safe
        }
    }.toList()
}
internal fun saveReviewedPtyCapture(capture:PtyScreenCapture,selection:Set<Int>):SavedPtyCapture{
    require(capture.runId.matches(Regex("[a-f0-9-]{36}"))&&capture.sessionLabel.matches(Regex("[A-Za-z0-9 _.-]{1,32}"))&&capture.at>0)
    require(selection.isNotEmpty()&&selection.all{it in capture.lines.indices})
    val out=selection.sorted().map{capture.lines[it]}.joinToString("\n")
    require(out.length in 1..8000&&out==safeTerminalDisplay(out)&&!terminalRetentionSensitive(out,out)&&!localClipSensitive(out)){"Remove possibly sensitive or excessive text before saving"}
    return SavedPtyCapture(java.util.UUID.randomUUID().toString(),capture.runId,capture.sessionLabel,capture.at,out)
}
internal fun encodePtyCaptures(items:List<SavedPtyCapture>):String{
    require(items.size<=12)
    return JSONArray(items.map{it->JSONObject().put("id",it.id).put("runId",it.runId).put("label",it.sessionLabel).put("at",it.at).put("output",it.output)}).toString().also{require(it.length<=120000)}
}
internal fun decodePtyCaptures(raw:String):List<SavedPtyCapture>{
    if(raw.isBlank())return emptyList()
    require(raw.length<=120000)
    val list=ContractJson(raw,120000).parse() as? List<*>?:error("Invalid local recordings")
    require(list.size<=12)
    return list.map{item->
        val row=item as? Map<*,*>?:error("Invalid recording")
        require(row.keys==setOf("id","runId","label","at","output"))
        val id=row["id"] as? String?:error("Invalid ID")
        val runId=row["runId"] as? String?:error("Invalid shell ID")
        val label=row["label"] as? String?:error("Invalid label")
        val at=(row["at"] as? java.math.BigDecimal)?.longValueExact()?:error("Invalid time")
        val output=row["output"] as? String?:error("Invalid output")
        require(id.matches(Regex("[a-f0-9-]{36}"))&&runId.matches(Regex("[a-f0-9-]{36}"))&&label.matches(Regex("[A-Za-z0-9 _.-]{1,32}"))&&at>0&&output.length in 1..8000&&output==safeTerminalDisplay(output)&&!terminalRetentionSensitive(output,output)&&!localClipSensitive(output))
        SavedPtyCapture(id,runId,label,at,output)
    }.also{require(it.map{r->r.id}.distinct().size==it.size)}
}
internal fun loadPtyCaptures(records:ProjectRecords)=decodePtyCaptures(records.read(PTY_CAPTURE_SLOT)["screens"].orEmpty())
internal fun storePtyCaptures(records:ProjectRecords,items:List<SavedPtyCapture>){
    records.save(PTY_CAPTURE_SLOT,if(items.isEmpty())emptyMap()else mapOf("screens" to encodePtyCaptures(items)))
}
