package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.app.storage.WorkspaceSafety
import kotlinx.coroutines.*

@Composable
internal fun Bench.collaborationPage(){
    var mode by remember(run.workspace){mutableStateOf("Host")}
    var addresses by remember{mutableStateOf(emptyList<String>())}
    var host by remember{mutableStateOf("")}
    var files by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var path by remember(run.workspace){mutableStateOf("")}
    var original by remember(run.workspace){mutableStateOf<String?>(null)}
    var inviteText by remember{mutableStateOf("")}
    var incoming by remember{mutableStateOf("")}
    var server by remember(run.workspace){mutableStateOf<CollaborationServer?>(null)}
    var joined by remember(run.workspace){mutableStateOf(false)}
    var base by remember(run.workspace){mutableStateOf<CollaborativeRevision?>(null)}
    var draft by remember(run.workspace){mutableStateOf("")}
    var conflict by remember(run.workspace){mutableStateOf<CollaborativeRevision?>(null)}
    var note by remember(run.workspace){mutableStateOf("")}
    val liveServer by rememberUpdatedState(server)
    val isJoined by rememberUpdatedState(joined)
    DisposableEffect(run.workspace){onDispose{liveServer?.close();if(liveServer!=null || isJoined)run.cancel()}}
    LaunchedEffect(server){
        val active=server ?:return@LaunchedEffect
        while(isActive){
            val next=active.draft.snapshot()
            if(conflict==null && (base==null || next.version!=base?.version)){base=next;draft=next.text}
            delay(400)
        }
    }
    SectionHeading("Live collaborative source draft")
    Note("Two developers on a private Wi-Fi/hotspot can edit one selected, non-secret text file together for five minutes. Updates synchronize through authenticated encrypted messages. If simultaneous edits conflict, neither is silently overwritten. Host explicitly reviews and saves the final draft; no automatic source modifications, remote shell, or credentials.")
    if(base==null)choices(listOf("Host","Join"),mode){next->mode=next;draft="";original=null;conflict=null;note=""}
    else if(idle)TextButton({base=null;draft="";original=null;path="";conflict=null;note=""}){Text("Discard draft and start over")}
    if(mode=="Host"){
        TextButton({addresses=localTransferAddresses();if(host !in addresses)host=""},enabled=idle){Text("Refresh private addresses")}
        Row(Modifier.horizontalScroll(rememberScrollState())){
            addresses.forEach{address->FilterChip(host==address,{host=address},{Text(address)},enabled=idle)}
        }
        operatingTask(AstraSystem.CLOUD,"Choose collaborative source"){
            require(ChatTool.READ in enabled())
            files=withContext(Dispatchers.IO){projectSources(storage)}.filter{(p,t)->
                p.length<=240 && t.length<=32000 && !WorkspaceSafety.isReservedPath(p) && cleaned(t)==t
            }.toSortedMap().entries.take(150).associate{it.key to it.value}
            "Choose one saved source file."
        }
        Column(Modifier.fillMaxWidth()){
            files.keys.take(150).forEach{p->
                TextButton({path=p;original=files[p];base=null;draft=files[p].orEmpty();conflict=null},enabled=idle && base==null){Text(p)}
            }
        }
        Button({
            val exactPath=path;val exactText=original ?:return@Button;val address=host
            actionFor(AstraSystem.CLOUD,"Start collaborative draft"){
                require(ChatTool.READ in enabled() && ChatTool.WEB in enabled())
                check(!dirty() && !pending)
                check(withContext(Dispatchers.IO){projectSources(storage)[exactPath]}==exactText){"Source changed; select again."}
                check(gate.review("Share one live source draft?","Private address "+address+"\nFile "+exactPath+"\nInitial SHA "+contentId(exactText.toByteArray())+"\nIntended peer may read and modify the in-memory shared draft. Final source save is separate.","Start session"))
                val session=withContext(Dispatchers.IO){CollaborationServer(address,CollaborativeDraft(exactPath,exactText))}
                try{
                    server=session;base=session.draft.snapshot();draft=exactText;conflict=null
                    inviteText=collabInviteText(session.invite);note="Session active"
                    cancellableTransfer(session){checkActive->session.serve(300,checkActive)}
                    "Collaboration session ended. Shared draft not automatically saved."
                }finally{
                    val latest=session.draft.snapshot()
                    if(conflict==null){base=latest;draft=latest.text}
                    else{conflict=latest}
                    server=null;inviteText="";session.close();session.invite.destroy();note="Session ended"
                }
            }
        },enabled=idle && base==null && original!=null && host in addresses){Text("Review and start session")}
        if(inviteText.isNotBlank()){SelectionContainer{Text(inviteText)};TextButton(run::cancel){Text("End session")}}
    }else{
        OutlinedTextField(incoming,{incoming=it.take(150)},label={Text("Private collaboration invitation")},singleLine=true,
            enabled=idle,visualTransformation=PasswordVisualTransformation())
        Button({
            val raw=incoming;incoming=""
            actionFor(AstraSystem.CLOUD,"Join collaborative draft"){
                require(ChatTool.WEB in enabled())
                val invitation=parseCollabInvite(raw)
                try{
                    check(gate.review("Join encrypted collaborative draft?","Private "+invitation.host+":"+invitation.port+". Read one draft and synchronize your edits to its host. No local project change.","Join session"))
                    val initialClient=CollaborationClient(invitation)
                    val first=cancellableTransfer(initialClient){initialClient.sync()}
                    base=first.revision;draft=first.revision.text;conflict=null;joined=true;note="Connected"
                    val deadline=System.nanoTime()+300_000_000_000L
                    while(System.nanoTime()<deadline){
                        delay(700)
                        val current=base ?:break
                        val sent=draft
                        val pendingEdit=conflict==null && sent!=current.text
                        val client=CollaborationClient(invitation)
                        val reply=cancellableTransfer(client){client.sync(if(pendingEdit)current.version else null,if(pendingEdit)sent else null)}
                        if(conflict!=null){conflict=reply.revision}
                        else if(!reply.accepted || (!pendingEdit && draft!=current.text && reply.revision.version!=current.version)){
                            conflict=reply.revision;note="Concurrent change; review both versions"
                        }else{
                            base=reply.revision
                            if(draft==sent)draft=reply.revision.text
                        }
                    }
                    "Peer session ended. Retained draft in this view."
                }finally{joined=false;invitation.destroy();note="Disconnected; local draft retained in this view"}
            }
        },enabled=idle && base==null && incoming.startsWith("astra-collab-1:")){Text("Review and join")}
        if(joined)TextButton(run::cancel){Text("Leave session")}
    }
    if(base!=null){
        Note(note+" · "+base!!.path+" · accepted revision "+base!!.version)
        OutlinedTextField(draft,{value->
            if(value.length<=32000 && cleaned(value)==value){
                draft=value
                val session=server
                val revision=base
                if(session!=null && revision!=null && conflict==null){
                    val reply=session.draft.propose(revision.version,value)
                    if(reply.accepted)base=reply.revision else conflict=reply.revision
                }
            }else note="Draft exceeds size limit or contains potential sensitive content."
        },modifier=Modifier.fillMaxWidth().heightIn(min=180.dp,max=420.dp),label={Text("Local draft")},enabled=server!=null || joined || idle)
        conflict?.let{other->
            Note("Conflict: shared revision "+other.version+". Your local draft has been retained.")
            SelectionContainer{Text(other.text)}
            Row{
                TextButton({base=other;draft=other.text;conflict=null;note="Accepted shared version"}){Text("Use shared version")}
                TextButton({
                    val session=server
                    if(session==null){base=other;conflict=null;note="Local text queued against reviewed version"}
                    else{
                        val reply=session.draft.propose(other.version,draft)
                        if(reply.accepted){base=reply.revision;conflict=null}else conflict=reply.revision
                    }
                },enabled=joined || server!=null || idle){Text("Keep local text")}
            }
        }
        if(mode=="Host" && !joined && server==null && original!=null && conflict==null){
            val exactPath=path;val exactOld=original!!;val exactNew=draft
            operatingTask(AstraSystem.CLOUD,"Review and save final shared draft",exactNew!=exactOld){
                require(ChatTool.WRITE in enabled())
                check(!dirty() && !pending)
                check(withContext(Dispatchers.IO){projectSources(storage)[exactPath]}==exactOld){"Saved source changed; do not overwrite."}
                check(gate.review("Save collaborative source change?","File "+exactPath+"\nOriginal SHA "+contentId(exactOld.toByteArray())+"\nFinal SHA "+contentId(exactNew.toByteArray())+"\nFinal text:\n"+exactNew,"Save reviewed file"))
                check(!dirty() && !pending)
                check(withContext(Dispatchers.IO){projectSources(storage)[exactPath]}==exactOld)
                checkpoint();applyBatch(listOf(Revision(exactPath,exactOld,exactNew)),true)
                original=exactNew;files=files+(exactPath to exactNew)
                "Saved through verified revision transaction."
            }
        }
    }
}
