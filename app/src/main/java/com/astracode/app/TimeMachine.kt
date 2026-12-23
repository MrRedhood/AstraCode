package com.astracode.app
import android.content.Context
import android.content.SharedPreferences
import com.astracode.app.storage.EncryptedProjectBackup
import com.astracode.connectors.AiConversationStore
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class TimeMachineEntry(val id:String,val label:String,val created:Long,val files:Int,val skipped:Int,val digest:String){
    fun encode()=JSONObject().put("id",id).put("label",label).put("created",created).put("files",files).put("skipped",skipped).put("sha",digest).toString()
    companion object{fun decode(raw:String):TimeMachineEntry{
        val o=JSONObject(raw);return TimeMachineEntry(o.getString("id"),o.getString("label"),o.getLong("created"),o.getInt("files"),o.getInt("skipped"),o.getString("sha")).also{
            require(it.id.matches(Regex("[a-f0-9]{16}"))&&it.label.length in 1..80&&cleaned(it.label)==it.label&&it.created>0&&it.files in 1..5000&&it.skipped>=0&&it.digest.matches(Regex("[a-f0-9]{64}")))
        }
    }}
}
internal data class TimeMachineRestoreRequest(val sourceWorkspace:String,val snapshotId:String,val name:String)
private const val machineIndex="time-machine-index"
private val machineRandom=SecureRandom()
private fun machineDirectory(context:Context,workspace:String)=File(context.noBackupFilesDir,"time-machine/"+contentId(workspace.toByteArray()))
private fun machineFile(context:Context,workspace:String,id:String):File{
    require(id.matches(Regex("[a-f0-9]{16}")));return File(machineDirectory(context,workspace),id+".bundle")
}
private fun machineSlot(id:String)="time-machine-"+id
internal fun listTimeMachine(records:ProjectRecords):List<TimeMachineEntry>{
    val index=records.read(machineIndex);require(index.size<=3)
    return index.map{(id,raw)->TimeMachineEntry.decode(raw).also{require(it.id==id)}}.sortedByDescending{it.created}
}
private fun recordJson(values:Map<String,String>)=JSONObject(values).toString()
private fun recordMap(raw:String):Map<String,String>{
    require(raw.length<=8*1024*1024);val obj=JSONObject(raw)
    return obj.keys().asSequence().associateWith(obj::getString)
}
private val machineBenchKeys=setOf("rules","guard","compile","verify","output",ENV_PROFILE_KEY,ENV_ACTIVE_KEY)
private val machineUiTypes=mapOf("tab" to "int","compact-minimap" to "bool","mini-editor-mascot" to "bool","terminal-mascot" to "bool","local-syntax" to "bool","sort" to "text","dotfiles" to "bool",
    "font" to "int","scrollback" to "int","keys" to "bool","tokens" to "bool","comparison-limit" to "int","idle" to "bool","accessory" to "text","idle-sequence" to "text")
