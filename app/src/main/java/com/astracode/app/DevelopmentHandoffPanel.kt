package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

@Composable
internal fun Bench.developmentHandoffPanel(){
    var expanded by remember{mutableStateOf(false)}
    var addresses by remember{mutableStateOf(emptyList<String>())}
    var host by remember{mutableStateOf("")}
    var invitation by remember{mutableStateOf("")}
    var incoming by remember{mutableStateOf("")}
    var received by remember(run.workspace){mutableStateOf<DevelopmentHandoff?>(null)}
    var matched by remember(run.workspace){mutableStateOf<Boolean?>(null)}
    OutlinedButton({expanded=!expanded;if(expanded)addresses=localTransferAddresses()},enabled=idle){Text(if(expanded)"Close development handoff" else "Development session handoff")}
    if(!expanded)return
    Note("Continue a development goal on another AstraCode device through a private encrypted invitation. Carries reviewed goal, acceptance criteria, build/test command drafts, project notes and prior phase/status. Match the same bounded eligible source fingerprint on the receiving device before staging. Transfer project files separately if needed; no credentials, model accounts, inherited approvals, executable agent state, or falsely verified remote checks.")
    TextButton({addresses=localTransferAddresses();if(host !in addresses)host=""},enabled=idle){Text("Refresh private addresses")}
    Row(Modifier.horizontalScroll(rememberScrollState())){
        addresses.forEach{address->FilterChip(host==address,{host=address},{Text(address)},enabled=idle)}
    }
    Button({
        val address=host;val previousStatus=run.status
        val previous=run.mission;val request=previous?.request ?:run.goal
        val goalDraft=if(previous==null)request else request+"\nAcceptance criteria:\n"+previous.spec.criteria+"\nTarget: "+previous.spec.target.title
        val oldNotes=run.notes
        actionFor(AstraSystem.CLOUD,"Send development session handoff"){
            require(ChatTool.READ in enabled() && ChatTool.WEB in enabled())
            check(!dirty() && !pending)
            val files=withContext(Dispatchers.IO){projectSources(storage)}
            val scripts=previous?.let{it.spec.commands("gradlew" in files,it.build,it.tests)} ?: (build to tests)
            val exact=DevelopmentHandoff(sourceFingerprint(files),files.size,goalDraft,scripts.first,scripts.second,
                oldNotes,previous?.phase?.title.orEmpty(),previousStatus)
            exact.validate()
            check(gate.review("Share development session with intended peer?",
                "Private address "+address+" · eligible source SHA "+exact.sourceId+" ("+exact.sourceCount+" files).\nGoal:\n"+exact.goal+"\nBuild:\n"+exact.build+"\nTest:\n"+exact.tests+"\nNotes:\n"+exact.notes+
                    "\nPrior phase: "+exact.phase+"\nNo source files, accounts or credentials. No approvals transferred.","Create one-time handoff"))
            val server=withContext(Dispatchers.IO){ProjectTransferServer(address)}
            try{
                val payload=sealDevelopmentHandoff(server.invite,exact)
                try{
                    invitation=handoffInvite(server.invite)
                    cancellableTransfer(server){checkActive->server.serve(payload,120,checkActive)}
                    "Encrypted handoff delivered with authenticated transport receipt. Receiver separately stages after matching source."
                }finally{payload.fill(0)}
            }finally{invitation="";server.close();server.invite.destroy()}
        }
    },enabled=idle && host in addresses && (run.mission?.request ?:run.goal).isNotBlank()){Text("Review and send session")}
    if(invitation.isNotBlank()){
        SelectionContainer{Text(invitation)}
        TextButton(run::cancel){Text("Cancel handoff")}
    }
    SectionHeading("Receive session")
    OutlinedTextField(incoming,{incoming=it.take(150)},label={Text("Private handoff invitation")},visualTransformation=PasswordVisualTransformation(),singleLine=true,enabled=idle)
    Button({
        val raw=incoming;incoming=""
        actionFor(AstraSystem.CLOUD,"Receive development handoff"){
            require(ChatTool.WEB in enabled() && ChatTool.READ in enabled())
            val invite=parseHandoffInvite(raw)
            try{
                check(gate.review("Receive private development session?","Private "+invite.host+":"+invite.port+". Incoming content remains an untrusted, inert preview. No local file or model action.","Receive session"))
                val receiver=ProjectTransferReceiver(invite)
                val bytes=cancellableTransfer(receiver,receiver::receive)
                try{
                    val exact=openDevelopmentHandoff(invite,bytes)
                    val current=withContext(Dispatchers.IO){projectSources(storage)}
                    received=exact;matched=exact.matches(current)
                    if(matched==true)"Authenticated handoff received; eligible source fingerprint matches." else "Handoff received; source differs. Open matching project before continuing."
                }finally{bytes.fill(0)}
            }finally{invite.destroy()}
        }
    },enabled=idle && incoming.startsWith("astra-handoff-1:")){Text("Review and receive")}
    received?.let{exact->
        Note("Prior phase: "+exact.phase+" · "+exact.priorStatus+"\nEligible source "+exact.sourceId+" ("+exact.sourceCount+" files) · "+if(matched==true)"matches" else "not matched")
        SelectionContainer{Text("Goal:\n"+exact.goal+"\nBuild draft:\n"+exact.build+"\nTest draft:\n"+exact.tests+"\nNotes:\n"+exact.notes)}
        operatingTask(AstraSystem.CLOUD,"Recheck source match"){
            require(ChatTool.READ in enabled())
            matched=exact.matches(withContext(Dispatchers.IO){projectSources(storage)})
            if(matched==true)"Eligible source fingerprint matches." else "Project does not match this handoff."
        }
        operatingTask(AstraSystem.CLOUD,"Review and stage continuation",matched==true){
            require(ChatTool.READ in enabled())
            check(!dirty() && !pending && mission==null){"Save drafts and explicitly clear any existing local mission first."}
            check(exact.matches(withContext(Dispatchers.IO){projectSources(storage)})){"Source changed."}
            check(gate.review("Replace local development draft with received session?",
                "Stage this exact goal, build/test drafts and notes only. Prior status is historical, not a verified result. Existing local draft fields are replaced. Select local model and permissions; new development task must verify its own checks.\n"+
                    exact.goal+"\nBuild: "+exact.build+"\nTest: "+exact.tests+"\nNotes: "+exact.notes,"Stage continuation"))
            check(exact.matches(withContext(Dispatchers.IO){projectSources(storage)}))
            goal=exact.goal;build=exact.build;tests=exact.tests;notes=exact.notes
            received=null;matched=null
            "Development draft staged on this device. Select and review local provider/runtime, then start a fresh verification run."
        }
        TextButton({received=null;matched=null},enabled=idle){Text("Discard received preview")}
    }
}
