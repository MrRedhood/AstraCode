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
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

private const val multiDraftSlot="multi-collaboration-local-draft"
private fun multiRevisionMap(values:Map<String,CollaborativeRevision>)=JSONObject(values.mapValues{(_,r)->JSONObject().put("version",r.version).put("text",r.text)}).toString()
private fun readMultiRevisionMap(raw:String):Map<String,CollaborativeRevision>{
    val obj=JSONObject(raw);require(obj.length()<=8);return obj.keys().asSequence().associateWith{path->val row=obj.getJSONObject(path);CollaborativeRevision(row.getLong("version"),remoteDevPath(path),row.getString("text"))}
}
private fun multiTextMap(raw:String):Map<String,String>{
    val obj=JSONObject(raw);require(obj.length()<=8);return obj.keys().asSequence().associateWith{path->val text=obj.getString(path);CollaborativeRevision(0,remoteDevPath(path),text);text}
}
@Composable
internal fun Bench.multiCollaborationPage(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var mode by remember(run.workspace){mutableStateOf("Host")}
    var addresses by remember{mutableStateOf(emptyList<String>())}
    var host by remember{mutableStateOf("")}
    var files by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    val selected=remember(run.workspace){mutableStateListOf<String>()}
    val originals=remember(run.workspace){mutableStateMapOf<String,String>()}
    val bases=remember(run.workspace){mutableStateMapOf<String,CollaborativeRevision>()}
    val drafts=remember(run.workspace){mutableStateMapOf<String,String>()}
    val conflicts=remember(run.workspace){mutableStateMapOf<String,CollaborativeRevision>()}
    var paths by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var current by remember(run.workspace){mutableStateOf("")}
    var invitation by remember{mutableStateOf("")}
    var incoming by remember{mutableStateOf("")}
    var server by remember(run.workspace){mutableStateOf<MultiCollaborationServer?>(null)}
    var joined by remember(run.workspace){mutableStateOf(false)}
    var note by remember(run.workspace){mutableStateOf("")}
    val liveServer by rememberUpdatedState(server);val liveJoin by rememberUpdatedState(joined)
    DisposableEffect(run.workspace){onDispose{liveServer?.close();if(liveServer!=null||liveJoin)run.cancel()}}
    val saveLock=remember(run.workspace){Mutex()}
    var persistedId by remember(run.workspace){mutableStateOf("")}
    var sessionId by remember(run.workspace){mutableStateOf("")}
    suspend fun persistLocal():Unit=saveLock.withLock{
        if(paths.isEmpty()&&bases.isEmpty())return@withLock
        val payload=mapOf("mode" to mode,"originals" to JSONObject(originals.toMap()).toString(),"bases" to multiRevisionMap(bases.toMap()),
            "drafts" to JSONObject(drafts.toMap()).toString(),"conflicts" to multiRevisionMap(conflicts.toMap()),
            "session" to sessionId,"paths" to org.json.JSONArray(paths).toString())
        val digest=sourceFingerprint(payload)
        if(digest!=persistedId){withContext(Dispatchers.IO){run.records.save(multiDraftSlot,payload)};persistedId=digest}
    }
    fun acceptRemote(path:String,remote:CollaborativeRevision){
        require(remote.path==path)
        when(multiCollabDisposition(bases[path],drafts[path],conflicts[path],remote)){
            MultiCollabDisposition.NEW,MultiCollabDisposition.REFRESH->{bases[path]=remote;drafts[path]=remote.text}
            MultiCollabDisposition.CONFLICT->conflicts[path]=remote
            MultiCollabDisposition.UNCHANGED->Unit
        }
    }
    LaunchedEffect(open,run.workspace){
        if(open&&bases.isEmpty()){
            val data=withContext(Dispatchers.IO){runCatching{run.records.read(multiDraftSlot)}.getOrDefault(emptyMap())}
            if(data.isNotEmpty())runCatching{
                val savedBases=readMultiRevisionMap(data.getValue("bases"));val savedDrafts=multiTextMap(data.getValue("drafts"))
                require(savedBases.keys==savedDrafts.keys)
                val savedMode=data.getValue("mode").also{require(it in setOf("Host","Join"))}
                val savedOriginals=multiTextMap(data.getValue("originals"));val savedConflicts=readMultiRevisionMap(data.getValue("conflicts"))
                val savedSession=data["session"].orEmpty().also{require(it.isEmpty()||it.matches(Regex("[a-f0-9]{64}")))}
                val savedPaths=data["paths"]?.let{raw->
                    val values=ContractJson(raw).parse() as? List<*> ?:error("Invalid stored paths")
                    values.map{remoteDevPath(it as? String ?:error("Invalid path."))}
                }?:savedBases.keys.sorted()
                require(savedPaths.size<=8&&savedPaths.distinct().size==savedPaths.size&&savedPaths.all{isAiWorkspaceTextFile(it)}&&savedPaths.containsAll(savedBases.keys))
                require(savedConflicts.keys.all{it in savedBases}&&(savedMode!="Host"||savedOriginals.keys==savedBases.keys))
                require(savedConflicts.all{(path,row)->row.version>savedBases.getValue(path).version})
                mode=savedMode;sessionId=savedSession
                originals.putAll(savedOriginals);bases.putAll(savedBases);drafts.putAll(savedDrafts)
                conflicts.putAll(savedConflicts);paths=savedPaths;current=paths.firstOrNull().orEmpty();persistedId=sourceFingerprint(data)
                note="Recovered local collaboration drafts; no peer session resumed. A joined draft can reconnect only to its original still-live invitation; otherwise export a review copy."
            }.onFailure{note="Saved collaboration draft could not be restored."}
        }
    }
    LaunchedEffect(server){
        val active=server?:return@LaunchedEffect
        while(isActive){active.draft.snapshots().forEach{(path,row)->acceptRemote(path,row)};try{persistLocal()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){note="Local draft checkpoint unavailable; current in-memory draft retained."};delay(700)}
    }
    LaunchedEffect(open,server,joined,drafts.toMap(),conflicts.toMap(),bases.toMap(),originals.toMap()){
        if(open&&server==null&&!joined&&bases.isNotEmpty()){
            try{delay(250);persistLocal()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){note="Local draft checkpoint unavailable."}
        }
    }
    OutlinedButton({open=!open;if(open)addresses=localTransferAddresses()},enabled=idle){Text(if(open)"Hide multi-file collaboration" else "Multi-file collaborative coding")}
    if(!open)return
    Note("Share two to eight selected saved text files with intended private-network peers using an authenticated encrypted five-minute session. Each file has an independent accepted version, so edits to different files do not conflict. Same-file concurrent edits preserve both versions for explicit resolution. Local draft checkpoints survive reopening; only host separately reviews atomic final source save. No remote terminal, accounts or automatic source changes.")
    if(bases.isEmpty()&&paths.isEmpty())choices(listOf("Host","Join"),mode){mode=it}
    if(mode=="Host"&&bases.isEmpty()&&paths.isEmpty()){
        TextButton({addresses=localTransferAddresses()},enabled=idle){Text("Refresh private addresses")}
        Row(Modifier.horizontalScroll(rememberScrollState())){addresses.forEach{address->FilterChip(host==address,{host=address},{Text(address)},enabled=idle)}}
        operatingTask(AstraSystem.CLOUD,"Select saved files for multi-file session"){
            require(ChatTool.READ in enabled())
            files=readSources().filter{(path,text)->text.length<=32000&&runCatching{remoteDevPath(path)}.isSuccess}.toSortedMap().entries.take(150).associate{it.key to it.value}
            selected.clear();"Select two to eight files."
        }
        files.keys.forEach{path->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Checkbox(path in selected,{if(it&&selected.size<8)selected.add(path)else if(!it)selected.remove(path)},enabled=idle)
            Text(path)
        }}
        Button({
            val pathsToShare=selected.toList();val address=host
            actionFor(AstraSystem.CLOUD,"Start multi-file collaborative session"){
                require(ChatTool.READ in enabled()&&ChatTool.WEB in enabled())
                check(!dirty()&&!pending)
                val source=readSources();val exact=pathsToShare.associateWith{requireNotNull(source[it])}
                require(exact.values.all{it.length<=32000})
                check(gate.review("Share selected live source drafts?",address+"\n"+exact.entries.joinToString("\n"){it.key+" · SHA "+syncHash(it.value)}+
                    "\nAny private invitation holder can read and edit these in-memory files. Original files stay unchanged until separate host review.","Start session"))
                require(ChatTool.READ in enabled()&&ChatTool.WEB in enabled()){"Collaboration permission changed."}
                var allocated:MultiCollaborationServer?=null
                try{withContext(Dispatchers.IO){allocated=MultiCollaborationServer(address,MultiCollaborationDraft(exact))}}
                catch(cancelled:CancellationException){allocated?.close();allocated?.invite?.destroy();throw cancelled}
                val session=requireNotNull(allocated)
                try{
                    originals.putAll(exact);paths=exact.keys.sorted();current=paths.first()
                    session.draft.snapshots().forEach{(path,row)->bases[path]=row;drafts[path]=row.text}
                    server=session;sessionId=multiCollabSessionId(session.invite);invitation=multiCollabInvite(session.invite);note="Hosting"
                    cancellableTransfer(session){checkActive->session.serve(300){checkActive();require(ChatTool.READ in enabled()&&ChatTool.WEB in enabled()){"Collaboration permission changed."}}}
                    "Host session ended; review final source changes."
                }finally{
                    session.draft.snapshots().forEach{(path,row)->acceptRemote(path,row)}
                    server=null;invitation="";session.close();session.invite.destroy();note="Session ended"
                    withContext(NonCancellable){persistLocal()}
                }
            }
        },enabled=idle&&selected.size in 2..8&&host in addresses){Text("Review and host selected files")}
    }
    if(invitation.isNotBlank()){SelectionContainer{Text(invitation)};TextButton(run::cancel){Text("End session")}}
    if(mode=="Join"&&!joined){
        if(paths.isNotEmpty()&&sessionId.isEmpty())Note("Legacy retained draft has no session identity; export a review copy before starting a new collaboration.")
        else if(paths.isNotEmpty())Note("Rejoin only with the original still-active invitation. A different invitation cannot replace retained revisions.")
        OutlinedTextField(incoming,{incoming=it.take(150)},label={Text("Private multi-file invitation")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=idle)
        Button({
            val raw=incoming;incoming=""
            actionFor(AstraSystem.CLOUD,"Join multi-file collaboration"){
                require(ChatTool.WEB in enabled())
                val invite=parseMultiCollabInvite(raw)
                try{
                    val identity=multiCollabSessionId(invite)
                    require(paths.isEmpty()||sessionId==identity){"Retained drafts belong to another or legacy session; export or discard them first."}
                    check(gate.review("Join encrypted multi-file drafts?",invite.host+":"+invite.port+"\nOnly intended selected source drafts. No local source writes or provider calls. Retained drafts may be proposed only to this exact original session.","Join"))
                    require(ChatTool.WEB in enabled()){"Collaboration network permission changed."}
                    val initial=MultiCollaborationClient(invite)
                    val catalog=cancellableTransfer(initial){active->initial.list{active();require(ChatTool.WEB in enabled()){"Collaboration permission changed."}}}
                    val remotePaths=catalog.map{it.path}.sorted()
                    require(paths.isEmpty()||paths.sorted()==remotePaths){"Shared path list differs from the retained session."}
                    require(catalog.all{f->f.version>=((conflicts[f.path]?:bases[f.path])?.version?:0L)}){"Shared revision regressed."}
                    sessionId=identity;paths=remotePaths;current=if(current in paths) current else paths.first();joined=true;note="Connected"
                    val deadline=System.nanoTime()+300_000_000_000L
                    while(System.nanoTime()<deadline){
                        require(ChatTool.WEB in enabled()){"Collaboration network permission changed."}
                        val targets=(listOf(current)+paths.filter{drafts[it]!=bases[it]?.text}+paths).distinct().filter{it.isNotBlank()}
                        for(path in targets){
                            require(ChatTool.WEB in enabled()){"Collaboration network permission changed."}
                            val base=bases[path]
                            val sent=drafts[path]
                            val pending=base!=null&&sent!=null&&sent!=base.text&&!conflicts.containsKey(path)
                            val client=MultiCollaborationClient(invite)
                            if(pending){
                                val reply=cancellableTransfer(client){active->client.edit(path,requireNotNull(base).version,requireNotNull(sent)){active();require(ChatTool.WEB in enabled()){"Collaboration permission changed."}}}
                                if(!reply.accepted)acceptRemote(path,reply.revision)
                                else{bases[path]=reply.revision;if(drafts[path]==sent)drafts[path]=reply.revision.text}
                            }else{
                                val remote=cancellableTransfer(client){active->client.read(path){active();require(ChatTool.WEB in enabled()){"Collaboration permission changed."}}}
                                acceptRemote(path,remote)
                            }
                        }
                        persistLocal()
                        // Poll all selected files, not only the visible tab. Scale cadence to the bounded request budget.
                        delay(maxOf(700L,paths.size*500L))
                    }
                    "Peer session ended; local drafts retained."
                }finally{joined=false;invite.destroy();note="Disconnected · local drafts retained";withContext(NonCancellable){persistLocal()}}
            }
        },enabled=idle&&incoming.startsWith("astra-collab-2:")&&(paths.isEmpty()||sessionId.isNotEmpty())){Text(if(paths.isEmpty()) "Review and join" else "Review and rejoin original session")}
    }
    if(joined)TextButton(run::cancel){Text("Leave session")}
    if(paths.isNotEmpty()){
        Note(note+" · "+conflicts.size+" conflicts")
        Row(Modifier.horizontalScroll(rememberScrollState())){paths.forEach{path->FilterChip(current==path,{current=path},{Text(path.substringAfterLast('/')+if(path in conflicts)" !" else "")})}}
        bases[current]?.let{base->
            Note(current+" · revision "+base.version)
            OutlinedTextField(drafts[current].orEmpty(),{next->
                if(next.length<=32000&&cleaned(next)==next){
                    val path=current;drafts[path]=next
                    val session=server
                    if(session!=null&&path !in conflicts){
                        val currentBase=requireNotNull(bases[path])
                        val reply=session.draft.propose(path,currentBase.version,next)
                        if(reply.accepted)bases[path]=reply.revision else conflicts[path]=reply.revision
                    }
                }
            },modifier=Modifier.fillMaxWidth().heightIn(min=160.dp,max=360.dp),label={Text("Selected local draft")},enabled=server!=null||joined||idle)
            conflicts[current]?.let{remote->
                Note("Concurrent change: local text retained.")
                SelectionContainer{Text(remote.text)}
                Row{
                    TextButton({bases[current]=remote;drafts[current]=remote.text;conflicts.remove(current)}){Text("Use shared")}
                    TextButton({
                        val path=current;val session=server
                        if(session!=null){
                            val reply=session.draft.propose(path,remote.version,drafts[path].orEmpty())
                            if(reply.accepted){bases[path]=reply.revision;conflicts.remove(path)}else conflicts[path]=reply.revision
                        }else if(joined||idle){bases[path]=remote;conflicts.remove(path)}
                    },enabled=joined||server!=null||idle){Text(if(joined||server!=null)"Keep local and propose" else "Keep local draft")}
                }
            }
        }
        if(mode=="Host"&&server==null&&conflicts.isEmpty()&&originals.isNotEmpty())operatingTask(AstraSystem.CLOUD,"Review and save all changed collaborative files"){
            require(ChatTool.READ in enabled()&&ChatTool.WRITE in enabled());check(!dirty()&&!pending)
            val changes=originals.mapNotNull{(path,old)->drafts[path]?.takeIf{it!=old}?.let{Revision(path,old,it)}}
            require(changes.isNotEmpty())
            val local=readSources();require(changes.all{local[it.path]==it.before}){"Saved source changed; nothing overwritten."}
            check(gate.review("Apply collaborative batch?",changes.joinToString("\n\n"){it.path+" · before "+syncHash(requireNotNull(it.before))+" · after "+syncHash(requireNotNull(it.after))+"\n"+it.diff().take(2000)}+
                "\nInspect complete drafts using the file selector. Atomic reviewed source update only.","Apply batch"))
            checkpoint();applyBatch(changes,true)
            changes.forEach{originals[it.path]=requireNotNull(it.after)}
            persistLocal();"Saved "+changes.size+" reviewed files."
        }
        if(idle&&drafts.isNotEmpty()){
            input("multiCollabExportFolder","New local review-copy folder")
            operatingTask(AstraSystem.CLOUD,"Export retained drafts as new review copies",get("multiCollabExportFolder").matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,47}"))){
                val folder=get("multiCollabExportFolder")
                val exact=drafts.toMap().mapKeys{(path,_)->folder+"/"+remoteDevPath(path)}
                require(exact.isNotEmpty()&&exact.size<=8&&exact.values.all{cleaned(it)==it})
                check(gate.review("Create retained draft review copies?",exact.entries.joinToString("\n"){it.key+" · SHA "+syncHash(it.value)}+
                    "\nNew files only; original and peer files are not changed. Missing/unloaded drafts are not inferred as deletions.","Create review copies"))
                makeFiles(exact)
                "Created "+exact.size+" reviewed new files. Original collaboration checkpoint retained."
            }
        }
        if(idle)operatingTask(AstraSystem.CLOUD,"Discard local multi-file drafts"){
            check(gate.review("Discard retained drafts?","Only local collaboration draft checkpoints removed; project and peer files unchanged.","Discard"))
            bases.clear();drafts.clear();conflicts.clear();originals.clear();paths=emptyList();current="";sessionId=""
            withContext(Dispatchers.IO){records.save(multiDraftSlot,emptyMap())};persistedId="";"Discarded local draft snapshots."
        }
    }
}
