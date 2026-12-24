package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun Bench.protectedTextWorkspacePanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var existing by remember(run.workspace){mutableStateOf(false)}
    var activeLease by remember(run.workspace){mutableStateOf<ProtectedLease?>(null)}
    var paths by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf("")}
    var newPath by remember(run.workspace){mutableStateOf("")}
    var saved by remember(run.workspace){mutableStateOf<String?>(null)}
    var draft by remember(run.workspace){mutableStateOf("")}
    var visible by remember(run.workspace){mutableStateOf(false)}
    var exportName by remember(run.workspace){mutableStateOf("vault-export")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    DisposableEffect(run.workspace,open){onDispose{saved=null;draft="";visible=false}}
    LaunchedEffect(run.workspace,open,run.active){
        if(open){
            loaded=false
            try{
                val result=withContext(Dispatchers.IO){ProtectedTextWorkspace(run.records).let{Triple(it.exists(),it.paths(),protectedLeaseRead(run.records))}}
                existing=result.first;paths=result.second;activeLease=result.third;loaded=true
            }catch(e:CancellationException){throw e}catch(_:Exception){report="Protected text workspace unavailable"}
        }
    }
    OutlinedButton({open=!open},enabled=idle && !(selected.isNotBlank()&&saved!=draft)){Text(if(open)"Hide protected text workspace" else "AstraVault · encrypted working documents")}
    if(!open)return
    Note("An independent, local Android Keystore encrypted text workspace. Read/edit up to 4 MiB text inside this vault; no ordinary filesystem path, terminal, AI access or compilation while sealed. Import copies ordinary saved files, leaving original plaintext unchanged. Explicit export of eligible nonsecret text creates a new ordinary folder. This is not transparent encryption of the active project or device disk.")
    if(!loaded)return
    if(activeLease!=null){Note("A plaintext working copy is currently unlocked. Return to the protected lease panel and relock before editing protected originals.");return}
    if(!existing){
        operatingTask(AstraSystem.CORE,"Create empty protected workspace"){
            require(latest?.invoke()?.privateProject==true)
            withContext(Dispatchers.IO){ProtectedTextWorkspace(records).create()}
            existing=true;paths=emptyList();"Encrypted text workspace created."
        }
        operatingTask(AstraSystem.CORE,"Copy eligible saved source to protected workspace"){
            require(latest?.invoke()?.privateProject==true)
            authorize(ChatTool.READ,"Copy eligible saved files into encrypted text workspace")
            check(!dirty()&&!pending)
            check(gate.review("Create encrypted copy of eligible project source?","The original remains ordinary plaintext and unchanged. Copy excludes unsupported/protected/binary/generated files. The vault is not a build working directory.","Copy"))
            val files=readSources()
            withContext(Dispatchers.IO){ProtectedTextWorkspace(records).create(files)}
            existing=true;paths=files.keys.sorted();"Protected copies created; original source unchanged."
        }
        return
    }
    val changed=saved!=draft && selected.isNotBlank()
    Column(Modifier.fillMaxWidth().heightIn(max=180.dp).verticalScroll(rememberScrollState())){
        paths.take(100).forEach{path->
            TextButton({actionFor(AstraSystem.CORE,"Open protected document"){
                require(latest?.invoke()?.privateProject==true)
                selected=path
                saved=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).read(path)}
                draft=saved.orEmpty();visible=false
                "Protected document opened locally."
            }},enabled=idle&&!changed){Text(path)}
        }
        if(paths.size>100)Note("First 100 paths shown. Enter exact path below to open another document.")
    }
    OutlinedTextField(newPath,{newPath=it.take(200)},label={Text("Exact protected path")},modifier=Modifier.fillMaxWidth(),enabled=idle&&!changed,singleLine=true)
    operatingTask(AstraSystem.CORE,"Open or create protected document",!changed&&runCatching{protectedWorkspacePath(newPath)}.isSuccess){
        selected=protectedWorkspacePath(newPath)
        saved=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).read(selected)}
        draft=saved.orEmpty();visible=false
        "Opened local protected draft."
    }
    if(selected.isNotBlank()){
        Text(selected)
        TextButton({visible=!visible},enabled=idle){Text(if(visible)"Mask document" else "Reveal for local editing")}
        OutlinedTextField(draft,{draft=it.take(524288)},modifier=Modifier.fillMaxWidth().heightIn(min=160.dp,max=280.dp),
            label={Text("Protected text")},enabled=idle&&visible,visualTransformation=if(visible)androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation())
        operatingTask(AstraSystem.CORE,"Save encrypted text",changed){
            val path=selected;val expected=saved;val content=draft
            paths=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).apply{save(path,expected,content)}.paths()}
            saved=content;visible=false
            "Protected document saved encrypted."
        }
        button("Discard unsaved protected draft",changed){draft=saved.orEmpty();if(saved==null)selected="";visible=false}
        if(saved!=null&&!changed){
            operatingTask(AstraSystem.CORE,"Remove selected protected file"){
                val path=selected;val before=saved
                check(gate.review("Remove encrypted document?",path+"\nOnly the selected stored document is removed.","Remove"))
                paths=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).apply{save(path,before,null)}.paths()}
                selected="";saved=null;draft="";visible=false
                "Protected document removed."
            }
        }
    }
    OutlinedTextField(exportName,{exportName=it.take(60)},label={Text("New ordinary plaintext folder")},enabled=idle&&!changed,modifier=Modifier.fillMaxWidth())
    operatingTask(AstraSystem.CORE,"Review export of eligible plaintext copy",!changed&&exportName.matches(Regex("[A-Za-z0-9_-]{1,60}"))){
        check(!dirty()&&!pending&&!prefs.getBoolean("chat-plan-$workspace",false))
        val files=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).plainExport(exportName)}
        check(!storage.exists(exportName))
        check(gate.review("Export ordinary unencrypted files?",files.keys.take(15).joinToString("\n")+
            "\n"+files.size+" eligible nonsecret files will be written into a new ordinary directory. The encrypted originals stay in the vault. Continue only if you want a plaintext build copy.","Export plaintext"))
        makeFiles(files)
        "Plaintext project copy created; protected source remains encrypted."
    }
}
