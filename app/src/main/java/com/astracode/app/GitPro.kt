package com.astracode.app

import android.content.Context
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.connectors.GitSummary
import com.astracode.connectors.WorkspaceGit
import com.astracode.terminal.TerminalCommandRunner
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

private fun gitProKey(root:File)=gitProDigest(root.canonicalPath)
private data class NativeGitPro(val client:GitProClient,val scratch:File)
private fun openGitPro(context:Context,root:File):NativeGitPro{
    val runtime=TermuxShell.get(context)
    val bin=File(runtime.prefix,"bin/git")
    require(bin.canExecute()){"Install the compatible Git toolchain before opening advanced native Git operations."}
    val worktreeHome=File(context.filesDir.canonicalFile,"git-pro-worktrees")
    require(worktreeHome.canonicalFile==worktreeHome.absoluteFile&&(worktreeHome.isDirectory||worktreeHome.mkdirs()))
    val worktrees=File(worktreeHome,gitProKey(root))
    require(worktrees.canonicalFile==worktrees.absoluteFile&&(worktrees.isDirectory||worktrees.mkdir()))
    val cache=context.cacheDir.canonicalFile
    cache.listFiles()?.filter{it.name.startsWith("git-pro-")&&it.isDirectory&&it.canonicalFile==it.absoluteFile&&System.currentTimeMillis()-it.lastModified()>86_400_000L}?.take(12)?.forEach{old->
        runCatching{Files.walk(old.toPath()).use{paths->paths.sorted(java.util.Comparator.reverseOrder()).forEach{Files.deleteIfExists(it)}}}
    }
    val scratch=Files.createTempDirectory(cache.toPath(),"git-pro-").toFile().canonicalFile
    try{
        val prefs=context.getSharedPreferences("git_identity",Context.MODE_PRIVATE)
        val name=prefs.getString("name","").orEmpty().trim()
        val mail=prefs.getString("email","").orEmpty().trim()
        val identity=if(name.length in 1..120&&mail.length in 3..180&&'@' in mail&&!(name+mail).any(Char::isISOControl))
            listOf("-c","user.name="+name,"-c","user.email="+mail)else emptyList()
        val runner=TerminalCommandRunner(scratch,maxOutputCharacters=262144,maximumTimeoutMillis=120_000,
            shellOverride=runtime.bash,shellEnvironment=runtime.environment(root))
        val client=GitProClient(root.canonicalFile,scratch,worktrees){arguments,environment->
            val command="ulimit -f 131072 || exit 125; "+environment.entries.joinToString(" "){(key,value)->key+"="+terminalShellQuote(value)}+" "+
                (listOf(bin.path)+identity+arguments).joinToString(" ",transform=::terminalShellQuote)
            require(command.length<=8192){"This operation exceeds the command limit"}
            val result=runner.execute(command,timeoutMillis=90_000)
            GitProResult(result.exitCode,result.standardOutput,result.standardError,result.outputTruncated)
        }
        client.version()
        return NativeGitPro(client,scratch)
    }catch(e:Exception){scratch.deleteRecursively();throw e}
}

/** Local app-commit hooks: deterministic policies, not execution of arbitrary project hooks. */
internal class GitProHooks(context:Context,root:File){
    private val pref=context.getSharedPreferences("git-pro-hooks",Context.MODE_PRIVATE)
    private val key=gitProKey(root)
    fun checkWhitespace()=pref.getBoolean(key+".whitespace",false)
    fun recordReceipt()=pref.getBoolean(key+".receipt",false)
    fun set(check:Boolean,record:Boolean){require(pref.edit().putBoolean(key+".whitespace",check).putBoolean(key+".receipt",record).commit())}
    fun beforeCommit(git:WorkspaceGit,summary:GitSummary){
        if(!checkWhitespace())return
        for(path in summary.staged){
            val preview=git.diffPreview(path,true)
            if(!preview.checksNewContent)continue
            require(!preview.truncated){"Pre-commit whitespace check needs a smaller staged patch: "+path}
            require(preview.kind!=com.astracode.connectors.GitDiffKind.UNAVAILABLE){"Pre-commit whitespace check cannot read staged text: "+path}
            val added=if(preview.kind!=com.astracode.connectors.GitDiffKind.PATCH)preview.text.lineSequence()
                else sequence {
                    var hunk=false
                    for(line in preview.text.lineSequence()){
                        if(line.startsWith("diff --git "))hunk=false
                        if(line.startsWith("@@ "))hunk=true
                        else if(hunk&&line.startsWith("+"))yield(line.drop(1))
                    }
                }
            require(added.none{it.endsWith(' ')||it.endsWith('\t')}){"Pre-commit whitespace check found trailing whitespace in "+path}
        }
    }
    fun afterCommit(id:String):Boolean{
        if(!recordReceipt())return true
        return pref.edit().putString(key+".last",gitProId(id)+" · "+System.currentTimeMillis()).commit()
    }
    fun lastReceipt()=pref.getString(key+".last","").orEmpty()
}
private class GitProReviewNotes(context:Context,root:File){
    private val prefs=context.getSharedPreferences("git-pro-review",Context.MODE_PRIVATE)
    private val key=gitProKey(root)
    fun load(digest:String)=prefs.getString(key+"."+digest,"").orEmpty()
    fun save(digest:String,text:String){
        require(digest.matches(Regex("[a-f0-9]{64}"))&&text.length in 1..1200&&!terminalRetentionSensitive("",text))
        // Only local notes are stored; never persist a source patch or credentials.
        val prefix=key+"."
        val all=prefs.all.keys.filter{it.startsWith(prefix)}
        require(all.size<100||prefix+digest in all){"At most 100 local notes per project. Remove old notes first."}
        require(prefs.edit().putString(prefix+digest,text).commit())
    }
    fun remove(digest:String){require(prefs.edit().remove(key+"."+digest).commit())}
}
private fun gitProShow(text:String)=safeTerminalDisplay(text.takeLast(6000))

