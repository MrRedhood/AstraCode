package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.protectedLeasePanel(){
    var lease by remember(run.workspace){mutableStateOf<ProtectedLease?>(null)}
    var ready by remember(run.workspace){mutableStateOf(false)}
    var name by remember(run.workspace){mutableStateOf("Vault working copy")}
    var minutes by remember(run.workspace){mutableIntStateOf(30)}
    var reviewed by remember(run.workspace){mutableStateOf<ProtectedLeaseResult?>(null)}
    var originalExists by remember(run.workspace){mutableStateOf(false)}
    var backlink by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace,run.active){
        if(!run.active)try{
            val state=withContext(Dispatchers.IO){Triple(ProtectedTextWorkspace(run.records).exists(),protectedLeaseRead(run.records),run.records.read(protectedLeaseBacklink)["origin"].orEmpty())}
            originalExists=state.first;lease=state.second;backlink=state.third;ready=true
        }catch(e:CancellationException){throw e}catch(_:Exception){report="Protected workspace lease journal unavailable; no copy was deleted."}
    }
    if(!ready||run.protectedLeaseAction==null)return
    if(backlink.isNotBlank()){Note("This is an unlocked PLAINTEXT working workspace. Save edits, stop commands and return to the protected origin for exact relock. Do not export sensitive content accidentally.");return}
    if(!originalExists)return
    SectionHeading("Unlock short-lived working copy")
    Note("Build/edit through one explicitly unlocked private managed workspace. While unlocked, ordinary text files are plaintext on this device; expiry is a reminder, not automatic deletion. Save and export/remove unsupported binary/generated files explicitly, stop commands, return to the protected origin and review relock. Relock writes the full exact supported text copy to the encrypted vault, verifies it and only then removes matching plaintext. No transparent filesystem encryption or secure-flash-erasure guarantee.")
    val current=lease
    if(current==null){
        OutlinedTextField(name,{name=it.take(80)},label={Text("Private working-copy name")},modifier=Modifier.fillMaxWidth(),enabled=idle,singleLine=true)
        choices(listOf("15 min","30 min","60 min"),"$minutes min"){minutes=it.substringBefore(' ').toInt()}
        operatingTask(AstraSystem.CORE,"Review and unlock working copy",name.isNotBlank()){
            check(!dirty()&&!pending&&latest?.invoke()?.privateProject==true)
            val count=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).paths().size}
            require(count>0)
            check(gate.review("Unlock temporary plaintext project?",name+"\n"+count+" encrypted text files will be copied into a new private managed workspace. They can be read by device build tools while unlocked. No inherited chat/AI context or approvals. Relock manually after editing; expiry does not delete work.","Unlock"))
            val result=requireNotNull(protectedLeaseAction).invoke(ProtectedLeaseRequest(workspace,ProtectedLeaseAction.UNLOCK,name,minutes=minutes))
            lease=result.lease;reviewed=null;result.summary
        }
        return
    }
    Note(current.name+" · "+current.phase+"\nReview relock by "+java.util.Date(current.expires)+
        if(System.currentTimeMillis()>current.expires)" (overdue; plaintext may remain)" else "")
    if(current.phase=="RESERVED"){
        operatingTask(AstraSystem.CORE,"Recover interrupted unlock registration"){
            check(gate.review("Recover pending working copy?",current.name+"\nExisting working files may be incomplete. Nothing is deleted; verify before relock.","Recover bookmark"))
            val result=requireNotNull(protectedLeaseAction).invoke(ProtectedLeaseRequest(workspace,ProtectedLeaseAction.RECOVER))
            lease=result.lease;reviewed=null;result.summary
        }
        return
    }
    if(current.phase=="SEALED")operatingTask(AstraSystem.CORE,"Recover incomplete plaintext cleanup without deletion"){
        check(gate.review("Recover remaining cleanup files?","The complete encrypted version is retained. Move any incomplete cleanup folder back into its recoverable managed workspace. Missing original files will be restored only without overwriting; changed data is preserved.","Recover"))
        val result=requireNotNull(protectedLeaseAction).invoke(ProtectedLeaseRequest(workspace,ProtectedLeaseAction.RECOVER))
        lease=result.lease;reviewed=null;result.summary
    }
    operatingTask(AstraSystem.CORE,"Inspect working copy before relocking"){
        check(!dirty()&&!pending)
        val result=requireNotNull(protectedLeaseAction).invoke(ProtectedLeaseRequest(workspace,ProtectedLeaseAction.REVIEW))
        reviewed=result;result.summary
    }
    reviewed?.let{plan->
        operatingTask(AstraSystem.CORE,"Review relock and remove verified plaintext"){
            check(!dirty()&&!pending)
            check(gate.review("Relock exact working copy?",plan.summary.take(9000)+"\nContent SHA-256 "+plan.digest+"\nOnly this exact supported text tree is sealed and verified before matching plaintext cleanup. New, binary, linked or changed data blocks cleanup. The existing encrypted copy and journal are retained on any interruption.","Relock"))
            val result=requireNotNull(protectedLeaseAction).invoke(ProtectedLeaseRequest(workspace,ProtectedLeaseAction.LOCK,reviewedDigest=plan.digest))
            lease=null;reviewed=null;result.summary
        }
    }
}
