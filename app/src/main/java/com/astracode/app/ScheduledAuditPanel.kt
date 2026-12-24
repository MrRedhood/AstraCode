package com.astracode.app

import android.app.job.JobScheduler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.scheduledAuditPanel(){
    val context=run.app
    var saved by remember(run.workspace){mutableStateOf<ScheduledAuditSettings?>(null)}
    var receipt by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var charging by remember(run.workspace){mutableStateOf(true)}
    var registered by remember(run.workspace){mutableStateOf(false)}
    var available by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        available=withContext(Dispatchers.IO){runCatching{scheduledAuditRoot(context,run.workspace)}.isSuccess}
        if(!available)return@LaunchedEffect
        while(isActive){
            try{
                val result=withContext(Dispatchers.IO){
                    val config=ScheduledAuditSettings.decode(run.records.read(scheduledAuditSlot))
                    config to run.records.read(scheduledAuditReceipt)
                }
                saved=result.first;receipt=result.second
                if(result.first!=null)charging=result.first!!.charging
                registered=result.first?.let{requireNotNull(context.getSystemService(JobScheduler::class.java)).getPendingJob(it.job)?.extras?.getString("workspace")==run.workspace}?:false
            }catch(e:CancellationException){throw e}catch(_:Exception){break}
            delay(30_000L)
        }
    }
    if(!available)return
    SectionHeading("Android-scheduled offline quality checks")
    Note("Best-effort JobScheduler for default or named private workspaces. No shell commands or network. Checks saved eligible text for source changes, merge markers, bounded strict JSON validity, and exact duplicate content; suggests affected tests without executing them. Skips low RAM, battery saver, severe heat or insufficient storage. Battery/storage-not-low constraints and optional charging. Android can defer or cancel tasks; schedules may need renewal after reboot or force-stop.")
    Note(if(saved?.enabled==true&&registered)"Android schedule registered" else if(saved?.enabled==true)"Saved schedule not currently registered; enable again to resume." else "No background quality-check schedule")
    Row{Checkbox(charging,{charging=it},enabled=idle);Text("Run only while charging (applied at next scheduling review)")}
    choices(listOf("Off","15 min","1 hour","Daily"),when(if(saved?.enabled==true&&registered)saved?.minutes else 0){15->"15 min";60->"1 hour";1440->"Daily";else->"Off"}){choice->
        val value=when(choice){"15 min"->15;"1 hour"->60;"Daily"->1440;else->0}
        actionFor(AstraSystem.CORE,"Configure Android-scheduled local quality checks"){
            if(value>0){
                require(ChatTool.READ in enabled()&&latest?.invoke()?.privateProject==true)
                check(gate.review("Schedule local read-only quality checks?",
                    "Every "+value+" minutes when Android permits, charging only: "+charging+". Inspect saved eligible text locally and retain only hash/summary receipt. No command, source repair, model, API, network, release or deletion.","Schedule"))
            }
            saved=withContext(Dispatchers.IO){setScheduledAudit(context,workspace,value,charging)}
            registered=saved!=null
            if(value==0)"Background quality checks disabled." else "Local read-only quality schedule registered."
        }
    }
    if(receipt.isNotEmpty()){
        Note("Last attempt: "+receipt["lastAttempt"]?.toLongOrNull()?.let{java.util.Date(it)}+" · "+receipt["condition"].orEmpty())
        operatingTask(AstraSystem.CORE,"Open last encrypted audit receipt"){
            withContext(Dispatchers.IO){records.read(scheduledAuditReceipt)["report"]}?: "No completed safe audit report yet."
        }
    }
}
