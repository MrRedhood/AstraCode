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
    var includeAssets by rememberSaveable(run.workspace){mutableStateOf(false)}
    var assetJournal by remember(run.workspace){mutableStateOf<SyncAssetJournal?>(null)}
    var assetJournalError by remember(run.workspace){mutableStateOf(false)}
    var addresses by remember{mutableStateOf(emptyList<String>())}
    var host by remember{mutableStateOf("")}
    var invitation by remember{mutableStateOf("")}
    var baselineInvitation by remember{mutableStateOf("")}
    var baselineIncoming by remember{mutableStateOf("")}
    var incoming by remember{mutableStateOf("")}
    var baseline by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var packet by remember(run.workspace){mutableStateOf<CrossDeviceSyncPacket?>(null)}
    var diffs by remember(run.workspace){mutableStateOf<List<SyncDifference>>(emptyList())}
    val selected=remember(run.workspace){mutableStateMapOf<String,Boolean>()}
    var previewKey by remember{mutableStateOf("")}
    var page by remember{mutableIntStateOf(0)}
    fun setPlan(rows:List<SyncDifference>){
        diffs=rows;selected.clear()
        // A confirmed remote deletion is still a destructive choice: never preselect it.
        rows.filter{it.decision==SyncDecision.TAKE_REMOTE&&it.remote!=null}.forEach{selected[it.key]=true}
        page=0;previewKey=""
    }
    val valid=runCatching{syncPairName(pair)}.isSuccess
    LaunchedEffect(pair,run.workspace,open){
        if(open&&valid){baseline=runCatching{run.syncBase(pair)}.getOrDefault(emptyMap());if(baseline.keys.any{it.startsWith("asset:")})includeAssets=true;try{assetJournal=run.assetSyncJournal();assetJournalError=false}catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}catch(_:Exception){assetJournalError=true}}
    }
    OutlinedButton({open=!open;if(open)addresses=localTransferAddresses()},enabled=idle){Text(if(open)"Hide cross-device sync" else "Cross-device project synchronization")}
    if(!open)return
    Note("Private authenticated one-time device-to-device transfer of eligible saved text files, project rule text and development drafts/progress. Capture a common baseline on both devices and compare its fingerprint. Three-way reconciliation retains local-only changes and flags divergent edits instead of overwriting. Optional small recognized image/font assets (up to 16 and 256 KiB each, shared 2 MiB snapshot cap) carry exact bytes. Omitted, unsupported, protected, or oversized files are not inferred deleted; use encrypted backup for larger data. No background network, accounts, permissions, protected-path settings, credentials or active mission execution state. Send back merged source, then use authenticated baseline concordance to advance only when both exact snapshot digests match.")
    OutlinedTextField(pair,{pair=it.take(32);packet=null;setPlan(emptyList());baseline=emptyMap()},label={Text("Shared pair name")},enabled=idle&&invitation.isBlank())
    if(!valid)return
    FilterChip(includeAssets,{includeAssets=!includeAssets},{Text("Include small image/font assets")},enabled=idle && packet==null)
    if(assetJournalError)Note("Previous asset recovery could not be opened. Asset changes remain blocked; inspect project recovery.")
    assetJournal?.let{journal->
        Note("Previous peer asset recovery · "+journal.path+" · resolve or explicitly forget before another asset change.")
        operatingTask(AstraSystem.CLOUD,"Review undo previous asset"){
            undoCrossSyncAsset(journal);assetJournal=null;packet?.let{setPlan(crossDeviceSyncDiff(crossSyncSnapshot(it.assetsIncluded),syncBase(pair),it))};"Previous asset restored or already matching."
        }
        operatingTask(AstraSystem.CLOUD,"Forget previous asset recovery"){
            forgetCrossSyncAssetJournal(journal);assetJournal=null;"Encrypted recovery receipt erased; current files unchanged."
        }
    }
    Note("Common baseline: "+if(baseline.isEmpty())"not captured" else syncBaselineId(baseline))
    operatingTask(AstraSystem.CLOUD,"Review capture common baseline",packet==null && assetJournal==null && !assetJournalError){
        require(ChatTool.READ in enabled())
        require(packet==null && assetJournal==null && !assetJournalError){"Resolve incoming preview and asset recovery first."}
        val exact=crossSyncSnapshot(includeAssets)
        check(gate.review("Capture or replace local sync baseline?","Pair "+pair+" · "+exact.size+" eligible source/settings/progress entries. Baseline only records hashes; no files changed. Compare this fingerprint on the other device before the next sync.","Capture"))
        require(ChatTool.READ in enabled()&&crossSyncSnapshot(includeAssets)==exact){"Read permission or snapshot changed while reviewing baseline."}
        val id=saveSyncBase(pair,exact);baseline=syncHashes(exact)
        "Local common baseline SHA-256 "+id+" · compare on the other device."
    }
    TextButton({addresses=localTransferAddresses();if(host !in addresses)host=""},enabled=idle){Text("Refresh private addresses")}
    Row(Modifier.horizontalScroll(rememberScrollState())){addresses.forEach{address->FilterChip(host==address,{host=address},{Text(address)},enabled=idle)}}
    SectionHeading("Authenticated baseline concordance")
    Note("After both devices reconcile, choose the same pair and asset mode. Exchange only exact snapshot digest/count, not file contents. Each device independently saves its new baseline only after authenticating the match and rechecking its local snapshot. An interruption can leave one side unchanged; compare again rather than assuming a distributed atomic commit.")
    Button({
        val address=host;val pairName=pair;val assets=includeAssets
        actionFor(AstraSystem.CLOUD,"Compare and confirm common baseline"){
            require(ChatTool.READ in enabled() && ChatTool.WEB in enabled())
            require(packet==null && assetJournal==null && !assetJournalError){"Resolve local reconciliation and asset recovery first."}
            val snapshot=crossSyncSnapshot(assets);val local=SyncBaselineOffer.create(pairName,snapshot,assets)
            check(gate.review("Compare exact baseline with intended peer?","Pair "+pairName+" · "+local.count+" entries · digest "+local.digest+" · assets "+assets+"\nOnly these fingerprints and settings scope are exchanged privately. A matching verified exchange and unchanged local snapshot saves a new local baseline. No files changed.","Open private comparison"))
            val server=withContext(Dispatchers.IO){SyncBaselineController(address)}
            try{
                baselineInvitation=syncBaselineInvite(server.invite)
                val receipt=cancellableTransfer(server){active->server.exchange(local,120){active();require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()){"Sync permission changed."}}}
                if(receipt.matches){
                    require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()&&crossSyncSnapshot(assets)==snapshot){"Permissions or local project changed; baseline not advanced."}
                    saveSyncBase(pairName,snapshot);baseline=syncHashes(snapshot)
                    "Authenticated peer comparison matched; local baseline advanced to "+local.digest
                }else "Peer snapshot differs · "+receipt.peer.digest+" · no baseline change. Reconcile and compare again."
            }finally{baselineInvitation="";server.close();server.invite.destroy()}
        }
    },enabled=idle && host in addresses && packet==null && assetJournal==null && !assetJournalError){Text("Review and compare baseline with peer")}
    if(baselineInvitation.isNotBlank()){SelectionContainer{Text(baselineInvitation)};TextButton(run::cancel){Text("Cancel baseline comparison")}}
    OutlinedTextField(baselineIncoming,{baselineIncoming=it.take(150)},label={Text("Private baseline comparison invitation")},visualTransformation=PasswordVisualTransformation(),enabled=idle,singleLine=true)
    Button({
        val raw=baselineIncoming;baselineIncoming="";val pairName=pair;val assets=includeAssets
        actionFor(AstraSystem.CLOUD,"Join exact baseline comparison"){
            require(ChatTool.READ in enabled() && ChatTool.WEB in enabled())
            require(packet==null && assetJournal==null && !assetJournalError)
            val snapshot=crossSyncSnapshot(assets);val local=SyncBaselineOffer.create(pairName,snapshot,assets)
            val invite=parseSyncBaselineInvite(raw)
            try{
                check(gate.review("Compare exact baseline with intended peer?","Private peer "+invite.host+":"+invite.port+" · pair "+pairName+" · "+local.count+" entries · digest "+local.digest+" · assets "+assets+"\nNo source data sent. Save a new local baseline only after matching authenticated receipt and unchanged local files.","Compare"))
                val peer=SyncBaselinePeer(invite)
                val receipt=cancellableTransfer(peer){active->peer.exchange(local){active();require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()){"Sync permission changed."}}}
                if(receipt.matches){
                    require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()&&crossSyncSnapshot(assets)==snapshot){"Permissions or local project changed; baseline not advanced."}
                    saveSyncBase(pairName,snapshot);baseline=syncHashes(snapshot)
                    "Authenticated peer comparison matched; local baseline advanced to "+local.digest
                }else "Peer snapshot differs · "+receipt.peer.digest+" · no baseline change."
            }finally{invite.destroy()}
        }
    },enabled=idle && baselineIncoming.startsWith("astra-sync-base-1:") && packet==null && assetJournal==null && !assetJournalError){Text("Review and join baseline comparison")}

    Button({
        val address=host;val exactPair=pair
        actionFor(AstraSystem.CLOUD,"Send cross-device sync"){
            require(ChatTool.WEB in enabled() && ChatTool.READ in enabled())
            val base=syncBase(exactPair);require(base.isNotEmpty())
            val assets=includeAssets
            require(assets || base.keys.none{it.startsWith("asset:")}){"Existing baseline includes assets; include them or explicitly capture a new text-only baseline."}
            val snapshot=crossSyncSnapshot(assets)
            val removed=if(assets)syncRemovedAssets(base,snapshot) else emptySet()
            val sourceRemovals=syncRemovedSources(base,snapshot)
            val exact=CrossDeviceSyncPacket(exactPair,base,snapshot,assets,removed,true,sourceRemovals).also{it.validate()}
            check(gate.review("Share reviewed project sync snapshot?",address+" · pair "+exactPair+
                "\nBaseline "+syncBaselineId(base)+"\nFiles:\n"+exact.current.keys.filter{it.startsWith("source:")}.joinToString("\n")+
                "\nBinary assets:\n"+exact.current.filterKeys{it.startsWith("asset:")}.entries.joinToString("\n"){it.key+": "+syncAssetDescription(it.key,it.value)}+
                "\nConfirmed absent tracked assets: "+exact.removedAssets.joinToString()+"\nConfirmed absent tracked sources: "+exact.removedSources.joinToString()+"\nSettings and progress:\n"+exact.current.filterKeys{!it.startsWith("source:")&&!it.startsWith("asset:")}.entries.joinToString("\n"){it.key+": "+it.value}+
                "\nReview the project for secrets; one-time private invitation, no credentials or inherited approvals.","Create sync invitation"))
            check(crossSyncSnapshot(assets)==snapshot && syncRemovedSources(base,snapshot)==sourceRemovals && (!assets||syncRemovedAssets(base,snapshot)==removed)){"Snapshot changed while reviewing; refresh before sending."}
            val server=withContext(Dispatchers.IO){ProjectTransferServer(address)}
            try{
                val payload=sealCrossDeviceSync(server.invite,exact)
                try{
                    invitation=crossSyncInvite(server.invite)
                    cancellableTransfer(server){checkActive->server.serve(payload,120){checkActive();require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()){"Sync permission changed."}}}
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
                check(gate.review("Receive inert cross-device snapshot?","Private "+invite.host+":"+invite.port+" · expected pair "+expected+". Incoming project text and optional small asset bytes remain inert previews, never executed or sent to any model.","Receive"))
                val receiver=ProjectTransferReceiver(invite);val bytes=cancellableTransfer(receiver){active->receiver.receive{active();require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()){"Sync permission changed."}}}
                try{
                    require(ChatTool.WEB in enabled()&&ChatTool.READ in enabled()){"Sync permission changed."}
                    val exact=openCrossDeviceSync(invite,bytes);require(exact.pair==expected){"Snapshot pair differs; nothing staged."}
                    val current=crossSyncSnapshot(exact.assetsIncluded);val base=syncBase(expected)
                    packet=exact;setPlan(crossDeviceSyncDiff(current,base,exact))
                    "Authenticated snapshot received. "+diffs.size+" differing entries, "+diffs.count{it.decision==SyncDecision.CONFLICT}+" conflicts. No project changes."
                }finally{bytes.fill(0)}
            }finally{invite.destroy()}
        }
    },enabled=idle&&incoming.startsWith("astra-sync-1:")){Text("Review and receive")}
    packet?.let{exact->
        SectionHeading("Reconcile incoming snapshot")
        Note("Peer baseline "+syncBaselineId(exact.base)+" · "+if(exact.base==baseline)"identical local baseline" else "different baseline; conflicting entries require explicit selection")
        Note(diffs.size.toString()+" differing entries · "+diffs.count{it.decision==SyncDecision.CONFLICT}+" conflicts · "+selected.count{it.value}+" selected incoming. Confirmed peer removals remain unchecked until individually selected.")
        Row{
            TextButton({selected.clear();diffs.filter{it.decision==SyncDecision.TAKE_REMOTE&&it.key.startsWith("source:")&&it.remote!=null}.take(20).forEach{selected[it.key]=true}},enabled=idle){Text("Next 20 safe source changes")}
            TextButton({selected.clear()},enabled=idle){Text("Keep all local")}
            TextButton({selected.clear();diffs.firstOrNull{it.key.startsWith("asset:")&&it.decision==SyncDecision.TAKE_REMOTE&&it.remote!=null}?.let{selected[it.key]=true}},enabled=idle){Text("Next safe asset")}
        }
        diffs.drop(page*25).take(25).forEach{row->
            key(row.key){
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Checkbox(selected[row.key]==true,{selected[row.key]=it},enabled=idle && (row.remote!=null||row.key in exact.removedAssets||row.key in exact.removedSources))
                    TextButton({previewKey=if(previewKey==row.key)"" else row.key},modifier=Modifier.weight(1f)){
                        Text(row.key+" · "+row.decision.name)
                    }
                }
                if(previewKey==row.key)SelectionContainer{
                    val local=if(row.key.startsWith("asset:"))syncAssetDescription(row.key,row.local) else row.local?:"[absent]"
                    val incoming=if(row.key.startsWith("asset:")){if(row.remote==null && row.key !in exact.removedAssets)"[not supplied; no deletion inferred]" else syncAssetDescription(row.key,row.remote)} else row.remote?:if(row.key in exact.removedSources)"[confirmed peer deletion]" else "[not supplied; no deletion inferred]"
                    Text("Local:\n"+local+"\n\nIncoming:\n"+incoming,Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()))
                }
            }
        }
        Row{TextButton({page--},enabled=page>0){Text("Previous")};TextButton({page++},enabled=(page+1)*25<diffs.size){Text("Next")}}
        val sourceChanges=diffs.filter{selected[it.key]==true&&it.key.startsWith("source:")}
        val assetChanges=diffs.filter{selected[it.key]==true&&it.key.startsWith("asset:")}
        val metaChanges=diffs.filter{selected[it.key]==true&&!it.key.startsWith("source:")&&!it.key.startsWith("asset:")}
        operatingTask(AstraSystem.CLOUD,"Review selected source changes",sourceChanges.size in 1..20){
            val fresh=crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact)
            require(sourceChanges.all{it in fresh}){"Local project changed. Refresh reconciliation."}
            applyCrossSyncSources(sourceChanges,exact.removedSources)
            setPlan(crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact))
            "Reviewed source changes applied. Baseline unchanged; compare both devices after syncing back."
        }
        operatingTask(AstraSystem.CLOUD,"Review one selected binary asset",assetChanges.size==1 && assetJournal==null && !assetJournalError){
            val row=assetChanges.single();val fresh=crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact)
            require(row in fresh){"Asset source changed; refresh reconciliation."}
            try{applyCrossSyncAsset(row,row.key in exact.removedAssets)}finally{assetJournal=run.assetSyncJournal()}
            setPlan(crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact))
            "Exact reviewed binary asset reconciled. Encrypted prior bytes retained for guarded recovery; baseline unchanged."
        }
        operatingTask(AstraSystem.CLOUD,"Review selected settings and progress",metaChanges.isNotEmpty()){
            val fresh=crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact)
            require(metaChanges.all{it in fresh}){"Local metadata changed. Refresh reconciliation."}
            applyCrossSyncMetadata(metaChanges)
            setPlan(crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact))
            "Reviewed project fields staged locally; no model, command or mission executed."
        }
        operatingTask(AstraSystem.CLOUD,"Refresh reconciliation"){setPlan(crossDeviceSyncDiff(crossSyncSnapshot(exact.assetsIncluded),syncBase(pair),exact));"Recomputed exact current differences."}
        TextButton({packet=null;setPlan(emptyList())},enabled=idle){Text("Discard received preview")}
    }
}