@Composable
internal fun GitProCard(title:String,detail:String="",content:@Composable ColumnScope.()->Unit){
    OutlinedCard(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,style=MaterialTheme.typography.titleMedium)
            if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
internal data class GitProMutationGate(val tryBegin:()->Boolean,val finish:suspend ()->Unit)

@Composable
internal fun GitProPanel(root:File,dirty:Boolean,mutationGate:GitProMutationGate?=null){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var native by remember(root){mutableStateOf<NativeGitPro?>(null)}
    var error by remember(root){mutableStateOf("")}
    var revision by remember(root){mutableIntStateOf(0)}
    var page by remember(root){mutableStateOf("Stage")}
    var graph by remember(root){mutableStateOf(false)}
    val tasks=rememberGitProTasks(mutationGate)
    val git=remember(root){WorkspaceGit(root)}
    LaunchedEffect(root,revision){
        error="";native=null
        try{native=runInterruptible(Dispatchers.IO){openGitPro(context,root)}}
        catch(e:CancellationException){throw e}catch(e:Exception){error=gitProShow(e.message.orEmpty()).ifBlank{"Native Git is unavailable."}}
    }
    val active=native
    GitProCard("AstraGit Pro","A local Git workstation. Reviewing a change never fetches or pushes. Native operations use the selected private repository and block remote Git protocols, executable Git drivers and automatic commit/tag signing. Trusted repository code remains subject to Android permissions."){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(Icons.Outlined.AccountTree,null,tint=MaterialTheme.colorScheme.primary)
            Text(root.name,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
            if(git.initialized())TextButton({graph=true},enabled=tasks.job==null){Text("Commit graph")}
        }
        if(dirty)Note("Save open editor drafts before changing Git.")
        if(mutationGate==null)Note("Local ref or working-file changes require the active workspace mutation gate.")
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf("Stage","Branches","Tags","Transfer","Rebase","Stash","Worktrees","Reflog","Review","Hooks","Doctor","Bundle").forEach{mode->
                FilterChip(page==mode,{page=mode},{Text(mode)},enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-"+mode.lowercase()))
            }
        }
    }
    if(graph)CommitGraphDialog(git){graph=false}
    if(page=="Hooks"){GitProHookPanel(root);return}
    if(active==null){
        if(error.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
        else GitProCard("Native Git setup",error){
            if(page=="Branches")Note("Local Branch Desk requires a compatible installed Git executable.")
            if(page=="Tags")Note("Release Tag Desk requires a compatible installed Git executable.")
            if(page=="Transfer")Note("Reviewed Commit Transfer requires a compatible installed Git executable.")
            Button({revision++}){Text("Retry installed Git")}
        }
        return
    }
    key(active,page){
        when(page){
            "Stage"->GitProStagePanel(active.client,dirty,tasks)
            "Branches"->GitProBranchDeskPanel(active.client,dirty,tasks)
            "Tags"->GitProTagDeskPanel(active.client,dirty,tasks)
            "Transfer"->GitProTransferPanel(active.client,root,dirty,tasks)
            "Rebase"->GitProRebasePanel(active.client,dirty,tasks)
            "Stash"->GitProStashPanel(active.client,dirty,tasks)
            "Worktrees"->GitProWorktreePanel(active.client,dirty,tasks)
            "Reflog"->GitProReflogPanel(active.client,dirty,tasks)
            "Review"->GitProReviewPanel(active.client, root,tasks)
            "Doctor"->GitProDoctorPanel(active.client,tasks)
            "Bundle"->GitProBundlePanel(active,dirty,tasks)
        }
    }
}
/** UI-local task state keeps blocking native work off the Compose rendering thread. */
internal class GitProUiTasks(private val scope:CoroutineScope,private val currentGate:()->GitProMutationGate?){
    var job by mutableStateOf<Job?>(null)
        private set
    var status by mutableStateOf("")
    val canMutate get()=currentGate()!=null
    fun <T> run(operation:()->T,done:(T)->Unit){
        if(job!=null)return
        start({operation()},done,null)
    }
    fun <T> mutate(operation:()->T,done:(T)->Unit):Boolean=
        mutateCancellable({operation()},done)

    fun <T> mutateCancellable(operation:(()->Boolean)->T,done:(T)->Unit):Boolean{
        if(job!=null)return false
        val gate=currentGate()
        if(gate==null){status="Open Git from the active private workspace before changing refs or files.";return false}
        if(!runCatching{gate.tryBegin()}.getOrDefault(false)){status="Save open drafts and finish other managed workspace tasks before changing Git.";return false}
        start(operation,done,gate)
        return true
    }
    private fun <T> start(operation:(()->Boolean)->T,done:(T)->Unit,gate:GitProMutationGate?){
        // Undispatched entry guarantees the acquired host gate is released even if the
        // composable is cancelled before the blocking command begins.
        val launched=scope.launch(start=CoroutineStart.UNDISPATCHED){
            status=""
            val taskJob=currentCoroutineContext()[Job]
            try {
                val result=runInterruptible(Dispatchers.IO){
                    operation { taskJob?.isActive == false || Thread.currentThread().isInterrupted }
                }
                done(result)
            }
            catch(e:CancellationException){status="Cancelled. Refresh before another operation.";throw e}
            catch(e:Exception){status=gitProShow(e.message?:"Git operation failed.")}
            finally{
                if(gate!=null){
                    try{withContext(NonCancellable){gate.finish()}}
                    catch(e:Exception){status=(status+"\nWorkspace refresh could not be confirmed. Reopen the project before editing.").trim().takeLast(6000)}
                }
                job=null
            }
        }
        job=launched.takeIf{it.isActive}
    }
    fun cancel(){job?.cancel()}
}
@Composable
internal fun rememberGitProTasks(gate:GitProMutationGate?):GitProUiTasks{
    val scope=rememberCoroutineScope()
    val latest=rememberUpdatedState(gate)
    return remember(scope){GitProUiTasks(scope){latest.value}}
}
@Composable
internal fun GitProTaskStatus(tasks:GitProUiTasks){
    if(tasks.job!=null){LinearProgressIndicator(Modifier.fillMaxWidth());TextButton(tasks::cancel){Text("Cancel operation")}}
    if(tasks.status.isNotBlank())Note(tasks.status)
}
/** Render the complete immutable hunk in bounded pieces without truncation. A
 * fragment is a display boundary only, never a new line in the staged patch. */
internal data class GitProReviewFragment(val line:Int,val part:Int,val parts:Int,val text:String)
internal fun gitProReviewPages(hunk:GitProHunk):List<List<GitProReviewFragment>>{
    val pages=mutableListOf<List<GitProReviewFragment>>()
    val pending=mutableListOf<GitProReviewFragment>()
    var chars=0
    fun flush(){if(pending.isNotEmpty()){pages+=pending.toList();pending.clear();chars=0}}
    hunk.lines.forEachIndexed{lineIndex,line->
        val chunks=mutableListOf<String>()
        var start=0
        while(start<line.length){
            var end=minOf(line.length,start+2048)
            if(end<line.length&&Character.isHighSurrogate(line[end-1])&&Character.isLowSurrogate(line[end]))end--
            chunks+=line.substring(start,end)
            start=end
        }
        if(chunks.isEmpty())chunks+=""
        chunks.forEachIndexed{part,text->
            if(pending.size>=24||chars+text.length>4096)flush()
            pending+=GitProReviewFragment(lineIndex,part,chunks.size,text)
            chars+=text.length
        }
    }
    flush()
    return pages
}

@Composable
internal fun GitProHunkSelection(block:GitProHunk,selected:Set<Int>,onSelect:(Set<Int>)->Unit,enabled:Boolean){
    val pages=remember(block){gitProReviewPages(block)}
    if(pages.isEmpty())return
    val possible=remember(block){block.lines.indices.filter{block.lines[it].startsWith("+")||block.lines[it].startsWith("-")}.toSet()}
    val linePages=remember(pages){buildMap<Int,Set<Int>>{
        pages.forEachIndexed{page,fragments->fragments.forEach{fragment->
            put(fragment.line,get(fragment.line).orEmpty()+page)
        }}
    }}
    var page by remember(block){mutableIntStateOf(0)}
    var opened by remember(block){mutableStateOf(setOf(0))}
    fun move(next:Int){page=next;opened=opened+next}
    Text(block.header,style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)
    if(pages.size>1){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconButton({move(page-1)},enabled=enabled&&page>0,modifier=Modifier.size(48.dp).testTag("git-pro-review-prev")){
                Icon(Icons.Outlined.ChevronLeft,"Previous diff page")
            }
            Text("Page ${page+1} / ${pages.size}",Modifier.weight(1f).testTag("git-pro-review-page"),
                textAlign=TextAlign.Center,style=MaterialTheme.typography.labelMedium)
            IconButton({move(page+1)},enabled=enabled&&page<pages.lastIndex,modifier=Modifier.size(48.dp).testTag("git-pro-review-next")){
                Icon(Icons.Outlined.ChevronRight,"Next diff page")
            }
        }
        Note("Complete block available. Open every page before selecting the entire block. A long line may continue onto another page.")
    }
    val allSelected=selected==possible&&possible.isNotEmpty()
    OutlinedButton({onSelect(if(allSelected)emptySet() else possible)},
        enabled=enabled&&(allSelected||(possible.isNotEmpty()&&opened.size==pages.size)),
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("git-pro-review-select-all")){
        Text(if(allSelected)"Clear selection" else "Select entire block (${possible.size} changes)")
    }
    if(selected.isNotEmpty())Text("${selected.size} changes selected in this block",
        Modifier.testTag("git-pro-review-selected-count"),style=MaterialTheme.typography.labelMedium)
    val scroll=remember(block,page){ScrollState(0)}
    Column(Modifier.fillMaxWidth().heightIn(max=320.dp).verticalScroll(scroll).testTag("git-pro-review-lines"),
        verticalArrangement=Arrangement.spacedBy(4.dp)){
        pages[page].forEach{fragment->
            val line=fragment.line
            val change=line in possible
            val continuation=fragment.parts>1
            val completeVisible=linePages[line].orEmpty().all{it in opened}
            if(change){
                val checked=line in selected
                val canSelect=enabled&&(checked||completeVisible)
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .toggleable(value=checked,enabled=canSelect,role=Role.Checkbox,onValueChange={value->
                        onSelect(if(value)selected+line else selected-line)
                    }).testTag("git-pro-review-line-"+line+"-"+fragment.part),
                    verticalAlignment=Alignment.Top){
                    Checkbox(checked,onCheckedChange=null,enabled=canSelect,modifier=Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(vertical=4.dp)){
                        if(continuation){
                            Text("Diff line ${line+1} · part ${fragment.part+1}/${fragment.parts} · selects entire line",
                                style=MaterialTheme.typography.labelSmall)
                            if(!completeVisible&&!checked)Note("Open remaining parts before selecting this line.")
                        }
                        Text(fragment.text,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,
                            color=if(block.lines[line].startsWith("+"))MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
            }else Column(Modifier.fillMaxWidth().padding(horizontal=8.dp)){
                if(continuation)Text("Diff line ${line+1} · part ${fragment.part+1}/${fragment.parts}",style=MaterialTheme.typography.labelSmall)
                Text(fragment.text,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GitProStagePanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var files by remember{mutableStateOf(emptyList<String>())}
    var patch by remember{mutableStateOf<GitProPatch?>(null)}
    var hunk by remember{mutableIntStateOf(0)}
    var selected by remember{mutableStateOf(emptySet<Int>())}
    var confirm by remember{mutableStateOf(false)}
    fun refresh(){patch=null;selected=emptySet();tasks.run(client::modifiedFiles){files=it;tasks.status=if(it.isEmpty())"No supported tracked modifications."else "Select a modified file."}}
    GitProCard("Selective staging","Choose changed lines or an entire block of an existing text file. Stages reviewed data into the index; does not edit the working file. Binary, rename and new/deleted-file cases use normal Git staging."){
        Button(::refresh,enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-stage-refresh")){Text("Load changed files")}
        files.forEach{path->TextButton({
            tasks.run({client.patch(path)}){patch=it;hunk=0;selected=emptySet()}
        },enabled=tasks.job==null){Text(path)}}
        patch?.let{draft->
            Text(draft.path,style=MaterialTheme.typography.titleSmall)
            val block=draft.hunks[hunk]
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton({hunk--;selected=emptySet()},enabled=tasks.job==null&&hunk>0,modifier=Modifier.size(48.dp)){
                    Icon(Icons.Outlined.ChevronLeft,"Previous diff block")
                }
                Text("Block "+(hunk+1)+" / "+draft.hunks.size,Modifier.weight(1f),textAlign=TextAlign.Center)
                IconButton({hunk++;selected=emptySet()},enabled=tasks.job==null&&hunk<draft.hunks.lastIndex,modifier=Modifier.size(48.dp)){
                    Icon(Icons.Outlined.ChevronRight,"Next diff block")
                }
            }
            key(draft.path,draft.snapshot,hunk){GitProHunkSelection(block,selected,{selected=it},enabled=tasks.job==null)}
            Button({confirm=true},enabled=!dirty&&tasks.job==null&&tasks.canMutate&&selected.isNotEmpty(),modifier=Modifier.testTag("git-pro-stage-selected")){Text("Stage "+selected.size+" selected changes")}
            if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Stage selected lines?")},text={Text("Update the local Git index for "+draft.path+" using this exact reviewed diff.")},
                confirmButton={TextButton({
                    confirm=false;val index=hunk;val selection=selected
                    tasks.mutate({client.stage(draft,index,selection)}){tasks.status=it;patch=null;selected=emptySet();files=emptyList()}
                }){Text("Stage selection")}},dismissButton={TextButton({confirm=false}){Text("Cancel")}})
        }
        GitProTaskStatus(tasks)
    }
}

@Composable
private fun GitProRebasePanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var commits by remember{mutableStateOf(emptyList<GitProRebaseRow>())}
    var plan by remember{mutableStateOf<GitProRebasePlan?>(null)}
    var paused by remember{mutableStateOf(false)}
    var confirmation by remember{mutableStateOf<String?>(null)}
    fun updateRows(rows:List<GitProRebaseRow>){plan=plan?.copy(rows=rows)}
    GitProCard("Interactive rebase","Rewrite a clean linear local range of up to 25 commits. Reorder, squash or stop at a commit to edit it. Never rewrite history shared with other developers without their agreement."){
        Button({tasks.run({client.history() to client.rebaseInProgress()}){(history,running)->commits=history;paused=running}},enabled=tasks.job==null){Text("Inspect local commits")}
        if(paused){
            Note("A rebase is active. Resolve conflicts or amend the edit using the editor and terminal before continuing.")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){OutlinedButton({confirmation="continue"},enabled=!dirty&&tasks.job==null&&tasks.canMutate){Text("Continue")}
                TextButton({confirmation="abort"},enabled=!dirty&&tasks.job==null&&tasks.canMutate){Text("Abort rebase")}}
        }
        if(plan==null&&!paused)commits.drop(1).forEach{row->TextButton({
            tasks.run({client.rebasePlan(row.id)}){plan=it}
        },enabled=tasks.job==null&&!dirty){Text("Base "+row.id.take(8)+" · "+row.summary)}}
        plan?.let{review->
            review.rows.forEachIndexed{i,row->
                Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                    Column(Modifier.fillMaxWidth().padding(10.dp)){
                        Text(row.id.take(8)+" · "+row.summary,style=MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            listOf("pick","squash","edit").forEach{op->FilterChip(row.operation==op,{
                                updateRows(review.rows.toMutableList().apply{set(i,row.copy(operation=op))})
                            },{Text(op)},enabled=tasks.job==null&&(i!=0||op!="squash"))}
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            TextButton({updateRows(review.rows.toMutableList().apply{removeAt(i);add(i-1,row)})},enabled=i>0&&tasks.job==null){Text("Move up")}
                            TextButton({updateRows(review.rows.toMutableList().apply{removeAt(i);add(i+1,row)})},enabled=i<review.rows.lastIndex&&tasks.job==null){Text("Move down")}
                        }
                    }
                }
            }
            Button({confirmation="rewrite"},enabled=!dirty&&tasks.job==null&&tasks.canMutate&&review.rows.first().operation!="squash",modifier=Modifier.testTag("git-pro-rebase-review")){Text("Review rewrite")}
            TextButton({plan=null},enabled=tasks.job==null){Text("Discard plan")}
        }
        confirmation?.let{action->
            AlertDialog(onDismissRequest={confirmation=null},title={Text(if(action=="rewrite")"Rewrite this reviewed local history?" else if(action=="abort")"Abort active rebase?" else "Continue active rebase?")},
                text={Text(if(action=="rewrite")"These commits may receive new IDs; the original objects may remain recoverable through reflog. This does not push anything."else "Git will change the in-progress local history and working tree.")},
                confirmButton={TextButton({
                    val reviewed=plan;confirmation=null
                    tasks.mutate({
                        val receipt=if(action=="rewrite")client.rebase(requireNotNull(reviewed))else client.continueRebase(action=="abort")
                        receipt to client.rebaseInProgress()
                    }){(receipt,running)->tasks.status=receipt;plan=null;paused=running;commits=emptyList()}
                }){Text(if(action=="rewrite")"Rebase locally"else if(action=="abort")"Abort"else "Continue")}},dismissButton={TextButton({confirmation=null}){Text("Cancel")}})
        }
        GitProTaskStatus(tasks)
    }
}

@Composable
private fun GitProStashPanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var snapshot by remember{mutableStateOf<GitProSnapshot?>(null)}
    var entries by remember{mutableStateOf(emptyList<GitProStash>())}
    var name by remember{mutableStateOf("")}
    var patch by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf<GitProStash?>(null)}
    var create by remember{mutableStateOf(false)}
    fun refresh(){tasks.run({client.snapshot() to client.stashes()}){(state,stash)->snapshot=state;entries=stash}}
    GitProCard("Stash manager","Stash tracked changes only. Inspect changes before applying; the original stash is retained. No irreversible drop action."){
        Button(::refresh,enabled=tasks.job==null){Text("Refresh stashes")}
        OutlinedTextField(name,{name=it.take(60)},label={Text("Stash name")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Button({create=true},enabled=!dirty&&tasks.job==null&&tasks.canMutate&&snapshot?.status?.isNotEmpty()==true&&name.isNotBlank()){Text("Create tracked stash")}
        entries.forEach{entry->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(10.dp)){
                    Text(entry.ref+" · "+entry.id.take(8));Text(entry.message,style=MaterialTheme.typography.bodySmall)
                    Row{
                        TextButton({tasks.run({client.stashDiff(entry.id)}){patch=it}},enabled=tasks.job==null){Text("Compare")}
                        TextButton({confirm=entry},enabled=!dirty&&tasks.job==null&&tasks.canMutate){Text("Apply")}
                    }
                }
            }
        }
        if(patch.isNotBlank())SelectionContainer{Text(patch,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
        if(create)AlertDialog(onDismissRequest={create=false},title={Text("Stash all tracked changes?")},text={Text("This records staged and modified tracked files in Git and resets those saved working changes. Untracked files stay in place.")},
            confirmButton={TextButton({
                create=false;val receipt=snapshot;val label=name
                tasks.mutate({val message=client.stash(label,requireNotNull(receipt));Triple(message,client.snapshot(),client.stashes())}){(message,state,stash)->tasks.status=message;snapshot=state;entries=stash;name=""}
            }){Text("Create stash")}},dismissButton={TextButton({create=false}){Text("Cancel")}})
        confirm?.let{entry->AlertDialog(onDismissRequest={confirm=null},title={Text("Apply selected stash?")},text={Text(entry.ref+" · The reviewed stash is retained. Git may report conflicts; a clean working tree is required.")},
            confirmButton={TextButton({confirm=null;tasks.mutate({val message=client.stashApply(entry.id);Triple(message,client.snapshot(),client.stashes())}){(message,state,stash)->tasks.status=message;snapshot=state;entries=stash}}){Text("Apply locally")}},
            dismissButton={TextButton({confirm=null}){Text("Cancel")}})}
        GitProTaskStatus(tasks)
    }
}

@Composable
private fun GitProWorktreePanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var rows by remember{mutableStateOf(emptyList<GitProWorktree>())}
    var head by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var add by remember{mutableStateOf(false)}
    var remove by remember{mutableStateOf<GitProWorktree?>(null)}
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    GitProCard("Worktree manager","Create an independent detached checkout outside the project files. The current branch and checkout stay unchanged. Use its directory in an interactive shell; only app-managed clean worktrees can be removed."){
        Button({tasks.run({client.worktrees() to client.history(2).first().id}){(list,commit)->rows=list;head=commit}},enabled=tasks.job==null){Text("List worktrees")}
        rows.forEach{row->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(10.dp)){
                    Text(row.branch+" · "+row.head.take(8),style=MaterialTheme.typography.titleSmall)
                    Text(row.path,style=MaterialTheme.typography.bodySmall)
                    Row{
                        TextButton({clipboard.setText(androidx.compose.ui.text.AnnotatedString(row.path))}){Text("Copy path")}
                        if(row.managed)TextButton({remove=row},enabled=!dirty&&tasks.job==null&&tasks.canMutate){Text("Remove clean")}
                    }
                }
            }
        }
        OutlinedTextField(name,{name=it.take(40)},label={Text("New worktree name")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        Button({add=true},enabled=!dirty&&tasks.job==null&&tasks.canMutate&&head.isNotBlank()&&name.isNotBlank()){Text("Create detached worktree")}
        if(add)AlertDialog(onDismissRequest={add=false},title={Text("Create new working copy?")},text={Text("Check out "+head.take(12)+" in a separate app-private directory named "+name+".")},
            confirmButton={TextButton({add=false;val label=name;val commit=head;tasks.mutate({client.addWorktree(label,commit) to client.worktrees()}){(message,list)->tasks.status=message;rows=list;name=""}}){Text("Create checkout")}},
            dismissButton={TextButton({add=false}){Text("Cancel")}})
        remove?.let{row->AlertDialog(onDismissRequest={remove=null},title={Text("Remove managed worktree?")},text={Text("Git will refuse if the selected worktree contains unsaved or untracked changes. No force removal is used.\n"+row.path)},
            confirmButton={TextButton({remove=null;tasks.mutate({client.removeWorktree(row.path,row.head) to client.worktrees()}){(message,list)->tasks.status=message;rows=list}}){Text("Remove clean checkout")}},
            dismissButton={TextButton({remove=null}){Text("Cancel")}})}
        GitProTaskStatus(tasks)
    }
}

@Composable
private fun GitProReflogPanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var entries by remember{mutableStateOf(emptyList<GitProReflog>())}
    var selected by remember{mutableStateOf<GitProReflog?>(null)}
    var name by remember{mutableStateOf("")}
    var confirmation by remember{mutableStateOf(false)}
    GitProCard("Reflog recovery","Inspect retained HEAD movements and create a new recovered branch from an exact existing object. Current history and working files are not reset."){
        Button({tasks.run(client::reflog){entries=it;selected=null}},enabled=tasks.job==null){Text("Load reflog")}
        entries.forEach{row->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                RadioButton(selected==row,{selected=row})
                Column(Modifier.weight(1f)){Text(row.id.take(8)+" · "+row.selector,style=MaterialTheme.typography.titleSmall);Text(row.message,style=MaterialTheme.typography.bodySmall)}
            }
        }
        OutlinedTextField(name,{name=it.take(40)},label={Text("Recovery branch suffix")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Button({confirmation=true},enabled=!dirty&&tasks.job==null&&tasks.canMutate&&selected!=null&&name.isNotBlank()){Text("Create recovery branch")}
        if(confirmation)AlertDialog(onDismissRequest={confirmation=false},title={Text("Recover commit?")},text={Text("Create recovered-"+name+" from "+selected?.id?.take(12)+". No current branch is modified.")},
            confirmButton={TextButton({confirmation=false;val row=selected?:return@TextButton;val label=name;tasks.mutate({client.recover(row.id,label)}){tasks.status=it;name=""}}){Text("Create branch")}},
            dismissButton={TextButton({confirmation=false}){Text("Cancel")}})
        GitProTaskStatus(tasks)
    }
}

@Composable
private fun GitProReviewPanel(client:GitProClient,root:File,tasks:GitProUiTasks){
    val context=LocalContext.current
    val notes=remember(root){GitProReviewNotes(context,root)}
    var paths by remember{mutableStateOf(emptyList<String>())}
    var selected by remember{mutableStateOf("")}
    var staged by remember{mutableStateOf(false)}
    var digest by remember{mutableStateOf("")}
    var patch by remember{mutableStateOf("")}
    var note by remember{mutableStateOf("")}
    GitProCard("Local code review","Annotate a specific committed-parent/index/worktree comparison. Notes attach to an exact patch digest, not a changing file name. No source patch is stored or sent."){
        Button({tasks.run(client::changedPaths){paths=it;digest="";patch=""}},enabled=tasks.job==null){Text("Load changed paths")}
        Row{FilterChip(!staged,{staged=false;digest="";patch=""},{Text("Working")});FilterChip(staged,{staged=true;digest="";patch=""},{Text("Staged")})}
        paths.forEach{path->TextButton({
            val mode=staged
            tasks.run({client.reviewDiff(path,mode)}){(id,display)->selected=path;digest=id;patch=display;note=notes.load(id)}
        },enabled=tasks.job==null){Text(path)}}
        if(digest.isNotBlank()){
            Text(selected,style=MaterialTheme.typography.titleSmall)
            SelectionContainer{Text(patch,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            Note("Patch receipt "+digest.take(12))
            OutlinedTextField(note,{note=it.take(1200)},label={Text("Local review note")},modifier=Modifier.fillMaxWidth(),maxLines=5)
            Row{
                Button({
                    val receipt=digest;val copy=note.trim();val path=selected;val mode=staged
                    tasks.run({require(client.reviewDiff(path,mode).first==receipt){"Patch changed. Review again."};notes.save(receipt,copy)}){tasks.status="Review note saved."}
                },enabled=tasks.job==null&&note.isNotBlank()){Text("Save note")}
                TextButton({
                    val id=digest;tasks.run({notes.remove(id)}){note="";tasks.status="Review note removed."}
                },enabled=tasks.job==null){Text("Remove note")}
            }
        }
        GitProTaskStatus(tasks)
    }
}
@Composable
private fun GitProHookPanel(root:File){
    val context=LocalContext.current
    val store=remember(root){GitProHooks(context,root)}
    var whitespace by remember{mutableStateOf(store.checkWhitespace())}
    var receipt by remember{mutableStateOf(store.recordReceipt())}
    var status by remember{mutableStateOf("")}
    GitProCard("Local commit hooks","These app-managed pre- and post-commit policies apply when committing from AstraCode Source Control. The app does not silently install or execute arbitrary shell hooks. External/native Git commands do not trigger these app policies."){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text("Pre-commit whitespace check");Text("Reject added trailing spaces/tabs",style=MaterialTheme.typography.bodySmall)}
            Switch(whitespace,{whitespace=it})
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text("Post-commit receipt");Text("Record the verified local commit ID",style=MaterialTheme.typography.bodySmall)}
            Switch(receipt,{receipt=it})
        }
        Button({runCatching{store.set(whitespace,receipt)}.onSuccess{status="Commit policies saved."}.onFailure{status="Could not save policies."}},modifier=Modifier.testTag("git-pro-hook-save")){Text("Save hook configuration")}
        if(store.lastReceipt().isNotBlank())Text("Last observed commit "+store.lastReceipt(),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
        if(status.isNotBlank())Note(status)
    }
}
@Composable
private fun GitProDoctorPanel(client:GitProClient,tasks:GitProUiTasks){
    var result by remember{mutableStateOf("")}
    GitProCard("Repository doctor","Run actual Git object connectivity verification. It diagnoses missing/corrupt references and objects; it never prunes or repairs without a separate action."){
        Button({tasks.run(client::doctor){result=it}},enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-doctor-run")){Text("Check repository")}
        if(result.isNotBlank())SelectionContainer{Text(result,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
        GitProTaskStatus(tasks)
    }
}

/** Android's document picker can include remote/unknown providers. Hold an app-managed
 * network lease through stream I/O unless the authority is a recognized local system provider. */
private fun <T> bundleDocumentAccess(uri:Uri,operation:()->T):T{
    require(uri.scheme==ContentResolver.SCHEME_CONTENT&&!uri.authority.isNullOrBlank()){"Select a valid Android document"}
    return if(localDevelopmentDocumentAuthority(uri.authority))operation()
    else AstraOfflineNetwork.beginExternal().use{operation()}
}
private fun boundedBundleCopy(input:java.io.InputStream,output:java.io.OutputStream){
    val buffer=ByteArray(65536);var total=0L
    while(true){
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Copy cancelled")
        val count=input.read(buffer);if(count<0)break
        total+=count;require(total<=128L*1024*1024){"Bundle exceeds 128 MiB limit"}
        output.write(buffer,0,count)
    }
}
@Composable
private fun GitProBundlePanel(native:NativeGitPro,dirty:Boolean,tasks:GitProUiTasks){
    val context=LocalContext.current
    val client=native.client
    var exportFile by remember{mutableStateOf<File?>(null)}
    var imported by remember{mutableStateOf<GitProBundle?>(null)}
    var confirmExport by remember{mutableStateOf(false)}
    var confirmImport by remember{mutableStateOf(false)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val file=exportFile;exportFile=null
        if(uri!=null&&file!=null)tasks.run({
            try{bundleDocumentAccess(uri){file.inputStream().use{input->requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{output->boundedBundleCopy(input,output)}}}}
            finally{file.delete()}
        }){tasks.status="Verified Git bundle exported."}else file?.delete()
    }
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            imported?.file?.delete();imported=null
            tasks.run({
                val file=Files.createTempFile(native.scratch.toPath(),"git-import-",".bundle").toFile()
                try{bundleDocumentAccess(uri){requireNotNull(context.contentResolver.openInputStream(uri)).use{input->file.outputStream().use{output->boundedBundleCopy(input,output)}}}
                    client.verifyBundle(file)
                }catch(e:Exception){file.delete();throw e}
            }){imported=it;tasks.status="Bundle verified against this repository."}
        }
    }
    GitProCard("Offline Git bundles","Export all local Git refs into a standard Git bundle (128 MiB limit). Import verified branch/tag history into new private refs without overwriting current branches or files. Bundles are not encrypted and may contain old secrets from Git history. Only recognized local Android document providers are allowed in AstraOffline mode."){
        Button({confirmExport=true},enabled=tasks.job==null&&exportFile==null){Text("Prepare full bundle")}
        OutlinedButton({open.launch(arrayOf("application/octet-stream","*/*"))},enabled=tasks.job==null){Text("Choose bundle document")}
        imported?.let{bundle->
            Text("Verified "+bundle.refs.size+" branch/tag refs · SHA-256 "+bundle.digest.take(12),style=MaterialTheme.typography.titleSmall)
            bundle.refs.take(20).forEach{(id,ref)->Text(id.take(8)+" · "+ref,style=MaterialTheme.typography.bodySmall)}
            if(bundle.refs.size>20)Note("Additional verified refs: "+(bundle.refs.size-20))
            Button({confirmImport=true},enabled=!dirty&&tasks.job==null&&tasks.canMutate){Text("Import reviewed references")}
        }
        if(confirmExport)AlertDialog(onDismissRequest={confirmExport=false},title={Text("Export entire local Git history?")},text={Text("A bundle contains historical committed data, possibly deleted credentials. Store it somewhere private. Native Git stays local; a selected remote document provider may use connectivity and is blocked in AstraOffline mode.")},
            confirmButton={TextButton({confirmExport=false;tasks.run(client::createBundle){file->exportFile=file;save.launch("astracode-history.bundle")}}){Text("Create bundle")}},
            dismissButton={TextButton({confirmExport=false}){Text("Cancel")}})
        if(confirmImport)AlertDialog(onDismissRequest={confirmImport=false},title={Text("Import verified bundle refs?")},text={Text("Add bundle branch/tag objects and refs in a fresh AstraCode namespace. Existing branches, tags and working files remain unchanged.")},
            confirmButton={TextButton({confirmImport=false;val bundle=imported?:return@TextButton
                if(tasks.mutate({try{client.importBundle(bundle)}finally{bundle.file.delete()}}){tasks.status=it})imported=null
            }){Text("Import locally")}},dismissButton={TextButton({confirmImport=false}){Text("Cancel")}})
        GitProTaskStatus(tasks)
    }
}
