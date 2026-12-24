package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

@Composable
internal fun Bench.runtimeCapsulePacketPanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var kind by remember(run.workspace){mutableStateOf(RuntimePacketKind.APT)}
    var id by remember(run.workspace){mutableStateOf("")}
    var version by remember(run.workspace){mutableStateOf("")}
    var sha by remember(run.workspace){mutableStateOf("")}
    var pass by remember(run.workspace){mutableStateOf("")}
    var options by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var imported by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    val context=run.app
    val label="astra-"+kind.name.lowercase()+".astra-cache"
    DisposableEffect(open,run.workspace){onDispose{pass=""}}
    LaunchedEffect(open,kind){
        if(open)try{
            options=withContext(Dispatchers.IO){
                when(kind){
                    RuntimePacketKind.APT->run.records.read("offline-runtime-packs").mapValues{OfflineRuntimePack.decode(it.value).packages.keys.sorted().joinToString().take(100)}
                    RuntimePacketKind.WHEEL->ProjectRecords(context,"astracode-shared-wheel-pool").read("receipts").mapValues{WheelPoolReceipt.decode(it.value).count.toString()+" wheels"}
                    RuntimePacketKind.SDK->pocketSdkComponents.associate{it.archiveName to "Pinned SDK archive"}
                    RuntimePacketKind.GRADLE->emptyMap()
                }
            }
            imported=withContext(Dispatchers.IO){run.records.read("runtime-packet-gradle")}
        }catch(e:CancellationException){throw e}catch(_:Exception){report="Runtime cache receipts unavailable."}
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Export verified runtime cache packet"){
            require(latest?.invoke()?.privateProject==true)
            val password=pass.toCharArray();pass=""
            try{
                val shell=TermuxShell.get(app)
                val actual=withContext(Dispatchers.IO){val operation=currentCoroutineContext();prepareRuntimePacket(app,records,checkedRuntimePacketHome(app),shell.abi,kind,id,version,sha){operation.ensureActive()}}
                check(gate.review("Export encrypted compatible runtime packet?",
                    actual.manifest.kind.name+" · "+actual.manifest.abi+" · "+actual.manifest.files.size+" files · "+actual.manifest.total+" bytes. Only exact verified public package cache or selected known tool archive. No project/account credentials, installed arbitrary runtime filesystem, or network.","Export packet"))
                withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{writeRuntimePacket(it,actual.manifest,actual.files,password){operation.ensureActive()}}
                    val verified=requireNotNull(context.contentResolver.openInputStream(uri)).use{readRuntimePacket(it,password){operation.ensureActive()}}
                    require(verified==actual.manifest){"Export read-back differs from verified manifest."}
                }
                "Authenticated runtime cache packet exported and streamed read-back verified. Pair with your encrypted project .astra capsule."
            }finally{password.fill('\u0000')}
        }
    }
    val input=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Import compatible runtime packet"){
            require(latest?.invoke()?.privateProject==true)
            val password=pass.toCharArray();pass=""
            val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.toPath(),"runtime-packet-").toFile().canonicalFile}
            try{
                val manifest=withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{readRuntimePacket(it,password,stage){operation.ensureActive()}}
                }
                val result=adoptRuntimePacket(stage,manifest)
                imported=withContext(Dispatchers.IO){records.read("runtime-packet-gradle")}
                result
            }finally{password.fill('\u0000');withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide portable runtime cache packets" else "AstraCapsule · verified runtime cache packets")}
    if(!open)return
    Note("Companion .astra-cache archives pair with the source .astra capsule. Stream authenticated exact APT dependency packs, matching Python wheel pools, selected verified cached Gradle archive, or supported pinned SDK archives. Up to 1 GiB total per packet (512 MiB each file), limited by device storage. No automatic install, credentials, installed arbitrary toolchains, or publisher authenticity claim. Receiving architecture and actual runtime/lock/baseline must match; separate installation review required.")
    choices(RuntimePacketKind.entries.map{it.name},kind.name){kind=RuntimePacketKind.valueOf(it);id=""}
    if(kind==RuntimePacketKind.GRADLE){
        OutlinedTextField(version,{version=it.take(30)},label={Text("Exact cached Gradle version")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(sha,{sha=it.take(64)},label={Text("Exact user-verified cached archive SHA-256")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    }else{
        options.forEach{(key,title)->FilterChip(id==key,{id=key},{Text(key.take(12)+" · "+title)},enabled=idle)}
        OutlinedTextField(id,{id=it.take(80)},label={Text("Exact existing cache ID or archive name")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    }
    OutlinedTextField(pass,{pass=it.take(256)},label={Text("Packet passphrase (12–256)")},enabled=idle,singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
    button("Export verified .astra-cache packet",pass.length>=12&&(if(kind==RuntimePacketKind.GRADLE)version.isNotBlank()&&sha.length==64 else id.isNotBlank())){export.launch(label)}
    button("Import encrypted cache packet",pass.length>=12){input.launch(arrayOf("*/*"))}
    imported.forEach{(hash,v)->
        operatingTask(AstraSystem.CORE,"Review install imported Gradle "+v){
            require(hash.matches(Regex("[a-f0-9]{64}")))
            val home=checkedRuntimePacketHome(app)
            val archive=File(pocketPrivateDirectory(home,".astra-gradle/archives",false),hash+".zip")
            check(gate.review("Install exact locally cached Gradle distribution?","Version "+v+" · SHA-256 "+hash+"\nVerify and extract into a fresh private toolchain directory. No network. Existing distributions will not be overwritten. Archive checksum is not independent publisher authentication.","Install"))
            val installed=withContext(Dispatchers.IO){installPocketGradleArchive(home,archive,v,hash)}
            "Verified local Gradle distribution installed. Inspect and select it in Local compiler manager."
        }
    }
}
