package com.astracode.app

import android.app.ActivityManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal const val scheduledAuditSlot="safe-local-audit-schedule"
internal const val scheduledAuditReceipt="safe-local-audit-receipt"
private val managedAuditId=Regex("managed-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
private val scheduledAuditMutex=Mutex()
internal data class ScheduledAuditSettings(val job:Int,val minutes:Int,val charging:Boolean,val enabled:Boolean){
    fun encode():Map<String,String>{
        require(job in 100000..199999&&minutes in setOf(15,60,1440))
        return mapOf("job" to job.toString(),"minutes" to minutes.toString(),"charging" to charging.toString(),"enabled" to enabled.toString())
    }
    companion object{
        fun decode(raw:Map<String,String>):ScheduledAuditSettings?{
            if(raw.isEmpty())return null
            require(raw.keys==setOf("job","minutes","charging","enabled"))
            return ScheduledAuditSettings(raw.getValue("job").toInt(),raw.getValue("minutes").toInt(),
                raw.getValue("charging").toBooleanStrict(),raw.getValue("enabled").toBooleanStrict()).also{it.encode()}
        }
    }
}
internal fun scheduledAuditRoot(context:Context,workspace:String):File{
    val base=context.filesDir.canonicalFile
    val root=if(workspace=="private")File(base,"workspace")
    else {
        require(managedAuditId.matches(workspace))
        val registry=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE).getString("named_workspaces",null)
            ?:error("Managed workspace registry unavailable")
        val list=JSONArray(registry);require(list.length()<=2000)
        require((0 until list.length()).any{list.getJSONObject(it).optString("id")==workspace}){"Workspace is no longer registered."}
        val parent=File(base,"named-workspaces")
        require(parent.absoluteFile==parent.canonicalFile)
        File(parent,workspace)
    }
    require(root.absoluteFile==root.canonicalFile&&root.isDirectory&&root.toPath().startsWith(base.toPath()))
    // A decrypted leased copy must never be scanned in background, even
    // if a previous scheduling record somehow survives.
    require(ProjectRecords(context,workspace).read(protectedLeaseBacklink).isEmpty()){"Unlocked protected working copy not eligible."}
    return root
}
private fun scheduledAuditAllowed(prefs:SharedPreferences,workspace:String)=
    ChatTool.READ in availableTools(prefs,workspace,ChatTool.entries.filter{it!=ChatTool.INSTALL})
