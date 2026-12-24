package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.installedFormatterPanel(){
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var current by remember(run.workspace){mutableStateOf<InstalledFormatter?>(null)}
    var tool by remember(run.workspace){mutableStateOf("shfmt")}
    var path by remember(run.workspace){mutableStateOf("")}
    var sha by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{
            current=withContext(Dispatchers.IO){InstalledFormatter.decode(run.records.read(installedFormatterSlot))}
            current?.let{tool=it.tool;path=it.path;sha=it.sha};loaded=true
        }catch(e:CancellationException){throw e}catch(_:Exception){report="Installed formatter setting unavailable."}
    }
    SectionHeading("Installed local formatter")
    Note("Optional shell (.sh/.bash) or Go (.go) formatting on editor save. Native shfmt/gofmt must already be installed and runnable. One exact source path and observed executable SHA-256 are approved; no arbitrary argv, project scripts, install or API requests. Native code must be trusted; temporary input and minimal environment are not a security sandbox. Changing executable or permissions skips automatic formatting.")
    if(!loaded)return
    Note(current?.let{"Configured: "+it.tool+" · "+it.path+" · "+it.sha.take(16)}?:"No installed formatter enabled.")
    choices(listOf("shfmt","gofmt"),tool){tool=it;sha=""}
    OutlinedTextField(path,{path=it.take(512)},label={Text("Exact saved source path")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    operatingTask(AstraSystem.CORE,"Inspect installed native formatter"){
        require(latest?.invoke()?.privateProject==true)
        val inspected=withContext(Dispatchers.IO){installedFormatterBinary(app,tool)}
        sha=inspected.second
        tool+" · "+sha+"\nOnly approve if you trust this installed binary and its runtime dependencies."
    }
    operatingTask(AstraSystem.CORE,"Review exact formatter scope",sha.length==64&&path.isNotBlank()){
        require(latest?.invoke()?.privateProject==true&&!dirty()&&!pending&&installedFormatterAllowed(prefs,workspace))
        val config=InstalledFormatter(tool,path,sha).also{it.encode()}
        authorize(ChatTool.READ,"Read selected formatter source path")
        check(withContext(Dispatchers.IO){projectText(storage,config.path)}!=null)
        val inspected=withContext(Dispatchers.IO){installedFormatterBinary(app,config.tool)}
        require(inspected.second==config.sha)
        check(gate.review("Enable exact installed formatter on save?",
            config.tool+" · SHA-256 "+config.sha+"\nExact file: "+config.path+"\nArguments: "+
            (if(config.tool=="shfmt")"-i 2 -ln bash <private temp .sh>" else "<private temp .go>")+
            "\nOnly selected saved source is copied to temporary private input and stdout applied if successful and source remains unchanged. Native executable and linked libraries are trusted, not sandboxed. No tool installation or network is initiated. Automatic terminal permission and Plan mode checked each save. Disable anytime.","Enable"))
        require(installedFormatterAllowed(prefs,workspace)&&withContext(Dispatchers.IO){installedFormatterBinary(app,config.tool)}==inspected)
        withContext(Dispatchers.IO){records.save(installedFormatterSlot,config.encode())}
        current=config
        "Exact local formatter scope enabled."
    }
    operatingTask(AstraSystem.CORE,"Disable installed formatter",current!=null){
        withContext(Dispatchers.IO){records.save(installedFormatterSlot,emptyMap())}
        current=null
        "Installed format-on-save disabled."
    }
}
