package com.astracode.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.pocketResourcePanel(){
    var opened by remember{mutableStateOf(false)}
    var sample by remember{mutableStateOf<PocketResourceSample?>(null)}
    var cpu by remember{mutableStateOf<Double?>(null)}
    var failure by remember{mutableStateOf(false)}
    var low by remember(run.workspace){mutableStateOf(pocketLowMemoryEnabled(run.prefs,run.workspace))}
    val profileLow=experienceProfileLow(rememberAstraExperience().profile)
    OutlinedButton({opened=!opened}){Text(if(opened)"Hide device resource dashboard" else "Device resource dashboard")}
    if(!opened)return
    LaunchedEffect(run,opened){
        while(true){
            val result=withContext(Dispatchers.IO){runCatching{pocketResourceSample(run.app)}}
            result.onSuccess{next->cpu=sample?.let{pocketAppCpuPercent(it,next)};sample=next;failure=false}.onFailure{failure=true}
            delay(2500)
        }
    }
    if(failure)Note("Resource sample unavailable; prior readings are not current.")
    sample?.let{s->
        val allocation=pocketBuildAllocation(s,low||profileLow)
        Note("RAM available "+s.availableMiB+" / "+s.totalMiB+" MiB · CPU cores "+s.cores+
            "\nApp PSS "+s.appPssKiB/1024+" MiB · app process CPU "+(cpu?.let{String.format(java.util.Locale.ROOT,"%.1f%% of core capacity",it)}?:"sampling")+
            "\nApp storage available "+s.storageFreeMiB+" / "+s.storageTotalMiB+" MiB · Battery "+(s.battery?.let{"$it%"}?:"unknown")+
            (if(s.charging)" · charging" else "")+(if(s.saver)" · Battery Saver" else "")+
            "\nAndroid thermal status "+(s.thermal?.toString()?:"unavailable before API 29")+
            "\nOffline build policy: "+allocation.workers+" worker(s), "+allocation.heapMiB+" MiB optional low-mode heap · "+allocation.reason+
            (allocation.blocked?.let{"\nBuild blocked: $it"}?:""))
    }
    Note("CPU and PSS refer to the app process, not total system or child process CPU. OS memory allocation remains Android's responsibility. No network or model call.")
    if(profileLow)Note("Active Performance/Battery experience profile also applies reduced limits.")
    task(if(low)"Disable manual low-memory build mode" else "Enable manual low-memory build mode"){
        val next=!low
        prefs.edit().putBoolean(pocketLowMemoryPreference(workspace),next).apply()
        low=next
        "Low-memory profile saved locally. New editor admissions, new terminal sessions, comparisons and Pocket builds use smaller limits. Existing unsaved buffers and active shell are preserved."
    }
    task("Analyze current project storage"){
        authorize(ChatTool.READ,"Inspect project file sizes locally without reading content.")
        val root=projectRoot()
        val scanned=withContext(Dispatchers.IO){inspectPocketStorage(root)}
        buildString{
            appendLine(if(scanned.complete)"Bounded project storage scan completed." else "Partial project scan; limits or unreadable paths encountered.")
            scanned.groups.toList().sortedByDescending{it.second.bytes}.forEach{(name,group)->
                appendLine(name+": "+group.bytes+" bytes · "+group.files+" files")
            }
            appendLine("Candidate generated output older than 30 days: "+scanned.oldGeneratedBytes+" bytes.")
            appendLine("Skipped links/unreadable entries: "+scanned.skipped)
            appendLine("No files deleted. Old generated output can still be valuable; review existing cache cleanup tools.")
        }
    }
}
