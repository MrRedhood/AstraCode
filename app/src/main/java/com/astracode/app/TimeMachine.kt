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
    for(slot in listOf("run","workbench","project-ai-rules","checkpoint","time-machine-origin","time-machine-historical-mission","offline-flow-library","capsule-compatibility"))runCatching{records.save(slot,emptyMap())}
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
        if("capsule-assets" in data){validateCapsuleMetadata(data);verifyCapsuleSource(stage,restored)}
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
        restoreCapsuleExtras(data,target,records)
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

// Portable passphrase-encrypted envelope reuses the exact Time Machine source
// and historical records. Only fresh capture is exportable; prior snapshots
// may predate the stricter credential filters.
internal suspend fun DevelopmentRun.makePortableCapsule(label:String,paths:List<String>,pass:CharArray):ByteArray {
    require(label.length in 1..80&&cleaned(label)==label&&label.none(Char::isISOControl))
    require(paths.size<=12 && paths.distinct().size==paths.size && pass.size in 12..256)
    require(ChatTool.READ in enabled()&&latest?.invoke()?.privateProject==true && !dirty()&&!pending)
    check(gate.review("Create fresh encrypted portable capsule?",
        "Eligible saved project source/assets and retained redacted history, inert workflows/skills/configuration. Additional selected files:\n"+
        (paths.joinToString("\n").ifBlank{"None"})+"\nSelected archive members are checked for common credential paths and recognized text secrets; unknown binary content is not a comprehensive scan. No accounts, approvals, private signing keys, automatic runtime install or external effects. SAF destination is separately selected.","Create capsule"))
    val selected=withContext(Dispatchers.IO){
        val files=linkedMapOf<String,ByteArray>()
        var total=0L
        for(path in paths){
            com.astracode.app.storage.WorkspaceSafety.validatePath(path)
            require(!EncryptedProjectBackup.sensitiveBackupPath(path))
            val item=findWorkspaceEntry(storage,path)?:error("Missing selected artifact")
            require(item.sizeBytes in 1..CAPSULE_EXTRA_LIMIT.toLong())
            val name=path.substringAfterLast('/')
            require(name !in files)
            val bytes=storage.readBytes(path)
            require(bytes.size.toLong()==item.sizeBytes)
            require(storage.readBytes(path).contentEquals(bytes)){"Selected artifact changed"}
            total+=bytes.size;require(total<=CAPSULE_EXTRA_LIMIT)
            files[name]=bytes
        }
        files
    }.toMutableMap()
    // Explicitly portable, inert documentation only; selected skills/recipes
    // are not installed or automatically enabled on the receiving workspace.
    for(skill in shelf.skills.take(8)){
        val body=skill.skill?:continue
        val title=cleaned(skill.name).replace(Regex("[\\r\\n]")," ").take(60)
        val text="---\nname: "+title.replace(":"," ")+"\n---\n"+body
        if(cleaned(text)==text){val file="skill-"+contentId(text.toByteArray()).take(16)+".md";require(file !in selected);selected[file]=text.toByteArray()}
    }
    for(agent in shelf.library.agents.take(8)){
        val raw=runCatching{agent.packageText()}.getOrNull()?:continue
        if(raw==cleaned(raw)){val file="agent-"+contentId(raw.toByteArray()).take(16)+".json";require(file !in selected);selected[file]=raw.toByteArray()}
    }
    val extra=encodeCapsuleExtras(selected)
    selected.values.forEach{it.fill(0)}
    val draft=mapOf("goal" to cleaned(goal),"build" to cleaned(build),"tests" to cleaned(tests),"notes" to cleaned(notes),
        "running" to "false","development" to "false","interrupted" to "false","autoRoute" to "false","status" to "Portable historical draft")
    check(!dirty() && !pending && ChatTool.READ in enabled())
    val entry=createTimeMachineSnapshot(app,workspace,storage,records,label,draft)
    try{
        return withContext(Dispatchers.IO){
            val data=records.read(machineSlot(entry.id))
            val workbench=recordMap(data.getValue("workbench")).filterKeys{it in setOf("rules","guard","compile","verify","output")}
            val flows=records.read("offline-flow-library").filter{(name,raw)->runCatching{OfflineRecipe.decode(raw).name==name}.getOrDefault(false)}
            val portable=JSONObject().put("offline-workflows",JSONObject(flows))
                .put("source-architecture",android.os.Build.SUPPORTED_ABIS.joinToString())
                .put("source-sdk",android.os.Build.VERSION.SDK_INT.toString()).toString()
            val metadata=data+mapOf("workbench" to recordJson(workbench),"capsule-assets" to extra,"capsule-config" to portable)
            val bundle=machineFile(app,workspace,entry.id).inputStream().use(EncryptedProjectBackup::readBundle)
            try{require(cacheDigest(bundle.inputStream())==entry.digest);sealPortableCapsule(PortableCapsule(metadata,bundle),pass)}finally{bundle.fill(0)}
        }
    }finally{
        // Remove only the temporary capture this operation created. No existing
        // snapshot, source file, or alternative is removed.
        withContext(Dispatchers.IO+NonCancellable){
            records.save(machineIndex,records.read(machineIndex)-entry.id)
            records.save(machineSlot(entry.id),emptyMap())
            machineFile(app,workspace,entry.id).delete()
        }
    }
}