private fun machineUi(context:Context,workspace:String):Map<String,String>{
    val prefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
    val out=linkedMapOf<String,String>()
    for(screen in DesignScreen.entries)for(suffix in listOf("",":undo",":draft")){
        val storageKey="astra-design:$workspace:${screen.name}"+suffix
        prefs.getString(storageKey,null)?.let{out["design:"+screen.name+suffix]=ScreenDesign.decode(it,screen).encode()}
    }
    for((key,type) in machineUiTypes){
        val value=prefs.all["astra-workspace-ui:$workspace:$key"]?:continue
        require((type=="int"&&value is Int)||(type=="bool"&&value is Boolean)||(type=="text"&&value is String))
        out["ui:"+key]=value.toString().take(5000)
    }
    prefs.getString("chat-robot-accent-$workspace",null)?.let{out["accent"]=RobotAccent.read(it).name}
    return out
}
private fun restoreMachineUi(context:Context,workspace:String,values:Map<String,String>){
    val prefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
    val editor=prefs.edit()
    for((key,value) in values){
        when{
            key.startsWith("design:")->{
                val tail=key.removePrefix("design:");val screen=DesignScreen.valueOf(tail.substringBefore(':'))
                val suffix=tail.removePrefix(screen.name);require(suffix in listOf("",":undo",":draft"))
                editor.putString("astra-design:$workspace:${screen.name}"+suffix,ScreenDesign.decode(value,screen).encode())
            }
            key.startsWith("ui:")->{
                val suffix=key.removePrefix("ui:");val storageKey="astra-workspace-ui:$workspace:$suffix"
                when(requireNotNull(machineUiTypes[suffix])){
                    "int"->editor.putInt(storageKey,value.toInt())
                    "bool"->editor.putBoolean(storageKey,value.toBooleanStrict())
                    "text"->{require(value.length<=5000);editor.putString(storageKey,value)}
                }
            }
            key=="accent"->editor.putString("chat-robot-accent-$workspace",RobotAccent.read(value).name)
            else->error("Unexpected Time Machine UI setting.")
        }
    }
    editor.putBoolean("astra-workspace-ui:$workspace:share-architecture",false)
    check(editor.commit())
}
private fun clearMachineUi(context:Context,workspace:String){
    val prefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
    val editor=prefs.edit()
    for(screen in DesignScreen.entries)for(suffix in listOf("",":undo",":draft"))editor.remove("astra-design:$workspace:${screen.name}"+suffix)
    for(key in machineUiTypes.keys+"share-architecture")editor.remove("astra-workspace-ui:$workspace:$key")
    editor.remove("chat-robot-accent-$workspace");editor.commit()
}
internal suspend fun DevelopmentRun.captureTimeMachine(label:String):TimeMachineEntry{
    require(label.length in 1..80 && cleaned(label)==label && label.none(Char::isISOControl))
    require(ChatTool.READ in enabled());check(!dirty()&&!pending)
    require(listTimeMachine(records).size<3){"Keep at most three local snapshots."}
    check(gate.review("Capture encrypted Time Machine snapshot?",label+"\nEligible source and binary assets, retained local chats/tasks and safe project UI/settings, development draft and historical mission/checkpoint data. Excludes Git history/caches/signing, common credential paths and recognized secrets in inspected text, active process state and external effects. Secret detection is not comprehensive; review unusual binary data and older snapshots may contain private files. No upload or API use. Save edits first.","Capture snapshot"))
    val draft=withContext(Dispatchers.IO){records.read("run")}+mapOf("goal" to cleaned(goal),"build" to cleaned(build),"tests" to cleaned(tests),"notes" to cleaned(notes),
        "running" to "false","development" to "false","interrupted" to "false","autoRoute" to "false","status" to "Restored historical development draft")
    return createTimeMachineSnapshot(app,workspace,storage,records,label,draft)
}

