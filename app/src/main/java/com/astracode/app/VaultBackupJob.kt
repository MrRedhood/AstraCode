package com.astracode.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

private const val VAULT_BACKGROUND_JOB=92761
internal const val vaultBackgroundSlot="vault-background-v1"
internal const val vaultDefaultWorkspace="private"
internal fun vaultBackgroundInfo(context:Context,minutes:Int):JobInfo{
    require(minutes in setOf(15,60,1440))
    return JobInfo.Builder(VAULT_BACKGROUND_JOB,ComponentName(context,VaultBackupJob::class.java))
        .setPeriodic(minutes*60_000L).setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true).build()
}
internal suspend fun setVaultBackground(context:Context,records:ProjectRecords,minutes:Int)=vaultCaptureMutex.withLock{
    require(minutes in setOf(0,15,60,1440))
    val scheduler=requireNotNull(context.getSystemService(JobScheduler::class.java))
    if(minutes==0){
        records.save(vaultBackgroundSlot,mapOf("minutes" to "0","phase" to "Disabled"))
        scheduler.cancel(VAULT_BACKGROUND_JOB)
    }else{
        require((records.read(vaultScheduleSlot)["minutes"]?.toIntOrNull()?:0)==0){"Disable open-page backup schedule first."}
        val old=records.read(vaultBackgroundSlot)
        records.save(vaultBackgroundSlot,mapOf("minutes" to minutes.toString(),"phase" to "Waiting for Android scheduler"))
        if(scheduler.schedule(vaultBackgroundInfo(context,minutes))!=JobScheduler.RESULT_SUCCESS){
            records.save(vaultBackgroundSlot,old)
            error("Android rejected this scheduled job.")
        }
    }
}
internal fun vaultBackgroundReadAllowed(prefs:SharedPreferences,workspace:String):Boolean =
    ChatTool.READ in availableTools(prefs,workspace,ChatTool.entries.filter{it!=ChatTool.INSTALL})

internal suspend fun runBackgroundVaultBackup(context:Context,root:File,workspace:String,prefs:SharedPreferences):String =
    withContext(Dispatchers.IO){
        val records=ProjectRecords(context,workspace)
        vaultCaptureMutex.withLock{
            val setting=records.read(vaultBackgroundSlot)
            val minutes=setting["minutes"]?.toIntOrNull()?:0
            if(minutes !in setOf(15,60,1440))return@withLock "Disabled"
            fun allowed()=vaultBackgroundReadAllowed(prefs,workspace)
            if(!allowed()){
                records.save(vaultBackgroundSlot,setting+mapOf("minutes" to "0","phase" to "Paused: read permission revoked"))
                return@withLock "Permission revoked"
            }
            require(root.isDirectory && root.canonicalFile==root.absoluteFile)
            try{
                val source=FileManagementSystem(root.toPath()).use{storage->
                    val first=projectSources(storage)
                    currentCoroutineContext().ensureActive()
                    val second=projectSources(storage)
                    check(first==second){"Saved files changed during backup."}
                    second
                }
                currentCoroutineContext().ensureActive()
                val current=records.read(vaultBackgroundSlot)
                check(current["minutes"]?.toIntOrNull()==minutes && allowed()){"Backup schedule or read permission changed."}
                val old=records.read(vaultRollingSlot)
                val next=appendVaultVersion(old,source,System.currentTimeMillis())
                if(next!=old)records.save(vaultRollingSlot,next)
                records.save(vaultBackgroundSlot,current+mapOf("phase" to if(next==old)"Unchanged" else "Captured","at" to System.currentTimeMillis().toString()))
                if(next==old)"Unchanged" else "Captured"
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                val current=records.read(vaultBackgroundSlot)
                if(current["minutes"]?.toIntOrNull()==minutes)records.save(vaultBackgroundSlot,current+mapOf("phase" to "Skipped: saved files unavailable or changed","at" to System.currentTimeMillis().toString()))
                "Skipped"
            }
        }
    }

/** Android owns the timing; no claim of execution during force-stop or reboot.
 * A scheduled job touches only this app's default private workspace. It does
 * not execute project scripts, contact a model, or alter project source. */
class VaultBackupJob:JobService(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var active:JobParameters?=null
    private var worker:Job?=null
    override fun onStartJob(params:JobParameters):Boolean{
        active=params
        worker=scope.launch{
            val prefs=getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
            var revoke=false
            try{
                val root=File(filesDir,"workspace")
                val result=runBackgroundVaultBackup(applicationContext,root,vaultDefaultWorkspace,prefs)
                revoke=result=="Permission revoked"
            }catch(e:CancellationException){throw e}
            catch(_:Exception){}
            finally{
                withContext(NonCancellable+Dispatchers.Main.immediate){
                    if(active===params){
                        active=null;worker=null
                        if(revoke)requireNotNull(getSystemService(JobScheduler::class.java)).cancel(VAULT_BACKGROUND_JOB)
                        jobFinished(params,false)
                    }
                }
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean{
        if(active===params){active=null;worker?.cancel();worker=null}
        return true
    }
    override fun onDestroy(){active=null;scope.cancel();super.onDestroy()}
}
