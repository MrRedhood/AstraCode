package com.astracode.app
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.remoteDevelopmentPage(){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var host by rememberSaveable(run.workspace){mutableStateOf(cfg["remote-dev-host"].orEmpty())}
    var name by rememberSaveable(run.workspace){mutableStateOf(cfg["remote-dev-name"].orEmpty())}
    var path by rememberSaveable(run.workspace){mutableStateOf("")}
    var receiptText by rememberSaveable(run.workspace){mutableStateOf("")}
    var receiptHash by rememberSaveable(run.workspace){mutableStateOf("")}
    var receiptPath by rememberSaveable(run.workspace){mutableStateOf("")}
    var draft by rememberSaveable(run.workspace){mutableStateOf("")}
    var line by remember(run.workspace){mutableStateOf("")}
    fun clearReceipt(){receiptText="";receiptHash="";receiptPath="";draft=""}
    val edited=receiptHash.isNotBlank()&&draft!=receiptText
    val target=runCatching{RemoteDevTarget(host.trim(),name.trim())}.getOrNull()
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide remote workspace and terminal" else "Remote workspace and reconnectable terminal")}
    if(!open)return
    Note("Authorized Linux SSH host only, with preconfigured key and known host key. Requires tar, coreutils, flock and tmux. Create independent remote workspace, edit bounded saved text and run a persistent remote shell. No port forwarding, password entry, automatic reconnect commands or remote deletion. Remote host/kernel and data access are trusted, not a sandbox.")
    OutlinedTextField(host,{if(host!=it){clearReceipt();host=it.take(180)}},label={Text("SSH alias or user@host")},enabled=idle&&!edited)
    OutlinedTextField(name,{if(name!=it){clearReceipt();name=it.take(32)}},label={Text("Remote workspace name")},enabled=idle&&!edited)
    if(target==null)return
    Note(target.label)
    operatingTask(AstraSystem.CLOUD,"Review and create remote workspace",!edited){
        val result=createRemoteDevelopmentWorkspace(target)
        configureBench(mapOf("remote-dev-host" to host.trim(),"remote-dev-name" to name.trim()))
        result
    }
    operatingTask(AstraSystem.CLOUD,"Review and list remote source"){
        require(ChatTool.READ in enabled() && ChatTool.TERMINAL in enabled())
        check(gate.review("List remote workspace?",target.label+"\nBounded remote file names only, no contents or modifications.","List"))
        val result=commandOnline(target.ssh(remoteWorkspaceList(target)),privateOutput=true);require(result.ok)
        configureBench(mapOf("remote-dev-host" to host.trim(),"remote-dev-name" to name.trim()))
        result.text
    }
    OutlinedTextField(path,{if(path!=it){clearReceipt();path=it.take(240)}},label={Text("Remote relative source path")},enabled=idle&&!edited)
    operatingTask(AstraSystem.CLOUD,"Review and read remote file",!edited&&path.isNotBlank()){
        val receipt=readRemoteDevelopmentSource(target,path)
        receiptText=receipt.text;receiptHash=receipt.sha;receiptPath=receipt.path;draft=receipt.text
        configureBench(mapOf("remote-dev-host" to host.trim(),"remote-dev-name" to name.trim()))
        "Read remote source "+receipt.path+" · SHA "+receipt.sha
    }
    if(receiptHash.isNotBlank()){
        Note("Remote source draft · "+receiptPath+" · "+receiptHash.take(12)+(if(edited)" · unsaved" else " · read-only baseline"))
        OutlinedTextField(draft,{if(it.toByteArray().size<=32768)draft=it},modifier=Modifier.fillMaxWidth().heightIn(min=120.dp,max=240.dp),label={Text("Remote source draft")},enabled=idle)
        operatingTask(AstraSystem.CLOUD,"Review and save remote draft",edited && path==receiptPath){
            val receipt=saveRemoteDevelopmentSource(target,RemoteSourceReceipt(receiptPath,receiptText,receiptHash),draft)
            receiptText=receipt.text;receiptHash=receipt.sha;draft=receipt.text
            "Verified remote write "+receipt.sha
        }
        operatingTask(AstraSystem.CLOUD,"Review and pull saved remote source locally",!edited){
            require(ChatTool.WRITE in enabled() || ChatTool.CREATE in enabled())
            val exact=readRemoteDevelopmentSource(target,receiptPath)
            val previous=withContext(Dispatchers.IO){projectText(storage,exact.path)}
            require((if(previous==null)ChatTool.CREATE else ChatTool.WRITE) in enabled())
            if(previous!=exact.text){
                check(gate.review("Apply remote source to local project?",Revision(exact.path,previous,exact.text).diff(),"Apply locally"))
                checkpoint();applyBatch(listOf(Revision(exact.path,previous,exact.text)),true)
            }
            receiptText=exact.text;receiptHash=exact.sha;draft=exact.text
            "Local source matches reviewed remote file."
        }
        TextButton({clearReceipt()},enabled=idle&&!edited){Text("Close remote file")}
        if(edited)operatingTask(AstraSystem.CLOUD,"Discard unsaved remote draft"){
            check(gate.review("Discard remote draft?","Only the local unsaved draft is reset, remote file unchanged.","Discard"))
            draft=receiptText;"Draft reset."
        }
    }
    SectionHeading("Persistent SSH terminal")
    Note("tmux session "+target.session+" lives remotely after disconnect. New sessions start a clean interactive POSIX shell and wait for its visible prompt; existing sessions are not restarted or probed. Commands sent as exact text into first pane plus Enter; a successful send does not mean the remote command succeeded. Refresh pane to inspect output. Never automatically resends on interruption.")
    operatingTask(AstraSystem.CLOUD,"Review start or reconnect terminal"){
        check(gate.review("Start or reconnect remote terminal?",target.label+"\nSession "+target.session+" · start only if absent, preserve existing session.","Connect"))
        val result=commandOnline(target.ssh(remoteSessionStart(target)),privateOutput=true)
        require(result.ok&&"ASTRA_SESSION_READY" in result.text)
        configureBench(mapOf("remote-dev-host" to host.trim(),"remote-dev-name" to name.trim()))
        "Remote session verified available; capture output to inspect it."
    }
    OutlinedTextField(line,{line=it.take(2000)},label={Text("Exact command or interactive input")},enabled=idle,singleLine=true)
    operatingTask(AstraSystem.CLOUD,"Review and send one terminal line",line.isNotBlank()){
        val exact=line
        check(gate.review("Send line to remote terminal?",target.label+"\nSession "+target.session+"\n"+exact+"\nMay modify remote data or use network. No retry.","Send line"))
        val result=commandOnline(target.ssh(remoteSessionSend(target,exact)),privateOutput=true);require(result.ok)
        line="";"Line delivered; remote command outcome not yet verified."
    }
    operatingTask(AstraSystem.CLOUD,"Review and capture terminal pane"){
        check(gate.review("Read remote terminal output?",target.label+"\nLast 120 pane lines, local redacted results only.","Capture"))
        val result=commandOnline(target.ssh(remoteSessionCapture(target)),privateOutput=true);require(result.ok)
        result.text
    }
    operatingTask(AstraSystem.CLOUD,"Review stop remote session"){
        check(gate.review("Stop selected remote terminal?",target.label+"\nOnly "+target.session+" session, may terminate running commands; files remain.","Stop session"))
        val result=commandOnline(target.ssh(remoteSessionStop(target)),privateOutput=true);require(result.ok)
        "Selected remote session stopped."
    }
}