private fun verifyCapsuleSource(stage:File,paths:List<String>){
    FileManagementSystem(stage.toPath()).use{storage->
        paths.forEach{path->
            require(path.startsWith("project/"))
            val relative=path.removePrefix("project/")
            require(!EncryptedProjectBackup.sensitiveBackupPath(relative))
            val bytes=storage.readBytes(path)
            try{require(!EncryptedProjectBackup.sensitiveBackupBytes(relative,bytes)){"Capsule contains a recognized protected file."}}finally{bytes.fill(0)}
        }
    }
}

internal fun registerPortableCapsule(context:Context,workspace:String,records:ProjectRecords,capsule:PortableCapsule):TimeMachineEntry {
    validateCapsuleMetadata(capsule.metadata)
    val old=TimeMachineEntry.decode(capsule.metadata.getValue("entry"))
    require(cacheDigest(capsule.encryptedSource.inputStream())==old.digest && listTimeMachine(records).size<3)
    // Authenticate and validate every eligible private source in a fresh local
    // staging directory before registering this inactive snapshot. Never
    // overwrite the current workspace, even for a malicious archive.
    val staging=Files.createTempDirectory(context.cacheDir.toPath(),"capsule-check-").toFile().canonicalFile
    val secret=capsule.metadata.getValue("key").toCharArray()
    try{
        val restored=FileManagementSystem(staging.toPath()).use{
            EncryptedProjectBackup.restore(it,capsule.encryptedSource,secret,"project")
        }
        require(restored.size==old.files)
        verifyCapsuleSource(staging,restored)
    }finally{secret.fill('\u0000');eraseCanvasPreview(staging)}
    val id=java.util.UUID.randomUUID().toString().replace("-","").take(16)
    val entry=old.copy(id=id,label=("Portable "+old.label).take(80))
    val file=machineFile(context,workspace,id)
    require(file.parentFile!!.mkdirs()||file.parentFile!!.isDirectory)
    val temp=File.createTempFile("capsule-import-",".tmp",file.parentFile)
    var indexed=false
    try{
        temp.outputStream().use{it.write(capsule.encryptedSource);it.fd.sync()}
        check(temp.inputStream().use{cacheDigest(it)}==entry.digest)
        Files.move(temp.toPath(),file.toPath())
        val info=capsule.metadata+("entry" to entry.encode())
        records.save(machineSlot(id),info)
        val index=records.read(machineIndex);require(index.size<3&&id !in index)
        records.save(machineIndex,index+(id to entry.encode()));indexed=true
        return entry
    }finally{temp.delete();if(!indexed){file.delete();runCatching{records.save(machineSlot(id),emptyMap())}}}
}

private fun restoreCapsuleExtras(data:Map<String,String>,target:File,records:ProjectRecords){
    val raw=data["capsule-assets"]?:return
    val extras=decodeCapsuleExtras(raw)
    if(extras.isNotEmpty()){
        FileManagementSystem(target.toPath()).use{storage->
            require(!storage.exists("capsule-artifacts")){"Source already contains capsule-artifacts; choose an archive without conflicting output"}
            storage.createDirectory("capsule-artifacts")
            extras.forEach{(name,bytes)->
                val path="capsule-artifacts/"+name
                require(!storage.exists(path));storage.writeBytes(path,bytes)
                require(storage.readBytes(path).contentEquals(bytes))
            }
        }
    }
    val config=ContractJson(data.getValue("capsule-config"),200000).parse() as Map<*,*>
    val flows=(config["offline-workflows"] as Map<*,*>).entries.associate{(name,rawFlow)->
        val key=name as String;val recipe=OfflineRecipe.decode(rawFlow as String);require(recipe.name==key);key to recipe.encode()
    }
    records.save("offline-flow-library",flows)
    records.save("capsule-compatibility",mapOf("source-architecture" to (config["source-architecture"] as String),
        "source-sdk" to (config["source-sdk"] as String),"receiving-architecture" to android.os.Build.SUPPORTED_ABIS.joinToString(),
        "receiving-sdk" to android.os.Build.VERSION.SDK_INT.toString(),
        "status" to "Artifact files are inactive, inspect actual runtime compatibility before installing or running."))
}
