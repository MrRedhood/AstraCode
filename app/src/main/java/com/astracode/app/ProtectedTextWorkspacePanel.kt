package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun Bench.protectedTextWorkspacePanel(){
    var open by remember(run.workspace){mutableStateOf(false)}
    var existing by remember(run.workspace){mutableStateOf(false)}
    var activeLease by remember(run.workspace){mutableStateOf<ProtectedLease?>(null)}
    var paths by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf("")}
    var newPath by remember(run.workspace){mutableStateOf("")}
    var recoveryPath by remember(run.workspace){mutableStateOf("")}
    var saved by remember(run.workspace){mutableStateOf<String?>(null)}
    var draft by remember(run.workspace){mutableStateOf("")}
    var baseToken by remember(run.workspace){mutableStateOf("missing")}
    var hasPreview by remember(run.workspace){mutableStateOf(false)}
    var stale by remember(run.workspace){mutableStateOf(false)}
    var durability by remember(run.workspace){mutableStateOf(ProtectedDraftDurability.RETAINED)}
    var visible by remember(run.workspace){mutableStateOf(false)}
    var exportName by remember(run.workspace){mutableStateOf("vault-export")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    fun clearView(){
        selected="";saved=null;draft="";baseToken="missing";hasPreview=false;stale=false;visible=false;recoveryPath=""
    }
    fun currentPreview()=ProtectedPreviewDraft(selected,baseToken,draft)
    // No decrypted text survives page disposal in Compose state. The last
    // enqueued draft belongs to an independent IO queue and remains recoverable.
    DisposableEffect(run.workspace,open){onDispose{clearView()}}
    LaunchedEffect(run.workspace,open,run.active){
        if(open&&!run.active){
            loaded=false
            try{
                val result=withContext(Dispatchers.IO){ProtectedTextWorkspace(run.records).let{Triple(it.exists(),it.paths(),protectedLeaseRead(run.records))}}
                existing=result.first;paths=result.second;activeLease=result.third
                if(existing&&activeLease==null){
                    val recovered=ProtectedDraftQueue.load(run.workspace,run.records)
                    if(recovered!=null){
                        val actual=withContext(Dispatchers.IO){ProtectedTextWorkspace(run.records).read(recovered.path)}
                        // Do not replace user's currently open editing state
                        // unless this is a reopened or explicitly retained draft.
                        if(selected!=recovered.path||!hasPreview||draft!=recovered.text){
                            selected=recovered.path;draft=recovered.text;visible=false
                        }
                        saved=actual;baseToken=recovered.base;hasPreview=true;stale=!recovered.matches(actual)
                        durability=ProtectedDraftQueue.status(run.workspace)
                    }
                }
                loaded=true
            }catch(e:CancellationException){throw e}catch(_:Exception){report="Protected workspace or encrypted preview unavailable; no draft discarded."}
        }
    }
    LaunchedEffect(run.workspace,open,hasPreview){
        while(open&&hasPreview&&isActive){
            durability=ProtectedDraftQueue.status(run.workspace);delay(350L)
        }
    }
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide protected text workspace" else "AstraVault · encrypted working documents")}
    if(!open)return
    Note("Independent, Android Keystore encrypted text workspace. Unsaved preview drafts are queued for encrypted local retention across page/workspace navigation; they are never applied to the stored document. Abrupt process termination before pending encryption finishes may lose the final edit. Explicit Save/Discard settles the exact preview locally. No terminal, model or compilation while sealed.")
    if(!loaded)return
    if(activeLease!=null){Note("A plaintext working copy is currently unlocked. Return to the protected lease panel and relock before editing protected originals.");return}
    if(!existing){
        operatingTask(AstraSystem.CORE,"Create empty protected workspace"){
            require(latest?.invoke()?.privateProject==true)
            withContext(Dispatchers.IO){ProtectedTextWorkspace(records).create()}
            existing=true;paths=emptyList();"Encrypted text workspace created."
        }
        operatingTask(AstraSystem.CORE,"Copy eligible saved source to protected workspace"){
            require(latest?.invoke()?.privateProject==true)
            authorize(ChatTool.READ,"Copy eligible saved files into encrypted text workspace")
            check(!dirty()&&!pending)
            check(gate.review("Create encrypted copy of eligible project source?","The original remains ordinary plaintext and unchanged. Copy excludes unsupported/protected/binary/generated files. The vault is not a build working directory.","Copy"))
            val files=readSources()
            withContext(Dispatchers.IO){ProtectedTextWorkspace(records).create(files)}
            existing=true;paths=files.keys.sorted();"Protected copies created; original source unchanged."
        }
        return
    }
    val changed=selected.isNotBlank()&&saved!=draft
    val unresolved=changed||hasPreview||stale
    fun openDocument(path:String){
        actionFor(AstraSystem.CORE,"Open protected document"){
            require(latest?.invoke()?.privateProject==true)
            val key=protectedWorkspacePath(path)
            val actual=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).read(key)}
            selected=key;saved=actual;draft=actual.orEmpty();baseToken=protectedDraftBase(actual);visible=false;stale=false;hasPreview=false
            "Protected document opened locally."
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(max=180.dp).verticalScroll(rememberScrollState())){
        paths.take(100).forEach{path->TextButton({openDocument(path)},enabled=idle&&!unresolved){Text(path)}}
        if(paths.size>100)Note("First 100 paths shown. Enter exact path below to open another document.")
    }
    OutlinedTextField(newPath,{newPath=it.take(200)},label={Text("Exact protected path")},modifier=Modifier.fillMaxWidth(),enabled=idle&&!unresolved,singleLine=true)
    button("Open or create protected document",!unresolved&&runCatching{protectedWorkspacePath(newPath)}.isSuccess){openDocument(newPath)}
    if(selected.isNotBlank()){
        Text(selected)
        if(hasPreview)Note(when(durability){
            ProtectedDraftDurability.ENCRYPTING->"Encrypting local preview…"
            ProtectedDraftDurability.RETAINED->"Encrypted preview retained; stored document unchanged."
            ProtectedDraftDurability.RETRY_NEEDED->"Could not encrypt latest preview. Keep AstraCode open; retry or explicitly save. The pending draft is in process memory."
        })
        if(stale)Note("Recovered preview is based on a different saved version. Original cannot be overwritten. Save recovered text as a NEW protected document or discard preview.")
        TextButton({visible=!visible},enabled=idle){Text(if(visible)"Mask document" else "Reveal for local editing")}
        OutlinedTextField(draft,{next->
            draft=next.take(524288)
            hasPreview=true
            durability=ProtectedDraftDurability.ENCRYPTING
            ProtectedDraftQueue.enqueue(run.workspace,run.records,currentPreview())
        },modifier=Modifier.fillMaxWidth().heightIn(min=160.dp,max=280.dp),
            label={Text("Protected text preview")},enabled=idle&&visible,visualTransformation=if(visible)androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation())
        if(!wellFormedProtectedText(draft))Note("Preview retains exact editor characters. Repair invalid Unicode before saving the stored document.")
        if(hasPreview&&durability==ProtectedDraftDurability.RETRY_NEEDED){
            operatingTask(AstraSystem.CORE,"Retry encrypted preview retention"){
                ProtectedDraftQueue.settle(workspace,records,currentPreview())
                durability=ProtectedDraftDurability.RETAINED
                "Encrypted preview retained; stored document unchanged."
            }
        }
        operatingTask(AstraSystem.CORE,"Save encrypted text",changed&&!stale&&wellFormedProtectedText(draft)){
            val preview=currentPreview();val expected=saved
            check(preview.matches(expected)){"Preview base changed; reopen recovered preview."}
            ProtectedDraftQueue.settle(workspace,records,preview)
            paths=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).apply{save(preview.path,expected,preview.text)}.paths()}
            saved=preview.text;visible=false
            try{
                ProtectedDraftQueue.clearExact(workspace,records,preview)
                baseToken=protectedDraftBase(saved);hasPreview=false;stale=false
                "Protected document saved encrypted."
            }catch(_:Exception){
                stale=true;hasPreview=true
                "Document saved encrypted; redundant preview retained for explicit discard. No data lost."
            }
        }
        if(stale){
            OutlinedTextField(recoveryPath,{recoveryPath=it.take(200)},modifier=Modifier.fillMaxWidth(),label={Text("Different new protected path")},enabled=idle,singleLine=true)
            operatingTask(AstraSystem.CORE,"Save recovered preview as new protected file",recoveryPath!=selected&&runCatching{protectedWorkspacePath(recoveryPath)}.isSuccess&&wellFormedProtectedText(draft)){
                val preview=currentPreview()
                val target=protectedWorkspacePath(recoveryPath)
                check(gate.review("Save recovered text as a new encrypted document?",target+"\nExisting "+preview.path+" will not be overwritten.","Save new"))
                ProtectedDraftQueue.settle(workspace,records,preview)
                paths=withContext(Dispatchers.IO){
                    ProtectedTextWorkspace(records).apply{check(read(target)==null){"A document already exists at this path."};save(target,null,preview.text)}.paths()
                }
                try{
                    ProtectedDraftQueue.clearExact(workspace,records,preview)
                    selected=target;saved=preview.text;draft=preview.text;baseToken=protectedDraftBase(saved);hasPreview=false;stale=false;visible=false
                    "Recovered preview saved as new encrypted document. Original unchanged."
                }catch(_:Exception){"New protected document saved; original stale preview remains encrypted for explicit discard."}
            }
        }
        operatingTask(AstraSystem.CORE,"Discard protected preview",unresolved){
            val preview=currentPreview()
            check(gate.review("Discard unsaved protected preview?",preview.path+"\nStored encrypted document is not changed. Discard only this exact preview.","Discard"))
            ProtectedDraftQueue.clearExact(workspace,records,preview)
            val actual=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).read(preview.path)}
            saved=actual;draft=actual.orEmpty();baseToken=protectedDraftBase(actual);hasPreview=false;stale=false;visible=false
            if(actual==null)selected=""
            "Only the encrypted preview was discarded."
        }
        if(saved!=null&&!unresolved){
            operatingTask(AstraSystem.CORE,"Remove selected protected file"){
                val path=selected;val before=saved
                check(gate.review("Remove encrypted document?",path+"\nOnly the selected stored document is removed.","Remove"))
                paths=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).apply{save(path,before,null)}.paths()}
                clearView()
                "Protected document removed."
            }
        }
    }
    OutlinedTextField(exportName,{exportName=it.take(60)},label={Text("New ordinary plaintext folder")},enabled=idle&&!unresolved,modifier=Modifier.fillMaxWidth())
    operatingTask(AstraSystem.CORE,"Review export of eligible plaintext copy",!unresolved&&exportName.matches(Regex("[A-Za-z0-9_-]{1,60}"))){
        check(!dirty()&&!pending&&!prefs.getBoolean("chat-plan-$workspace",false))
        val files=withContext(Dispatchers.IO){ProtectedTextWorkspace(records).plainExport(exportName)}
        check(!storage.exists(exportName))
        check(gate.review("Export ordinary unencrypted files?",files.keys.take(15).joinToString("\n")+
            "\n"+files.size+" eligible nonsecret files will be written into a new ordinary directory. The encrypted originals stay in the vault. Continue only if you want a plaintext build copy.","Export plaintext"))
        makeFiles(files)
        "Plaintext project copy created; protected source remains encrypted."
    }
}
