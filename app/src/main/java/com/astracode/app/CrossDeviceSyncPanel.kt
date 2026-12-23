package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.crossDeviceSyncPage(){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var pair by rememberSaveable(run.workspace){mutableStateOf("project")}
    var addresses by remember{mutableStateOf(emptyList<String>())}
    var host by remember{mutableStateOf("")}
    var invitation by remember{mutableStateOf("")}
    var incoming by remember{mutableStateOf("")}
    var baseline by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var packet by remember(run.workspace){mutableStateOf<CrossDeviceSyncPacket?>(null)}
    var diffs by remember(run.workspace){mutableStateOf<List<SyncDifference>>(emptyList())}
    val selected=remember(run.workspace){mutableStateMapOf<String,Boolean>()}
    var previewKey by remember{mutableStateOf("")}
    var page by remember{mutableIntStateOf(0)}
    fun setPlan(rows:List<SyncDifference>){diffs=rows;selected.clear();rows.filter{it.decision==SyncDecision.TAKE_REMOTE}.forEach{selected[it.key]=true};page=0;previewKey=""}
    val valid=runCatching{syncPairName(pair)}.isSuccess
    LaunchedEffect(pair,run.workspace,open){
        if(open&&valid){baseline=runCatching{run.syncBase(pair)}.getOrDefault(emptyMap())}
    }
    OutlinedButton({open=!open;if(open)addresses=localTransferAddresses()},enabled=idle){Text(if(open)"Hide cross-device sync" else "Cross-device project synchronization")}
    if(!open)return
    Note("Private authenticated one-time device-to-device transfer of eligible saved text files, project rule text and development drafts/progress. Capture a common baseline on both devices and compare its fingerprint. Three-way reconciliation retains local-only changes and flags divergent edits instead of overwriting. No background network, binary assets, accounts, permissions, protected-path settings, credentials or active mission execution state. Send back merged source and compare a new common baseline before advancing it on both devices.")
    OutlinedTextField(pair,{pair=it.take(32);packet=null;setPlan(emptyList());baseline=emptyMap()},label={Text("Shared pair name")},enabled=idle&&invitation.isBlank())
    if(!valid)return
    Note("Common baseline: "+if(baseline.isEmpty())"not captured" else syncBaselineId(baseline))
    operatingTask(AstraSystem.CLOUD,"Review capture common baseline"){
        val exact=crossSyncSnapshot()
        check(gate.review("Capture or replace local sync baseline?","Pair "+pair+" · "+exact.size+" eligible source/settings/progress entries. Baseline only records hashes; no files changed. Compare this fingerprint on the other device before the next sync.","Capture"))
        val id=saveSyncBase(pair,exact);baseline=syncHashes(exact)
        "Local common baseline SHA-256 "+id+" · compare on the other device."
    }
    TextButton({addresses=localTransferAddresses();if(host !in addresses)host=""},enabled=idle){Text("Refresh private addresses")}
    Row(Modifier.horizontalScroll(rememberScrollState())){addresses.forEach{address->FilterChip(host==address,{host=address},{Text(address)},enabled=idle)}}
    Button({
        val address=host;val exactPair=pair
        actionFor(AstraSystem.CLOUD,"Send cross-device sync"){
            require(ChatTool.WEB in enabled() && ChatTool.READ in enabled())
            val base=syncBase(exactPair);require(base.isNotEmpty())
            val exact=CrossDeviceSyncPacket(exactPair,base,crossSyncSnapshot()).also{it.validate()}
            check(gate.review("Share reviewed project sync snapshot?",address+" · pair "+exactPair+
                "\nBaseline "+syncBaselineId(base)+"\nFiles:\n"+exact.current.keys.filter{it.startsWith("source:")}.joinToString("\n")+
                "\nSettings and progress:\n"+exact.current.filterKeys{!it.startsWith("source:")}.entries.joinToString("\n"){it.key+": "+it.value}+
                "\nReview the project for secrets; one-time private invitation, no credentials or inherited approvals.","Create sync invitation"))
            val server=withContext(Dispatchers.IO){ProjectTransferServer(address)}
            try{
                val payload=sealCrossDeviceSync(server.invite,exact)
                try{
                    invitation=crossSyncInvite(server.invite)
                    cancellableTransfer(server){checkActive->server.serve(payload,120,checkActive)}
                    "Authenticated encrypted snapshot delivered; application on peer not implied."
                }finally{payload.fill(0)}
            }finally{invitation="";server.close();server.invite.destroy()}
        }
    },enabled=idle&&host in addresses&&baseline.isNotEmpty()){Text("Review and send sync snapshot")}
    if(invitation.isNotBlank()){SelectionContainer{Text(invitation)};TextButton(run::cancel){Text("Cancel transfer")}}
    OutlinedTextField(incoming,{incoming=it.take(150)},label={Text("Private sync invitation")},visualTransformation=PasswordVisualTransformation(),enabled=idle,singleLine=true)
    Button({
        val raw=incoming;val expected=pair;incoming=""
        actionFor(AstraSystem.CLOUD,"Receive cross-device sync"){
            require(ChatTool.WEB in enabled() && ChatTool.READ in enabled())
            val invite=parseCrossSyncInvite(raw)
            try{
                check(gate.review("Receive inert cross-device snapshot?","Private "+invite.host+":"+invite.port+" · expected pair "+expected+". Incoming project text is not executed or sent to any model.","Receive"))
                val receiver=ProjectTransferReceiver(invite);val bytes=cancellableTransfer(receiver,receiver::receive)
                try{
                    val exact=openCrossDeviceSync(invite,bytes);require(exact.pair==expected){"Snapshot pair differs; nothing staged."}
                    val current=crossSyncSnapshot();val base=syncBase(expected)
                    packet=exact;setPlan(crossDeviceSyncDiff(current,base,exact))
                    "Authenticated snapshot received. "+diffs.size+" differing entries, "+diffs.count{it.decision==SyncDecision.CONFLICT}+" conflicts. No project changes."
                }finally{bytes.fill(0)}
            }finally{invite.destroy()}
        }
    },enabled=idle&&incoming.startsWith("astra-sync-1:")){Text("Review and receive")}
    packet?.let{exact->
        SectionHeading("Reconcile incoming snapshot")
        Note("Peer baseline "+syncBaselineId(exact.base)+" · "+if(exact.base==baseline)"identical local baseline" else "different baseline; conflicting entries require explicit selection")
        Note(diffs.size.toString()+" differing entries · "+diffs.count{it.decision==SyncDecision.CONFLICT}+" conflicts · "+selected.count{it.value}+" selected incoming")
        Row{
            TextButton({selected.clear();diffs.filter{it.decision==SyncDecision.TAKE_REMOTE&&it.key.startsWith("source:")}.take(20).forEach{selected[it.key]=true}},enabled=idle){Text("Next 20 safe source changes")}
            TextButton({selected.clear()},enabled=idle){Text("Keep all local")}
        }
        diffs.drop(page*25).take(25).forEach{row->
            key(row.key){
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Checkbox(selected[row.key]==true,{selected[row.key]=it},enabled=idle)
                    TextButton({previewKey=if(previewKey==row.key)"" else row.key},modifier=Modifier.weight(1f)){
                        Text(row.key+" · "+row.decision.name)
                    }
                }
                if(previewKey==row.key)SelectionContainer{Text("Local:\n"+(row.local?:"[absent]")+"\n\nIncoming:\n"+(row.remote?:"[delete source]"),Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()))}
            }
        }
        Row{TextButton({page--},enabled=page>0){Text("Previous")};TextButton({page++},enabled=(page+1)*25<diffs.size){Text("Next")}}
        val sourceChanges=diffs.filter{selected[it.key]==true&&it.key.startsWith("source:")}
        val metaChanges=diffs.filter{selected[it.key]==true&&!it.key.startsWith("source:")}
        operatingTask(AstraSystem.CLOUD,"Review selected source changes",sourceChanges.size in 1..20){
            val fresh=crossDeviceSyncDiff(crossSyncSnapshot(),syncBase(pair),exact)
            require(sourceChanges.all{it in fresh}){"Local project changed. Refresh reconciliation."}
            applyCrossSyncSources(sourceChanges)
            setPlan(crossDeviceSyncDiff(crossSyncSnapshot(),syncBase(pair),exact))
            "Reviewed source changes applied. Baseline unchanged; compare both devices after syncing back."
        }
        operatingTask(AstraSystem.CLOUD,"Review selected settings and progress",metaChanges.isNotEmpty()){
            val fresh=crossDeviceSyncDiff(crossSyncSnapshot(),syncBase(pair),exact)
            require(metaChanges.all{it in fresh}){"Local metadata changed. Refresh reconciliation."}
            applyCrossSyncMetadata(metaChanges)
            setPlan(crossDeviceSyncDiff(crossSyncSnapshot(),syncBase(pair),exact))
            "Reviewed project fields staged locally; no model, command or mission executed."
        }
        operatingTask(AstraSystem.CLOUD,"Refresh reconciliation"){setPlan(crossDeviceSyncDiff(crossSyncSnapshot(),syncBase(pair),exact));"Recomputed exact current differences."}
        TextButton({packet=null;setPlan(emptyList())},enabled=idle){Text("Discard received preview")}
    }
}
