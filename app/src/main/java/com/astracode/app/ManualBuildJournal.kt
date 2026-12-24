package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import com.astracode.filesystem.WorkspaceStorage
import java.util.concurrent.ConcurrentHashMap

internal enum class ManualBuildPhase(val label:String){
    STARTED("Running"),SUCCEEDED("Succeeded"),FAILED("Failed"),CANCELLED("Cancelled"),INTERRUPTED("Interrupted")
}
internal data class ManualArtifactEvidence(val name:String,val sha:String,val bytes:Long){
    init {require(name.length in 1..180 && name.none(Char::isISOControl) && cleaned(name)==name && sha.matches(Regex("[A-Fa-f0-9]{64}"))&&bytes>0)}
}
internal data class ManualBuildReceipt(
    val id:String,val tasks:List<String>,val at:Long,val phase:ManualBuildPhase=ManualBuildPhase.STARTED,
    val elapsed:Long?=null,val exit:Int?=null,val diagnostics:Int=0,
    val before:String?=null,val after:String?=null,val artifacts:List<ManualArtifactEvidence> = emptyList()
){
    init {
        require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))&&at>0)
        require(tasks.size in 1..16&&tasks.all{it.length in 1..128&&it.matches(Regex("^(?:[A-Za-z][A-Za-z0-9_.-]*|:[A-Za-z0-9_.:-]+)$"))&&cleaned(it)==it})
        require(elapsed==null||elapsed>=0)
        require(diagnostics in 0..10000&&artifacts.size<=24)
        require(listOfNotNull(before,after).all{it.matches(Regex("[A-Fa-f0-9]{64}"))})
        require(phase!=ManualBuildPhase.SUCCEEDED||exit==0)
    }
    val sourceRelation get()=when{
        before==null||after==null->"Saved-source proof unavailable"
        before==after->"Eligible saved sources matched"
        else->"Eligible saved sources changed"
    }
    fun encode()=JSONObject().put("id",id).put("tasks",JSONArray(tasks)).put("at",at)
        .put("phase",phase.name).put("elapsed",elapsed?:JSONObject.NULL).put("exit",exit?:JSONObject.NULL)
        .put("diagnostics",diagnostics).put("before",before?:JSONObject.NULL).put("after",after?:JSONObject.NULL)
        .put("artifacts",JSONArray(artifacts.map{item->JSONObject().put("name",item.name).put("sha",item.sha).put("bytes",item.bytes)})).toString()
    companion object{
        fun decode(raw:String):ManualBuildReceipt{
            require(raw.length<=18000)
            val item=JSONObject(raw)
            require(item.keys().asSequence().toSet()==setOf("id","tasks","at","phase","elapsed","exit","diagnostics","before","after","artifacts"))
            val args=item.getJSONArray("tasks")
            val files=item.getJSONArray("artifacts")
            require(args.length() in 1..16&&files.length()<=24)
            return ManualBuildReceipt(item.getString("id"),List(args.length()){args.getString(it)},item.getLong("at"),
                ManualBuildPhase.valueOf(item.getString("phase")),if(item.isNull("elapsed"))null else item.getLong("elapsed"),
                if(item.isNull("exit"))null else item.getInt("exit"),item.getInt("diagnostics"),
                if(item.isNull("before"))null else item.getString("before"),if(item.isNull("after"))null else item.getString("after"),
                List(files.length()){val row=files.getJSONObject(it);ManualArtifactEvidence(row.getString("name"),row.getString("sha"),row.getLong("bytes"))})
        }
    }
}
internal fun recoveredManualBuild(record:ManualBuildReceipt,live:Set<String>)=
    if(record.phase==ManualBuildPhase.STARTED&&record.id !in live)record.copy(phase=ManualBuildPhase.INTERRUPTED)else record
