package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

@Composable
internal fun Bench.vaultHistoryPanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var schedule by remember(run.workspace){mutableStateOf(0)}
    var scheduleLoaded by remember(run.workspace){mutableStateOf(false)}
    var versions by remember(run.workspace){mutableStateOf<List<VaultVersion>>(emptyList())}
    var chosen by remember(run.workspace){mutableStateOf<Long?>(null)}
    var path by remember(run.workspace){mutableStateOf("")}
    var change by remember(run.workspace){mutableStateOf<Revision?>(null)}
    var duplicates by remember(run.workspace){mutableStateOf<List<VaultDuplicate>>(emptyList())}
    val currentSchedule=schedule
    val pageOwner=rememberCoroutineScope()
    LaunchedEffect(run.workspace){
        try{
            val loaded=withContext(Dispatchers.IO){
                run.records.read(vaultScheduleSlot) to decodeVaultHistory(run.records.read(vaultRollingSlot))
            }
            schedule=loaded.first["minutes"]?.toIntOrNull()?.takeIf{it in setOf(15,60,1440)}?:0
            versions=loaded.second
            scheduleLoaded=true
        }catch(e:CancellationException){throw e}catch(e:Exception){report="Vault records unavailable: "+cleaned(e.message.orEmpty()).take(180)}
    }
    fun capture(automatic:Boolean){
        val title=if(automatic)"Scheduled local backup" else "Capture local file history"
        val work:suspend DevelopmentRun.()->String = {
            require(vaultReadAllowed(latest?.invoke()?.privateProject==true,ChatTool.READ in enabled(),dirty(),pending)){ "Use a saved private project with project read enabled" }
            if(!automatic) authorize(ChatTool.READ,"Capture eligible saved project text into encrypted local history")
            val result=vaultCaptureMutex.withLock {
            val first=readSources()
            check(!dirty() && !pending)
            val confirm=readSources()
            check(first==confirm && vaultReadAllowed(latest?.invoke()?.privateProject==true,ChatTool.READ in enabled(),dirty(),pending)){"Saved source changed during capture; try again later"}
            withContext(Dispatchers.IO){
                currentCoroutineContext().ensureActive()
                val settings=records.read(vaultScheduleSlot)
                if(automatic)check(settings["minutes"]?.toIntOrNull()==currentSchedule&&currentSchedule>0&&(records.read(vaultBackgroundSlot)["minutes"]?.toIntOrNull()?:0)==0){"Backup schedule changed"}
                val old=records.read(vaultRollingSlot)
                val new=appendVaultVersion(old,confirm,System.currentTimeMillis())
                if(new!=old)records.save(vaultRollingSlot,new)
                records.save(vaultScheduleSlot,settings+("last" to System.currentTimeMillis().toString()))
                Triple(decodeVaultHistory(new),new!=old,confirm.size)
            }
            }
            versions=result.first
            if(result.second)"Encrypted local backup captured: "+result.third+" eligible files." else "Eligible files unchanged; no duplicate backup written."
        }
        if(automatic)run.launchSystem(pageOwner,title,AstraSystem.CORE){report=work()}
        else actionFor(AstraSystem.CORE,title,work)
    }
    // A foreground-only opt-in schedule runs solely while this Workbench page
    // is composed. No WorkManager or Android process-survival claim.
    LaunchedEffect(run.workspace,currentSchedule,scheduleLoaded){
        if(!scheduleLoaded || currentSchedule==0)return@LaunchedEffect
        while(isActive){
            delay(60_000L)
            if(!idle || !vaultReadAllowed(run.latest?.invoke()?.privateProject==true,ChatTool.READ in run.enabled(),run.dirty(),run.pending))continue
            val saved=try{withContext(Dispatchers.IO){run.records.read(vaultScheduleSlot)}}catch(e:CancellationException){throw e}catch(e:Exception){break}
            if(saved["minutes"]?.toIntOrNull()!=currentSchedule)break
            if(withContext(Dispatchers.IO){(run.records.read(vaultBackgroundSlot)["minutes"]?.toIntOrNull()?:0)!=0})continue
            if(vaultDue(saved["last"]?.toLongOrNull(),System.currentTimeMillis(),currentSchedule))capture(true)
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide AstraVault" else "AstraVault · local history")}
    if(!open)return
    Note("Encrypted rolling text history (up to three captures, 2 MiB eligible text each). Protected, binary, large, and unrecognized files are excluded. No network or API. Automatic capture runs only while Snapshots is open, idle, and project is saved.")
    if(!scheduleLoaded){Note("Loading local history…");return}
    Note(if(schedule==0)"Scheduled capture off" else "Scheduled capture every "+schedule+" minutes while this page is open")
    choices(listOf("Off","15 min","1 hour","Daily"),when(schedule){15->"15 min";60->"1 hour";1440->"Daily";else->"Off"}){choice->
        val desired=when(choice){ "15 min"->15;"1 hour"->60;"Daily"->1440;else->0 }
        if(desired!=schedule)actionFor(AstraSystem.CORE,"Configure local snapshot schedule"){
            if(desired!=0){
                require(ChatTool.READ in enabled())
                check(latest?.invoke()?.privateProject==true)
                check(gate.review("Enable automatic encrypted local backup?","Eligible saved text is copied into local encrypted rolling history every "+desired+" minutes while the Snapshots page is open and idle. No network or changes to project files. Older history may roll out.","Enable"))
            }
            vaultCaptureMutex.withLock{withContext(Dispatchers.IO){
                if(desired>0)check((records.read(vaultBackgroundSlot)["minutes"]?.toIntOrNull()?:0)==0){"Disable Android-scheduled backups first."}
                val old=records.read(vaultScheduleSlot)
                records.save(vaultScheduleSlot,old+("minutes" to desired.toString()))
            }}
            schedule=desired
            if(desired==0)"Scheduled backup disabled." else "Foreground backup schedule enabled."
        }
    }
    backgroundVaultPanel()
    LaunchedEffect(run.workspace,open){if(open)while(isActive){
        delay(30_000)
        if(!run.active)try{versions=withContext(Dispatchers.IO){vaultCaptureMutex.withLock{decodeVaultHistory(run.records.read(vaultRollingSlot))}}}
        catch(e:CancellationException){throw e}catch(_:Exception){break}
    }}
    button("Capture eligible files now"){capture(false)}
    versions.forEach{version->
        FilterChip(chosen==version.created,{chosen=version.created;change=null;path=""},{Text(java.util.Date(version.created).toString()+" · "+version.sources.size+" files")},enabled=idle)
    }
    val selected=versions.firstOrNull{it.created==chosen}
    if(selected!=null){
        OutlinedTextField(path,{path=it.take(512);change=null},label={Text("Exact saved file path")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth().heightIn(max=160.dp).verticalScroll(rememberScrollState())){
            selected.sources.keys.filter{it.contains(path,true)}.sorted().take(20).forEach{file->
                TextButton({path=file;change=null},enabled=idle){Text(file)}
            }
        }
        operatingTask(AstraSystem.CORE,"Preview selected version",path in selected.sources){
            authorize(ChatTool.READ,"Read current saved file "+path)
            check(!dirty())
            val current=withContext(Dispatchers.IO){projectText(storage,path)}
            change=vaultVersionRestore(path,current,selected)
            change?.diff()?:"Saved file already matches selected version."
        }
        change?.let{revision->
            operatingTask(AstraSystem.CORE,"Review and restore this file"){
                check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                val retained=withContext(Dispatchers.IO){decodeVaultHistory(records.read(vaultRollingSlot))}
                val exact=retained.firstOrNull{it.created==selected.created}?:error("Selected backup rolled out")
                check(exact.sources[revision.path]==revision.after)
                check(gate.review("Restore one historical file?",revision.diff(),"Restore"))
                checkpoint()
                applyBatch(listOf(revision),true)
                change=null
                "File restored; other files unchanged."
            }
        }
    }
    operatingTask(AstraSystem.CORE,"Find exact duplicate text and asset files"){
        require(latest?.invoke()?.privateProject==true&&!dirty()&&!pending)
        authorize(ChatTool.READ,"Compare eligible saved file bytes locally")
        val result=withContext(Dispatchers.IO){
            val operation=currentCoroutineContext()
            scanVaultDuplicateAssets(projectRoot()){operation.ensureActive()}
        }
        check(latest?.invoke()?.privateProject==true&&!dirty()&&!pending&&ChatTool.READ in enabled())
        duplicates=result.groups
        "Inspected "+result.inspected+" eligible files"+(if(result.bounded)" · scan limit reached; report incomplete" else "")+
            "\n"+(if(duplicates.isEmpty())"No non-empty exact matches found." else duplicates.take(50).joinToString("\n"){it.paths.joinToString(" ↔ ")+" · candidate "+it.candidateBytes+" bytes"})
    }
    if(duplicates.isNotEmpty())Note("Exact bytes can still be needed under multiple paths. Known image/audio/font signatures and bounded eligible text only; not a complete binary secret scan. Hidden, cache and signing paths skipped. Review manually; no automatic merge or deletion.")
}
