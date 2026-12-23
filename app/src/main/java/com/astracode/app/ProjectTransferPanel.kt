package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.astracode.app.storage.EncryptedProjectBackup
import kotlinx.coroutines.*

@Composable
internal fun ProjectTransferPanel(run:DevelopmentRun,owner:CoroutineScope) {
    var open by remember(run.workspace){mutableStateOf(false)}
    var addresses by remember(run.workspace){mutableStateOf(emptyList<String>())}
    var selected by remember(run.workspace){mutableStateOf("")}
    var invitation by remember(run.workspace){mutableStateOf("")}
    var incoming by remember(run.workspace){mutableStateOf("")}
    var destination by remember(run.workspace){mutableStateOf("received-project")}
    var report by remember(run.workspace){mutableStateOf("")}
    val idle=run.loaded && !run.active && !run.pending
    OutlinedButton({open=!open;if(open)addresses=localTransferAddresses()},Modifier.fillMaxWidth(),enabled=idle){Text(if(open)"Close peer transfer" else "Peer-to-peer project transfer")}
    if(!open)return
    Note("Transfer an encrypted project backup directly between two authorized AstraCode devices on the same private Wi‑Fi or hotspot. No accounts or internet service. One invitation expires after 120 seconds waiting for a peer; anyone holding it can receive the backup. Share privately only with the intended person. No chats, accounts, Git history, build caches or known signing material. Common credential paths and recognized secret text are omitted, but detection is not exhaustive; review private project contents before transfer.")
    TextButton({addresses=localTransferAddresses();if(selected !in addresses)selected=""},enabled=idle){Text("Refresh private network addresses")}
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        addresses.forEach{address->FilterChip(selected==address,{selected=address},{Text(address)},enabled=idle)}
    }
    if(addresses.isEmpty())Note("Connect both devices to a private Wi‑Fi network or hotspot. No private IPv4 address detected.")
    Button({
        val host=selected;report=""
        run.launch(owner,"Send one encrypted project to peer") {
            check(!dirty() && !pending)
            check(gate.review("Start one private-network project transfer?",
                "Bind only local address "+host+". Offers encrypted eligible source and assets (up to 16 MiB) to the one device holding a random one-time invitation. No external service, AI or Git history. Common credentials and recognized secret text are omitted, not a guarantee for all private content. Keep original files unchanged.","Start transfer"))
            var prepared:ProjectTransferServer?=null
            try {
                withContext(Dispatchers.IO){prepared=ProjectTransferServer(host)}
                val sender=requireNotNull(prepared)
                val password=sender.invite.passphrase()
                val backup=try {
                    withContext(Dispatchers.IO) {
                        checkResources()
                        val context=coroutineContext
                        EncryptedProjectBackup.create(storage,password){context.ensureActive()}
                    }
                } finally { password.fill('\u0000') }
                try {
                    invitation=sender.invite.encode()
                    report="Waiting for the authorized receiving device. Invitation below is secret."
                    cancellableTransfer(sender){check->sender.serve(backup.encrypted,120,check)}
                    report="Encrypted project bytes delivered and authenticated receipt verified. The recipient must separately finish restoring."
                } finally { backup.encrypted.fill(0) }
            } finally { invitation="";prepared?.let{it.close();it.invite.destroy()} }
        }
    },enabled=idle && selected in addresses){Text("Review and create one-time invitation")}
    if(invitation.isNotBlank()) {
        Note("Copy this secret invitation to the intended receiving device. Do not post publicly.")
        SelectionContainer { Text(invitation,style=MaterialTheme.typography.bodySmall) }
        TextButton(run::cancel){Text("Cancel peer transfer")}
    }
    SectionHeading("Receive project")
    OutlinedTextField(incoming,{incoming=it.take(150)},label={Text("One-time invitation")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),enabled=idle)
    OutlinedTextField(destination,{destination=it.filterNot(Char::isISOControl).take(80)},label={Text("New project folder")},singleLine=true,enabled=idle)
    Button({
        val raw=incoming;val folder=destination;incoming="";report=""
        run.launch(owner,"Receive encrypted project from peer") {
            require(folder.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && folder!="." && folder!="..")
            require(!storage.exists(folder)) { "Choose a new folder." }
            val invite=ProjectTransferInvite.parse(raw)
            try {
                check(gate.review("Receive authorized peer project?",
                    "Connect directly to private "+invite.host+":"+invite.port+
                        ". Verify invitation proof and encrypted bytes, then restore only into new folder "+folder+". Existing files are not overwritten.","Receive and restore"))
                val receiver=ProjectTransferReceiver(invite)
                val bytes=cancellableTransfer(receiver,receiver::receive)
                val password=invite.passphrase()
                try {
                    val count=withContext(Dispatchers.IO) {
                        val context=coroutineContext
                        EncryptedProjectBackup.restore(storage,bytes,password,folder){context.ensureActive()}.size
                    }
                    report="Restored "+count+" authenticated files into "+folder+". Open that new project folder to use them."
                } finally {password.fill('\u0000');bytes.fill(0)}
            } finally {invite.destroy()}
        }
    },enabled=idle && incoming.isNotBlank() && destination.isNotBlank()){Text("Review receive and restore")}
    if(report.isNotBlank())Note(report)
}