internal fun comparisonManualBuild(current:ManualBuildReceipt,previous:ManualBuildReceipt?):String{
    if(previous==null)return "No earlier matching task record."
    require(previous.tasks==current.tasks&&previous.id!=current.id)
    return buildString{
        append("Previous matching tasks: "+previous.phase.label)
        if(previous.elapsed!=null&&current.elapsed!=null){
            val delta=current.elapsed-previous.elapsed
            append(" · "+if(delta>=0)"+${delta} ms" else "${delta} ms")
        }
        if(previous.before!=null&&current.before!=null)append(if(previous.before==current.before)" · same eligible saved inputs" else " · saved inputs differ")
        if(previous.artifacts.isNotEmpty()&&current.artifacts.isNotEmpty()){
            val old=previous.artifacts.map{it.sha}.toSet()
            val now=current.artifacts.map{it.sha}.toSet()
            append(" · ${old.intersect(now).size} matching output SHA(s)")
        }
        append(". Timing and artifact hashes are observed history, not evidence of cache hits or equivalent runtime.")
    }
}
internal class ManualBuildJournal(private val records:ProjectRecords){
    private companion object{
        const val SLOT="manual-gradle-receipts"
        val lock=Any()
        val live=ConcurrentHashMap.newKeySet<String>()
    }
    private fun rows()=records.read(SLOT).values.map{ManualBuildReceipt.decode(it)}.sortedByDescending{it.at}.map{recoveredManualBuild(it,live)}
    fun read():List<ManualBuildReceipt> = synchronized(lock){rows()}
    fun begin(tasks:List<String>,source:String?):ManualBuildReceipt=synchronized(lock){
        val receipt=ManualBuildReceipt(UUID.randomUUID().toString(),tasks,System.currentTimeMillis(),before=source)
        live+=receipt.id
        try{records.save(SLOT,(listOf(receipt)+rows()).take(24).associate{it.id to it.encode()});receipt}
        catch(e:Exception){live-=receipt.id;throw e}
    }
    /** Publish the durable receipt to its owner before the cancellable IO
     * dispatcher returns, so cancellation cannot strand a live Running entry. */
    suspend fun beginRetaining(tasks:List<String>,source:String?,retain:(ManualBuildReceipt)->Unit){
        withContext(Dispatchers.IO){retain(begin(tasks,source))}
    }
    fun finish(receipt:ManualBuildReceipt,phase:ManualBuildPhase,elapsed:Long,exit:Int?,diagnostics:Int,after:String?,artifacts:List<ManualArtifactEvidence>)=synchronized(lock){
        try{
            require(phase!=ManualBuildPhase.STARTED)
            val current=rows()
            require(current.any{it.id==receipt.id})
            val result=receipt.copy(phase=phase,elapsed=elapsed,exit=exit,diagnostics=diagnostics,after=after,artifacts=artifacts.take(24))
            records.save(SLOT,current.map{if(it.id==receipt.id)result else it}.associate{it.id to it.encode()})
        }finally{live-=receipt.id}
    }
    fun remove(id:String)=synchronized(lock){
        require(id !in live){"Finish active build first"}
        records.save(SLOT,rows().filterNot{it.id==id}.associate{it.id to it.encode()})
    }
}
internal suspend fun eligibleManualBuildSource(storage:WorkspaceStorage):String? = try{
    withContext(Dispatchers.IO){val sources=projectSources(storage);if(sources.isEmpty())null else sourceFingerprint(sources)}
}catch(cancel:CancellationException){throw cancel}catch(_:Exception){null}

/** Draft-only handoff from actual parsed build diagnostics. Never copies raw output,
 * environment, arbitrary source or artifact contents into model context. */
internal fun compactBuildRepairBrief(tasks:List<String>,issues:List<com.astracode.buildengine.BuildDiagnostic>):String?{
    val selected=issues.sortedBy{it.severity}.mapNotNull{issue->
        val path=runCatching{com.astracode.app.storage.WorkspaceSafety.validatePath(issue.path)}.getOrNull()?:return@mapNotNull null
        if(path!=cleaned(path)||!isAiWorkspaceTextFile(path)||issue.line<1)return@mapNotNull null
        val message=cleaned(issue.message).replace(Regex("\\s+")," ").take(350)
        if(message.isBlank())return@mapNotNull null
        val location=path+":"+issue.line+(issue.column?.takeIf{it>0}?.let{":"+it}?:"")
        issue.severity.name+" · "+location+" · "+message
    }.distinct().take(8)
    if(selected.isEmpty())return null
    val verifiedTasks=tasks.filter{it.length in 1..128&&it.matches(Regex("^(?:[A-Za-z][A-Za-z0-9_.-]*|:[A-Za-z0-9_.:-]+)$"))&&cleaned(it)==it}.take(16)
    return buildString{
        appendLine("Investigate these actual compiler/build diagnostics. Inspect only relevant source and dependencies first, make targeted changes, then run relevant tests/build commands and report verified results.")
        appendLine("Recorded Gradle tasks: "+verifiedTasks.joinToString(" ").ifBlank{"not available for this log"})
        appendLine("Bounded parsed diagnostics (not full console output):")
        selected.forEach{appendLine("- "+it)}
    }.take(4200)
}
