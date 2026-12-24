package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

@Composable
internal fun Bench.portableCapsulePanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var label by remember(run.workspace){mutableStateOf("Portable project")}
    var pass by remember(run.workspace){mutableStateOf("")}
    var selected by remember(run.workspace){mutableStateOf("")}
    var local by remember(run.workspace){mutableStateOf<List<TimeMachineEntry>>(emptyList())}
    val context=run.app
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Export authenticated portable capsule"){
            val password=pass.toCharArray();pass=""
            val paths=selected.lines().map(String::trim).filter(String::isNotBlank)
            val bytes=try{makePortableCapsule(label,paths,password)}finally{password.fill('\u0000')}
            try{
                withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}
                    val copy=requireNotNull(context.contentResolver.openInputStream(uri)).use(::readPortableCapsule)
                    try{check(copy.contentEquals(bytes)){"Capsule document read-back mismatch"}}finally{copy.fill(0)}
                }
                "Encrypted capsule exported and byte-verified. No source or selected files changed."
            }finally{bytes.fill(0)}
        }
    }
    val import=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)actionFor(AstraSystem.CORE,"Inspect portable capsule"){
            val password=pass.toCharArray();pass=""
            val bytes=withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openInputStream(uri)).use(::readPortableCapsule)}
            val capsule=try{withContext(Dispatchers.IO){openPortableCapsule(bytes,password)}}finally{password.fill('\u0000');bytes.fill(0)}
            try{
                val info=TimeMachineEntry.decode(capsule.metadata.getValue("entry"))
                check(gate.review("Import inactive portable snapshot?",info.label+" · "+info.files+" eligible files\nRetained historical chats/configuration and bounded inactive selected artifacts. Does not replace current source or inherit permissions, credentials, execution state or signing keys.","Import snapshot"))
                val record=withContext(Dispatchers.IO){registerPortableCapsule(context,workspace,records,capsule)}
                local=withContext(Dispatchers.IO){listTimeMachine(records)}
                "Imported inactive snapshot "+record.label+". Reopen Astra Time Machine and restore to a new alternative workspace."
            }finally{capsule.encryptedSource.fill(0)}
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide AstraCapsule" else "AstraCapsule · portable encrypted project")}
    if(!open)return
    Note("Fresh eligible source/assets, retained historical chat/tasks, safe UI/configuration, inactive local workflows and portable skill/agent references. Optional selected artifact files (up to 3 MiB: safe small wheels/JAR/AAR/ZIP/APK/AAB or XML/JSON/text reports) are copied with SHA-256 and restored under capsule-artifacts/. No runtime installation or automatic external action. Source limits apply; not a full SDK or dependency mirror. Credentials and recognized secrets excluded by default. Unknown binary content is not comprehensively inspected.")
    OutlinedTextField(label,{label=it.take(60)},label={Text("Capsule label")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(pass,{pass=it.take(256)},label={Text("Capsule passphrase (12–256 characters)")},enabled=idle,singleLine=true,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
    OutlinedTextField(selected,{selected=it.take(2048)},label={Text("Optional exact workspace artifact paths, one per line")},enabled=idle,modifier=Modifier.fillMaxWidth(),maxLines=5)
    button("Export fresh .astra capsule",pass.length>=12&&label.isNotBlank()){export.launch(label.replace(Regex("[^A-Za-z0-9_-]"),"_")+".astra")}
    button("Import .astra snapshot",pass.length>=12){import.launch(arrayOf("*/*"))}
    if(local.isNotEmpty())Note("Imported snapshot is ready in Time Machine. Source stays unchanged until you choose new alternative.")
    operatingTask(AstraSystem.CORE,"Inspect restored capsule compatibility"){
        val info=withContext(Dispatchers.IO){records.read("capsule-compatibility")}
        if(info.isEmpty())"No capsule compatibility receipt in this workspace." else info.entries.joinToString("\n"){it.key+" · "+it.value}
    }
}