internal fun makeScheduledAuditJob(context:Context,workspace:String,settings:ScheduledAuditSettings):JobInfo{
    settings.encode();require(workspace=="private"||managedAuditId.matches(workspace))
    return JobInfo.Builder(settings.job,ComponentName(context,ScheduledAuditJob::class.java))
        .setPeriodic(settings.minutes*60_000L).setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true).setRequiresCharging(settings.charging)
        .setExtras(PersistableBundle().apply{putString("workspace",workspace)}).build()
}
internal fun setScheduledAudit(context:Context,workspace:String,minutes:Int,charging:Boolean):ScheduledAuditSettings?{
    require(minutes in setOf(0,15,60,1440))
    val records=ProjectRecords(context,workspace)
    val scheduler=requireNotNull(context.getSystemService(JobScheduler::class.java))
    val old=ScheduledAuditSettings.decode(records.read(scheduledAuditSlot))
    if(minutes==0){
        if(old!=null){
            records.save(scheduledAuditSlot,old.copy(enabled=false).encode())
            val present=scheduler.getPendingJob(old.job)
            if(present?.service==ComponentName(context,ScheduledAuditJob::class.java)&&present.extras.getString("workspace")==workspace)scheduler.cancel(old.job)
        }
        return null
    }
    scheduledAuditRoot(context,workspace)
    val jobs=scheduler.allPendingJobs.associateBy{it.id}
    val exact=jobs.values.singleOrNull{it.service==ComponentName(context,ScheduledAuditJob::class.java)&&it.extras.getString("workspace")==workspace}
    val seed=100000+contentId(workspace.toByteArray()).take(7).toLong(16).rem(100000L).toInt()
    val job=exact?.id?: (0..200).map{100000+(seed-100000+it)%100000}.firstOrNull{it !in jobs}?:error("No free local audit scheduler slot.")
    val settings=ScheduledAuditSettings(job,minutes,charging,true)
    records.save(scheduledAuditSlot,settings.encode())
    if(scheduler.schedule(makeScheduledAuditJob(context,workspace,settings))!=JobScheduler.RESULT_SUCCESS){
        records.save(scheduledAuditSlot,old?.encode().orEmpty());error("Android rejected this audit schedule.")
    }
    return settings
}
internal data class SafeAuditResource(val memoryLow:Boolean,val powerSave:Boolean,val battery:Int,val thermal:Int,val freeBytes:Long)
internal fun safeAuditResourceBlock(resources:SafeAuditResource):String?=when{
    resources.memoryLow->"Low available memory"
    resources.powerSave->"Battery saver active"
    resources.battery in 0..14->"Battery below 15%"
    resources.thermal>=3->"Device thermal state severe or higher"
    resources.freeBytes<64L*1024*1024->"Insufficient private storage"
    else->null
}
private fun auditResources(context:Context,root:File):SafeAuditResource{
    val am=requireNotNull(context.getSystemService(ActivityManager::class.java))
    val memory=ActivityManager.MemoryInfo();am.getMemoryInfo(memory)
    val power=requireNotNull(context.getSystemService(PowerManager::class.java))
    val battery=context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?:-1
    val thermal=if(Build.VERSION.SDK_INT>=29)power.currentThermalStatus else 0
    return SafeAuditResource(memory.lowMemory,power.isPowerSaveMode,battery,thermal,root.usableSpace)
}
internal data class SafeLocalAudit(val fingerprint:String,val hashes:Map<String,String>,val report:String)
internal fun computeSafeLocalAudit(sources:Map<String,String>,previous:Map<String,String> = emptyMap()):SafeLocalAudit{
    val hashes=OfflineTestBaseline.from(sources).hashes
    val changed=(hashes.keys+previous.keys).filter{hashes[it]!=previous[it]}.sorted()
    val markers=offlineMergeMarkers(sources)
    val duplicates=vaultDuplicates(sources)
    val json=sources.filterKeys{it.endsWith(".json",true)}
    val checked=json.entries.filter{it.value.length<=128*1024}.sortedBy{it.key}.take(30)
    val malformed=checked.filter{runCatching{ContractJson(it.value,128*1024).parse()}.isFailure}.map{it.key}
    val commands=if(previous.isEmpty())emptyList() else runCatching{affectedOfflineTests(changed.toSet(),sources.keys,pocketGradleVersion(sources["gradle/wrapper/gradle-wrapper.properties"].orEmpty()))}.getOrDefault(emptyList())
    val summary=buildString{
        appendLine("Eligible saved text files: "+sources.size)
        appendLine(if(previous.isEmpty())"Initial fingerprint" else "Changed eligible paths: "+changed.size)
        if(previous.isNotEmpty())changed.take(30).forEach{appendLine("  "+cleaned(it))}
        appendLine("Potential merge markers: "+markers.size);markers.take(20).forEach{appendLine("  "+cleaned(it))}
        appendLine("Strict JSON checked: "+checked.size+" · invalid/unsupported: "+malformed.size+" · not checked: "+(json.size-checked.size))
        malformed.take(20).forEach{appendLine("  "+cleaned(it))}
        appendLine("Exact duplicate eligible-text groups: "+duplicates.size)
        appendLine("Estimated redundant bytes (not automatically removable): "+duplicates.sumOf{it.candidateBytes})
        if(commands.isNotEmpty())appendLine("Suggested affected local test review (not executed): "+commands.joinToString(" | "))
        append("No command, model, network request, code repair, publication or deletion ran.")
    }.take(16000)
    return SafeLocalAudit(sourceFingerprint(sources),hashes,summary)
}
internal suspend fun runSafeScheduledAudit(context:Context,workspace:String,job:Int,prefs:SharedPreferences,resourceSnapshot:(Context,File)->SafeAuditResource=::auditResources):String=withContext(Dispatchers.IO){
    scheduledAuditMutex.withLock{
        val records=ProjectRecords(context,workspace)
        val selected=ScheduledAuditSettings.decode(records.read(scheduledAuditSlot))
        if(selected==null||!selected.enabled||selected.job!=job)return@withLock "Disabled"
        fun stillAllowed()=scheduledAuditAllowed(prefs,workspace)&&ScheduledAuditSettings.decode(records.read(scheduledAuditSlot))==selected
        if(!stillAllowed()){
            records.save(scheduledAuditSlot,selected.copy(enabled=false).encode())
            return@withLock "Permission revoked"
        }
        val root=try{scheduledAuditRoot(context,workspace)}catch(_:Exception){
            records.save(scheduledAuditSlot,selected.copy(enabled=false).encode())
            return@withLock "Workspace unavailable"
        }
        val block=safeAuditResourceBlock(resourceSnapshot(context,root))
        if(block!=null){
            records.save(scheduledAuditReceipt,records.read(scheduledAuditReceipt)+mapOf("lastAttempt" to System.currentTimeMillis().toString(),"condition" to block))
            return@withLock "Deferred"
        }
        try{
            val sources=FileManagementSystem(root.toPath()).use{storage->
                val first=projectSources(storage);currentCoroutineContext().ensureActive()
                require(first==projectSources(storage)){"Source changed during audit"};first
            }
            val old=records.read(scheduledAuditReceipt)["hashes"]?.let{raw->
                val json=JSONObject(raw);OfflineTestBaseline.decode(json.keys().asSequence().associateWith(json::getString)).hashes
            }.orEmpty()
            val result=withContext(Dispatchers.Default){computeSafeLocalAudit(sources,old)}
            currentCoroutineContext().ensureActive()
            check(stillAllowed()){"Permission or schedule changed during audit"}
            records.save(scheduledAuditReceipt,mapOf("at" to System.currentTimeMillis().toString(),
                "fingerprint" to result.fingerprint,"hashes" to JSONObject(result.hashes).toString(),"report" to result.report,
                "lastAttempt" to System.currentTimeMillis().toString(),"condition" to "Completed"))
            "Completed"
        }catch(e:CancellationException){throw e}
        catch(_:Exception){
            if(stillAllowed())records.save(scheduledAuditReceipt,records.read(scheduledAuditReceipt)+mapOf("lastAttempt" to System.currentTimeMillis().toString(),"condition" to "Skipped: saved source unavailable or changed"))
            "Skipped"
        }
    }
}
class ScheduledAuditJob:JobService(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val active=mutableMapOf<Int,Pair<JobParameters,Job>>()
    override fun onStartJob(params:JobParameters):Boolean{
        val workspace=params.extras.getString("workspace")?:return false
        if(workspace!="private"&&!managedAuditId.matches(workspace))return false
        val work=scope.launch(start=CoroutineStart.LAZY){
            var cancel=false
            try{
                val prefs=getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
                val observed=runSafeScheduledAudit(applicationContext,workspace,params.jobId,prefs)
                cancel=observed in setOf("Permission revoked","Workspace unavailable","Disabled")
            }catch(e:CancellationException){throw e}catch(_:Exception){}
            finally{
                withContext(NonCancellable+Dispatchers.Main.immediate){
                    if(active[params.jobId]?.first===params){
                        active.remove(params.jobId)
                        if(cancel)requireNotNull(getSystemService(JobScheduler::class.java)).cancel(params.jobId)
                        jobFinished(params,false)
                    }
                }
            }
        }
        active[params.jobId]=params to work
        work.start()
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean{
        if(active[params.jobId]?.first===params)active.remove(params.jobId)?.second?.cancel()
        return true
    }
    override fun onDestroy(){active.clear();scope.cancel();super.onDestroy()}
}
