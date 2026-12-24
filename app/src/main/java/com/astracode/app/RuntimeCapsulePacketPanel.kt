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
    data class Pick(val kind:RuntimePacketKind,val id:String,val version:String,val sha:String)
    var picks by remember(run.workspace){mutableStateOf<List<Pick>>(emptyList())}
    var capsuleLabel by remember(run.workspace){mutableStateOf("Portable project and runtime")}
    var capsulePaths by remember(run.workspace){mutableStateOf("")}
    var sourceOnly by remember(run.workspace){mutableStateOf(true)}
    var packetIndex by remember(run.workspace){mutableStateOf(0)}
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
    val combinedExport=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Export complete portable project with cache"){
            require(latest?.invoke()?.privateProject==true&&ChatTool.READ in enabled())
            val password=pass.toCharArray();pass=""
            val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.toPath(),"astra-combined-export-").toFile().canonicalFile}
            var source:ByteArray?=null
            try{
                val selected=picks.toList()
                require(selected.size in 1..4)
                val shell=TermuxShell.get(app)
                val prepared=withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    selected.map{item->prepareRuntimePacket(app,records,checkedRuntimePacketHome(app),shell.abi,item.kind,item.id,item.version,item.sha){operation.ensureActive()}}
                }
                require(prepared.sumOf{it.manifest.total}<=1024L*1024*1024)
                check(gate.review("Include these exact verified runtime caches?",
                    prepared.joinToString("\n"){it.manifest.kind.name+" · "+it.manifest.abi+" · "+it.manifest.files.size+" files · "+it.manifest.total+" bytes"}+"\nOnly verified cache packets, not arbitrary installed toolchains. No install, external action or private signing keys.","Include caches"))
                val bytes=makePortableCapsule(capsuleLabel,capsulePaths.lines().map(String::trim).filter(String::isNotBlank),password)
                source=bytes
                withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    val advertised=prepared.sumOf{it.manifest.total}
                    require(stage.usableSpace>advertised+96L*1024*1024){"Insufficient private temporary cache space"}
                    val packets=prepared.mapIndexed{index,item->
                        val file=File(stage,"packet-"+index)
                        Files.newOutputStream(file.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW).use{writeRuntimePacket(it,item.manifest,item.files,password){operation.ensureActive()}}
                        require(file.inputStream().use{readRuntimePacket(it,password){operation.ensureActive()}}==item.manifest)
                        file
                    }
                    val digest=java.security.MessageDigest.getInstance("SHA-256")
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{out->
                        java.security.DigestOutputStream(out,digest).use{writeCombinedCapsule(it,bytes,packets,password){operation.ensureActive()}}
                    }
                    val expected=digest.digest()
                    val actual=java.security.MessageDigest.getInstance("SHA-256")
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                        val buffer=ByteArray(64*1024);var size=0L
                        while(true){
                            operation.ensureActive();val n=input.read(buffer);if(n<0)break;require(n>0)
                            size+=n;require(size<=1100L*1024*1024)
                            actual.update(buffer,0,n)
                        }
                    }
                    require(java.security.MessageDigest.isEqual(expected,actual.digest())){"Combined capsule document read-back mismatch"}
                }
                "Single encrypted .astra project/cache archive exported and byte-verified. No cache or source modified."
            }finally{source?.fill(0);password.fill('\u0000');withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
        }
    }
    val combinedImport=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Inspect portable project and runtime capsule"){
            require(latest?.invoke()?.privateProject==true&&ChatTool.READ in enabled())
            val password=pass.toCharArray();pass=""
            val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.toPath(),"astra-combined-import-").toFile().canonicalFile}
            var envelope:CombinedCapsule?=null
            var capsule:PortableCapsule?=null
            try{
                val decoded=withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{readCombinedCapsule(it,stage,password){operation.ensureActive()}}
                }
                envelope=decoded
                val opened=withContext(Dispatchers.IO){openPortableCapsule(decoded.source,password)}
                capsule=opened
                val manifests=withContext(Dispatchers.IO){
                    val operation=currentCoroutineContext()
                    decoded.packets.map{file->file.inputStream().use{readRuntimePacket(it,password){operation.ensureActive()}}}
                }
                if(sourceOnly){
                    val info=TimeMachineEntry.decode(opened.metadata.getValue("entry"))
                    check(gate.review("Import inactive source from combined capsule?",
                        info.label+" · "+info.files+" eligible files\n"+manifests.joinToString("\n"){it.kind.name+" · "+it.abi+" · "+it.total+" bytes"}+
                        "\nAll packet authentication passed. This registers source only, with no cache adoption or install. Restore a new alternative, then reopen this same file to review each cache.","Import source snapshot"))
                    val record=withContext(Dispatchers.IO){registerPortableCapsule(app,workspace,records,opened)}
                    "Registered "+record.label+" in Time Machine. Restore a new alternative; then import cache packets separately from this same .astra file."
                }else{
                    val selected=manifests.getOrNull(packetIndex)?:error("Choose a packet index from 1 to "+manifests.size)
                    val payload=File(stage,"verified-cache").also{require(it.mkdir())}
                    val verified=withContext(Dispatchers.IO){
                        val operation=currentCoroutineContext()
                        decoded.packets[packetIndex].inputStream().use{readRuntimePacket(it,password,payload){operation.ensureActive()}}
                    }
                    require(selected==verified)
                    adoptRuntimePacket(payload,verified).also{imported=withContext(Dispatchers.IO){records.read("runtime-packet-gradle")}}
                }
            }finally{capsule?.encryptedSource?.fill(0);envelope?.source?.fill(0);password.fill('\u0000');withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide portable runtime cache packets" else "AstraCapsule · verified runtime cache packets")}
    if(!open)return
    Note("Single .astra archives can include project and up to four verified cache packets; standalone .astra-cache transfer also remains available. Stream authenticated exact APT dependency packs, matching Python wheel pools, selected verified cached Gradle archive, or supported pinned SDK archives. Up to 1 GiB total per packet (512 MiB each file), limited by device storage. No automatic install, credentials, installed arbitrary toolchains, or publisher authenticity claim. Receiving architecture and actual runtime/lock/baseline must match; separate installation review required.")
    choices(RuntimePacketKind.entries.map{it.name},kind.name){kind=RuntimePacketKind.valueOf(it);id=""}
    if(kind==RuntimePacketKind.GRADLE){
        OutlinedTextField(version,{version=it.take(30)},label={Text("Exact cached Gradle version")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(sha,{sha=it.take(64)},label={Text("Exact user-verified cached archive SHA-256")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    }else{
        options.forEach{(key,title)->FilterChip(id==key,{id=key},{Text(key.take(12)+" · "+title)},enabled=idle)}
        OutlinedTextField(id,{id=it.take(80)},label={Text("Exact existing cache ID or archive name")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    }
    OutlinedTextField(pass,{pass=it.take(256)},label={Text("Packet passphrase (12–256)")},enabled=idle,singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
    val validPick=if(kind==RuntimePacketKind.GRADLE)version.isNotBlank()&&sha.length==64 else id.isNotBlank()
    button("Add selected cache to combined .astra",validPick&&picks.size<4){
        val item=Pick(kind,id,version,sha);if(item !in picks)picks=picks+item
    }
    picks.forEach{item->Row{Text(item.kind.name+" · "+(if(item.kind==RuntimePacketKind.GRADLE)item.version else item.id).take(40),Modifier.weight(1f));TextButton({picks=picks-item},enabled=idle){Text("Remove")}}}
    Note("Combined project capsule: all selected caches share one authenticated envelope, at most 1 GiB cache contents total. Fresh project capture and cache export are separately reviewed. Import source first, restore new alternative, then choose each cache packet from this same file. Temporary private storage is required; no installation or automatic execution.")
    OutlinedTextField(capsuleLabel,{capsuleLabel=it.take(60)},label={Text("Combined capsule label")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(capsulePaths,{capsulePaths=it.take(2048)},label={Text("Optional exact project artifact paths, one per line")},enabled=idle,modifier=Modifier.fillMaxWidth(),maxLines=4)
    button("Export combined .astra project and caches",pass.length>=12&&picks.isNotEmpty()&&capsuleLabel.isNotBlank()){combinedExport.launch(capsuleLabel.replace(Regex("[^A-Za-z0-9_-]"),"_")+".astra")}
    choices(listOf("Source snapshot","One cache packet"),if(sourceOnly)"Source snapshot" else "One cache packet"){sourceOnly=it=="Source snapshot"}
    if(!sourceOnly)choices(listOf("1","2","3","4"),(packetIndex+1).toString()){packetIndex=it.toInt()-1}
    button("Import combined .astra",pass.length>=12){combinedImport.launch(arrayOf("*/*"))}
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
