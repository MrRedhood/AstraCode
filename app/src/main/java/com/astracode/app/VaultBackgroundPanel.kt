package com.astracode.app

import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.backgroundVaultPanel(){
    if(run.workspace!=vaultDefaultWorkspace)return
    var settings by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var ready by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        while(isActive){
            try{settings=withContext(Dispatchers.IO){run.records.read(vaultBackgroundSlot)};ready=true}
            catch(e:CancellationException){throw e}catch(_:Exception){break}
            delay(30_000)
        }
    }
    SectionHeading("Android-scheduled private backups")
    Note("Only the default private workspace. Android JobScheduler runs read-only encrypted saved-text snapshots when storage and battery are not low. Timing is best effort, may be delayed by Doze or force-stop, and schedules do not persist across reboot. No terminal, model, network or source changes. Disable the open-page schedule before enabling this one.")
    if(!ready)return
    val minutes=settings["minutes"]?.toIntOrNull()?:0
    Note(settings["phase"].orEmpty()+(settings["at"]?.toLongOrNull()?.let{" · "+java.util.Date(it)}?:""))
    choices(listOf("Off","15 min","1 hour","Daily"),when(minutes){15->"15 min";60->"1 hour";1440->"Daily";else->"Off"}){choice->
        val next=when(choice){"15 min"->15;"1 hour"->60;"Daily"->1440;else->0}
        if(next!=minutes)actionFor(AstraSystem.CORE,"Configure Android-scheduled backups"){
            require(workspace==vaultDefaultWorkspace && latest?.invoke()?.privateProject==true)
            if(next>0){
                require(ChatTool.READ in enabled())
                check(gate.review("Enable best-effort Android backup schedule?","Every "+next+" minutes when Android permits. Encrypted eligible saved text snapshots, only the default private workspace. No network, shell or source modification.","Enable"))
            }
            settings=withContext(Dispatchers.IO){setVaultBackground(app,records,next);records.read(vaultBackgroundSlot)}
            if(next==0)"Android scheduled backups disabled." else "Android backup schedule registered."
        }
    }
}
