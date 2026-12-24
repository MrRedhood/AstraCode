package com.astracode.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

@Composable
internal fun Bench.credentialVaultPanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var aliases by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var alias by remember(run.workspace){mutableStateOf("")}
    var secret by remember(run.workspace){mutableStateOf("")}
    var chosen by remember(run.workspace){mutableStateOf("")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    DisposableEffect(run.workspace,open){onDispose{secret=""}}
    LaunchedEffect(run.workspace,open){
        if(open){
            loaded=false
            try{aliases=withContext(Dispatchers.IO){LocalCredentialVault(run.records).aliases()};loaded=true}
            catch(e:CancellationException){throw e}catch(_:Exception){report="Credential vault could not be opened."}
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide credential vault" else "AstraVault · local credentials")}
    if(!open)return
    Note("Workspace-scoped Android Keystore encrypted credential records. Values are not added to AI chat, build commands, source, workflows, backups or capsules. No automatic injection. Copy a named value only after local review; other apps or the OS may read clipboard contents.")
    if(!loaded)return
    OutlinedTextField(alias,{alias=it.take(48)},label={Text("Credential alias (not secret)")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(secret,{secret=it.take(4096)},label={Text("Credential value")},enabled=idle,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
    operatingTask(AstraSystem.CORE,"Store encrypted credential",runCatching{credentialAlias(alias);validCredentialValue(secret)}.isSuccess){
        require(latest?.invoke()?.privateProject==true)
        val name=credentialAlias(alias)
        val value=secret;secret=""
        val exists=withContext(Dispatchers.IO){name in LocalCredentialVault(records).aliases()}
        check(gate.review(if(exists)"Replace local encrypted credential?" else "Store local encrypted credential?",name+"\nValue is not displayed or sent. Local Android Keystore storage only.",if(exists)"Replace" else "Store"))
        aliases=withContext(Dispatchers.IO){LocalCredentialVault(records).apply{put(name,value,exists)}.aliases()}
        chosen=name
        "Credential stored locally."
    }
    aliases.forEach{name->FilterChip(chosen==name,{chosen=name},{Text(name)},enabled=idle)}
    if(chosen in aliases){
        operatingTask(AstraSystem.CORE,"Copy selected credential to device clipboard"){
            require(latest?.invoke()?.privateProject==true)
            val name=chosen
            check(gate.review("Copy credential to system clipboard?",name+"\nClipboard may be visible to other apps. Copy only if you intend to paste privately; no model or command receives the value.","Copy"))
            val value=withContext(Dispatchers.IO){LocalCredentialVault(records).get(name)}
            val clip=ClipData.newPlainText("AstraVault credential",value)
            clip.description.extras=PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
            requireNotNull(app.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
            "Copied selected value. Clear clipboard when done."
        }
        operatingTask(AstraSystem.CORE,"Remove selected encrypted credential"){
            val name=chosen
            check(gate.review("Remove local encrypted credential?",name+"\nOnly this vault entry will be removed. Existing project files and external accounts remain unchanged.","Remove"))
            aliases=withContext(Dispatchers.IO){LocalCredentialVault(records).apply{remove(name)}.aliases()}
            chosen=""
            "Credential removed from local vault."
        }
    }
}