internal suspend fun createTimeMachineSnapshot(context:Context,workspace:String,storage:com.astracode.filesystem.WorkspaceStorage,records:ProjectRecords,label:String,runDraft:Map<String,String>):TimeMachineEntry{
    require(label.length in 1..80&&cleaned(label)==label&&listTimeMachine(records).size<3)
    return withContext(Dispatchers.IO){
        val secret=ByteArray(32).also(machineRandom::nextBytes).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}.toCharArray()
        val id=java.util.UUID.randomUUID().toString().replace("-","").take(16)
        val file=machineFile(context,workspace,id)
        var indexed=false
        try{
            val operation=coroutineContext
            val backup=EncryptedProjectBackup.create(storage,secret){operation.ensureActive()}
            val entry=TimeMachineEntry(id,label,System.currentTimeMillis(),backup.files,backup.skipped,cacheDigest(backup.encrypted.inputStream()))
            val history=AiConversationStore(context).use{it.archiveWorkspaceHistory(workspace)}
            val rules=ProjectAiRuleMemory(context,workspace).read().copy(share=false).record()
            val metadata=mapOf("entry" to entry.encode(),"key" to String(secret),"history" to history,"run" to recordJson(runDraft),
                "workbench" to recordJson(records.read("workbench").filterKeys{it in machineBenchKeys}),"rules" to recordJson(rules),
                "ui" to recordJson(machineUi(context,workspace)),"checkpoint" to recordJson(records.read("checkpoint")),"mission" to recordJson(records.read("mission")))
            require(file.parentFile!!.mkdirs()||file.parentFile!!.isDirectory)
            require(!file.exists())
            val temp=File.createTempFile("machine-",".tmp",file.parentFile)
            try{
                temp.outputStream().use{it.write(backup.encrypted);it.fd.sync()}
                require(temp.inputStream().use{cacheDigest(it)}==entry.digest)
                Files.move(temp.toPath(),file.toPath())
            }finally{temp.delete();backup.encrypted.fill(0)}
            records.save(machineSlot(id),metadata)
            val index=records.read(machineIndex);require(index.size<3 && id !in index)
            records.save(machineIndex,index+(id to entry.encode()));indexed=true
            entry
        }finally{
            secret.fill('\u0000')
            if(!indexed){file.delete();runCatching{records.save(machineSlot(id),emptyMap())}}
        }
    }
}
internal fun discardTimeMachineAlternative(context:Context,workspace:String,root:File){
    // Only the newly allocated, not yet registered workspace is ever passed here.
    runCatching{AiConversationStore(context).use{it.discardFreshArchivedWorkspaceHistory(workspace)}}
    val records=ProjectRecords(context,workspace)
    for(slot in listOf("run","workbench","project-ai-rules","checkpoint","time-machine-origin","time-machine-historical-mission"))runCatching{records.save(slot,emptyMap())}
    runCatching{clearMachineUi(context,workspace)};eraseCanvasPreview(root)
}
internal fun restoreTimeMachineAlternative(context:Context,request:TimeMachineRestoreRequest,targetId:String,target:File):String{
    val old=ProjectRecords(context,request.sourceWorkspace)
    val entry=listTimeMachine(old).single{it.id==request.snapshotId}
    require(!target.exists() && target.parentFile!!.isDirectory)
    val data=old.read(machineSlot(entry.id));require(data["entry"]==entry.encode())
    val bundle=machineFile(context,request.sourceWorkspace,entry.id).inputStream().use(EncryptedProjectBackup::readBundle)
    require(cacheDigest(bundle.inputStream())==entry.digest)
    val secret=requireNotNull(data["key"]).toCharArray()
    val stage=Files.createTempDirectory(target.parentFile!!.toPath(),"time-machine-stage-").toFile().canonicalFile
    var committed=false
    try{
        val restored=FileManagementSystem(stage.toPath()).use{storage->EncryptedProjectBackup.restore(storage,bundle,secret,"project")}
        require(restored.size==entry.files)
        Files.move(File(stage,"project").toPath(),target.toPath())
        val records=ProjectRecords(context,targetId)
        val run=recordMap(requireNotNull(data["run"]))+mapOf("running" to "false","development" to "false","autoRoute" to "false","status" to "Time Machine alternative · historical draft only")
        records.save("run",run)
        records.save("workbench",recordMap(requireNotNull(data["workbench"])).filterKeys{it in machineBenchKeys})
        ProjectAiRuleMemory(context,targetId).save(ProjectAiRules.restore(recordMap(requireNotNull(data["rules"]))).copy(share=false))
        records.save("checkpoint",recordMap(requireNotNull(data["checkpoint"])))
        records.save("time-machine-historical-mission",recordMap(requireNotNull(data["mission"])))
        records.save("time-machine-origin",mapOf("sourceSnapshot" to entry.id,"label" to entry.label,"sha" to entry.digest,"created" to entry.created.toString(),
            "note" to "Recovered read-only historical mission state; new local model/tool approvals and fresh checks required. External effects not reverted."))
        restoreMachineUi(context,targetId,recordMap(requireNotNull(data["ui"])))
        AiConversationStore(context).use{it.restoreArchivedWorkspaceHistory(targetId,requireNotNull(data["history"]))}
        committed=true
        return "Restored "+restored.size+" verified files, retained chat/task history and safe settings in a new alternative. Original unchanged; mission not resumed."
    }finally{
        secret.fill('\u0000');bundle.fill(0);eraseCanvasPreview(stage)
        if(!committed)runCatching{discardTimeMachineAlternative(context,targetId,target)}
    }
}
internal suspend fun DevelopmentRun.removeTimeMachine(id:String){
    val entries=listTimeMachine(records);val entry=entries.single{it.id==id}
    check(gate.review("Remove local Time Machine snapshot?",entry.label+" · "+entry.id+"\nOnly this encrypted snapshot is removed, not live project or alternatives.","Remove snapshot"))
    withContext(Dispatchers.IO+NonCancellable){
        records.save(machineIndex,records.read(machineIndex)-id)
        records.save(machineSlot(id),emptyMap());machineFile(app,workspace,id).delete()
    }
}
