package com.astracode.app

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
private fun GitProComparisonView(review:GitProComparison,left:String,right:String){
    val total=(review.leftOnly.toDouble()+review.rightOnly.toDouble()).coerceAtLeast(1.0)
    Text("Committed history comparison",style=MaterialTheme.typography.titleSmall)
    Text(left+" · "+review.left.take(10)+" · "+review.leftOnly+" unique commit(s)",style=MaterialTheme.typography.labelMedium)
    LinearProgressIndicator(progress={(review.leftOnly/total).toFloat()},modifier=Modifier.fillMaxWidth())
    Text(right+" · "+review.right.take(10)+" · "+review.rightOnly+" unique commit(s)",style=MaterialTheme.typography.labelMedium)
    LinearProgressIndicator(progress={(review.rightOnly/total).toFloat()},modifier=Modifier.fillMaxWidth())
    if(review.changes.isEmpty())Note("No committed path differences.")
    else GitProChangeRows(review.changes)
    if(review.limited)Note("Showing the first 100 changed paths; comparison counts use actual Git history.")
}
@Composable
private fun GitProChangeRows(changes:List<GitProPathChange>){
    Column(Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
        changes.forEach{change->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text(change.status,Modifier.width(24.dp),style=MaterialTheme.typography.labelMedium,
                    color=if(change.status=="D")MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text(safeTerminalDisplay(change.path).take(240),Modifier.weight(1f),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
@Composable
internal fun GitProBranchDeskPanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var desk by remember(client){mutableStateOf<GitProBranches?>(null)}
    var comparison by remember(client){mutableStateOf<Pair<GitProBranch,GitProComparison>?>(null)}
    var name by remember(client){mutableStateOf("")}
    var commitId by remember(client){mutableStateOf("")}
    var newBranch by remember(client){mutableStateOf<Pair<String,GitProCommitChoice>?>(null)}
    var switch by remember(client){mutableStateOf<GitProBranch?>(null)}
    var merge by remember(client){mutableStateOf<Pair<GitProBranch,GitProComparison>?>(null)}
    val ready=!dirty&&tasks.job==null&&tasks.canMutate
    fun loaded(next:GitProBranches){desk=next;comparison=null;if(commitId.isBlank())commitId=next.head}
    fun refresh(){tasks.run(client::branchDesk,::loaded)}
    GitProCard("Local Branch Desk","Inspect real local refs, compare committed histories and create a branch without switching. A clean reviewed checkout or fast-forward is explicit; no force, reset, branch deletion, remote or divergent merge."){
        Button(::refresh,enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-branch-load")){Text("Load local branches")}
        if(!tasks.canMutate)Note("Opening an active private workspace and a clean exclusive mutation gate is required to change Git.")
        desk?.let{state->
            Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(11.dp)){
                    Text(state.current?:"Detached HEAD",style=MaterialTheme.typography.titleMedium)
                    Text("HEAD · "+state.head.take(16),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium)
                }
            }
            if(state.limited)Note("Showing up to 100 supported branch names and the active branch.")
            state.rows.forEach{row->
                Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                    Column(Modifier.fillMaxWidth().padding(9.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(row.name+(if(row.name==state.current)" · Current"else""),style=MaterialTheme.typography.titleSmall)
                        Text(row.id.take(16),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            TextButton({
                                tasks.run({client.compareBranch(state,row)}){comparison=row to it}
                            },enabled=tasks.job==null){Text("Compare")}
                            TextButton({commitId=row.id},enabled=tasks.job==null){Text("Use commit")}
                            if(row.name!=state.current)TextButton({switch=row},enabled=ready){Text("Review switch")}
                        }
                        comparison?.takeIf{it.first==row}?.let{review->
                            GitProComparisonView(review.second,"Current","Selected")
                            if(state.current!=null&&state.current!=row.name&&review.second.leftOnly==0L&&review.second.rightOnly>0L)
                                Button({merge=review},enabled=ready,modifier=Modifier.testTag("git-pro-branch-fast-forward")){Text("Review fast-forward")}
                            else if(review.second.leftOnly>0L&&review.second.rightOnly>0L)
                                Note("Histories diverge. This desk will not force or create an unreviewed merge.")
                        }
                    }
                }
            }
            SectionHeading("New local branch")
            OutlinedTextField(name,{name=it.take(120)},label={Text("New branch name")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("git-pro-branch-name"),enabled=tasks.job==null)
            OutlinedTextField(commitId,{commitId=it.take(64)},label={Text("Exact existing commit ID")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=tasks.job==null)
            Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton({commitId=state.head},enabled=tasks.job==null){Text("Use HEAD")}
                Button({
                    val label=name.trim();val id=commitId.trim()
                    tasks.run({gitProLocalRefName(label) to client.commitChoice(id)}){newBranch=it}
                },enabled=ready&&name.isNotBlank()&&commitId.isNotBlank(),modifier=Modifier.testTag("git-pro-branch-review-create")){Text("Review creation")}
            }
            newBranch?.let{(label,commit)->
                AlertDialog(onDismissRequest={newBranch=null},title={Text("Create this local branch?")},text={
                    Text(label+"\n"+commit.id+"\n"+commit.summary+"\nThe current branch and working files remain unchanged.")
                },confirmButton={TextButton({
                    newBranch=null
                    tasks.mutate({client.createBranch(state,label,commit) to client.branchDesk()}){(message,next)->
                        tasks.status=message;name="";loaded(next)
                    }
                },enabled=ready,modifier=Modifier.testTag("git-pro-branch-confirm-create")){Text("Create branch")}},
                    dismissButton={TextButton({newBranch=null}){Text("Cancel")}})
            }
            switch?.let{target->
                AlertDialog(onDismissRequest={switch=null},title={Text("Switch local branch?")},text={
                    Text("Check out "+target.name+" at "+target.id+". Saved working files will change to this exact existing branch. A clean Git worktree and exclusive workspace are required. No force switch.")
                },confirmButton={TextButton({switch=null;tasks.mutate({client.switchBranch(state,target) to client.branchDesk()}){(message,next)->tasks.status=message;loaded(next)}},enabled=ready){Text("Switch branch")}},
                    dismissButton={TextButton({switch=null}){Text("Cancel")}})
            }
            merge?.let{review->
                AlertDialog(onDismissRequest={merge=null},title={Text("Fast-forward reviewed local branch?")},text={
                    Text("Advance "+state.current+" from "+state.head+" to "+review.first.id+" using "+review.first.name+". Git must confirm a clean descendant; no divergent merge or force operation is allowed.")
                },confirmButton={TextButton({
                    merge=null;tasks.mutate({client.fastForwardBranch(state,review.first,review.second) to client.branchDesk()}){(message,next)->tasks.status=message;loaded(next)}
                },enabled=ready){Text("Fast-forward")}},dismissButton={TextButton({merge=null}){Text("Cancel")}})
            }
        }
        GitProTaskStatus(tasks)
    }
}
@Composable
internal fun GitProTagDeskPanel(client:GitProClient,dirty:Boolean,tasks:GitProUiTasks){
    var desk by remember(client){mutableStateOf<GitProTags?>(null)}
    var comparison by remember(client){mutableStateOf<Pair<GitProTag,GitProComparison>?>(null)}
    var name by remember(client){mutableStateOf("")}
    var commitId by remember(client){mutableStateOf("")}
    var annotated by remember(client){mutableStateOf(false)}
    var annotation by remember(client){mutableStateOf("")}
    var review by remember(client){mutableStateOf<Triple<String,GitProCommitChoice,String?>?>(null)}
    val ready=!dirty&&tasks.job==null&&tasks.canMutate
    fun loaded(next:GitProTags){desk=next;comparison=null;if(commitId.isBlank())commitId=next.head}
    GitProCard("Release Tag Desk","Inspect local lightweight and annotated tags, compare a tag commit to current HEAD, and create a reviewed unsigned local tag with no overwrite or push."){
        Button({tasks.run(client::tagDesk,::loaded)},enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-tags-load")){Text("Load local tags")}
        desk?.let{state->
            Text("HEAD · "+state.head.take(16),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelMedium)
            if(state.limited)Note("Showing the first 100 supported local tag names.")
            if(state.rows.isEmpty())Note("No local tags yet.")
            state.rows.forEach{tag->
                Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                    Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(tag.name,style=MaterialTheme.typography.titleSmall)
                        Text((if(tag.annotated)"Annotated"else"Lightweight")+" · object "+tag.objectId.take(12),style=MaterialTheme.typography.labelMedium)
                        Text(tag.commitId?.let{"Commit "+it.take(16)}?:"Not a supported direct commit tag",fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                        if(tag.summary.isNotBlank())Text(tag.summary,style=MaterialTheme.typography.bodySmall)
                        val tagTarget=tag.commitId
                        if(tagTarget!=null)Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            TextButton({tasks.run({client.compareTag(state,tag)}){comparison=tag to it}},enabled=tasks.job==null){Text("Compare to HEAD")}
                            TextButton({commitId=tagTarget},enabled=tasks.job==null){Text("Use commit")}
                        }
                        comparison?.takeIf{it.first==tag}?.let{GitProComparisonView(it.second,"Tag","Current")}
                    }
                }
            }
            SectionHeading("New local tag")
            OutlinedTextField(name,{name=it.take(120)},label={Text("New tag name")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("git-pro-tag-name"),enabled=tasks.job==null)
            OutlinedTextField(commitId,{commitId=it.take(64)},label={Text("Exact existing commit ID")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=tasks.job==null)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text("Annotated tag");Text("Save a local release note",style=MaterialTheme.typography.bodySmall)}
                Switch(annotated,{annotated=it},enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-tag-annotated"))
            }
            if(annotated)OutlinedTextField(annotation,{annotation=it.take(500)},label={Text("Annotation")},maxLines=4,
                modifier=Modifier.fillMaxWidth(),enabled=tasks.job==null)
            Row(Modifier.horizontalScroll(rememberScrollState())){
                TextButton({commitId=state.head},enabled=tasks.job==null){Text("Use HEAD")}
                Button({
                    val label=name.trim();val target=commitId.trim();val note=if(annotated)annotation.trim()else null
                    tasks.run({Triple(gitProLocalRefName(label),client.commitChoice(target),note)}){review=it}
                },enabled=ready&&name.isNotBlank()&&commitId.isNotBlank()&&(!annotated||annotation.isNotBlank()),modifier=Modifier.testTag("git-pro-tag-review-create")){Text("Review tag")}
            }
            review?.let{(label,commit,note)->
                AlertDialog(onDismissRequest={review=null},title={Text("Create unsigned local tag?")},
                    text={Column(Modifier.heightIn(max=350.dp).verticalScroll(rememberScrollState())){
                        Text(label+"\n"+commit.id+"\n"+commit.summary)
                        if(note!=null)Text("Annotation: "+note)
                        Note("No existing tag is replaced or pushed.")
                    }},confirmButton={TextButton({
                        review=null
                        tasks.mutate({client.createTag(state,label,commit,note) to client.tagDesk()}){(message,next)->
                            tasks.status=message;name="";annotation="";loaded(next)
                        }
                    },enabled=ready,modifier=Modifier.testTag("git-pro-tag-confirm-create")){Text("Create tag")}},
                    dismissButton={TextButton({review=null}){Text("Cancel")}})
            }
        }
        GitProTaskStatus(tasks)
    }
}

private class GitProTransferOwnership(context:Context,root:File){
    private val prefs=context.applicationContext.getSharedPreferences("git-pro-owned-transfer",Context.MODE_PRIVATE)
    private val key=gitProDigest(root.canonicalPath)
    fun load():GitProTransferReceipt?=runCatching{
        val json=JSONObject(prefs.getString(key,null)?:return@runCatching null)
        require(json.getInt("schema")==1)
        GitProTransferReceipt(GitProTransferKind.valueOf(json.getString("kind")),json.getString("id"),
            json.getString("head"),json.getString("branch"),json.getString("marker")).also(::validateGitProTransferReceipt)
    }.getOrNull()
    fun save(receipt:GitProTransferReceipt?){
        val edit=prefs.edit()
        if(receipt==null)edit.remove(key)else{
            validateGitProTransferReceipt(receipt)
            edit.putString(key,JSONObject().put("schema",1).put("kind",receipt.kind.name).put("id",receipt.id)
                .put("head",receipt.baseHead).put("branch",receipt.branch).put("marker",receipt.markerDigest).toString())
        }
        check(edit.commit()){"Could not save verified Git operation ownership. Inspect the native Git state before taking further action."}
    }
}
private data class TransferDeskView(val active:GitProTransferState?,val owner:GitProTransferReceipt?,val commits:List<GitProCommitChoice>)
private data class TransferDeskOutcome(val message:String,val view:TransferDeskView)
private fun loadTransferDesk(client:GitProClient,ownership:GitProTransferOwnership):TransferDeskView{
    val saved=ownership.load()
    val active=client.transferState(saved)
    if(active==null&&saved!=null)ownership.save(null) // only app metadata; never alters Git.
    return TransferDeskView(active,if(active?.owned==true)saved else null,
        if(active==null)client.commitChoices()else emptyList())
}
private fun mutateTransferDesk(client:GitProClient,ownership:GitProTransferOwnership,operation:()->GitProTransferOutcome):TransferDeskOutcome{
    return try{
        val result=operation()
        ownership.save(result.paused)
        TransferDeskOutcome(result.message,loadTransferDesk(client,ownership))
    }catch(cancel:InterruptedException){throw cancel}catch(cancel:CancellationException){throw cancel}
    catch(error:Exception){
        val view=runCatching{loadTransferDesk(client,ownership)}.getOrElse{
            TransferDeskView(GitProTransferState(null,null,false,emptyList(),"Could not verify current Git operation state. Refresh before editing or using terminal."),null,emptyList())
        }
        TransferDeskOutcome(safeTerminalDisplay(error.message.orEmpty()).takeLast(2000).ifBlank{"Git operation failed. Review native state."},view)
    }
}
@Composable
internal fun GitProTransferPanel(client:GitProClient,root:File,dirty:Boolean,tasks:GitProUiTasks){
    val context=LocalContext.current
    val ownership=remember(root){GitProTransferOwnership(context,root)}
    var view by remember(client){mutableStateOf<TransferDeskView?>(null)}
    var commitId by remember(client){mutableStateOf("")}
    var preview by remember(client){mutableStateOf<GitProTransferPreview?>(null)}
    var kind by remember(client){mutableStateOf<GitProTransferKind?>(null)}
    var finish by remember(client){mutableStateOf<Boolean?>(null)}
    val ready=!dirty&&tasks.job==null&&tasks.canMutate
    fun loaded(next:TransferDeskView){view=next;preview=null}
    fun refresh(){tasks.run({loadTransferDesk(client,ownership)},::loaded)}
    LaunchedEffect(client){refresh()}
    GitProCard("Reviewed Commit Transfer","Cherry-pick an ordinary local commit into the current branch or create a new revert commit. Existing commits remain intact. Review exact changed files and a bounded diff; no force reset, automatic conflict resolution, signing or remote operation."){
        Button(::refresh,enabled=tasks.job==null,modifier=Modifier.testTag("git-pro-transfer-load")){Text("Refresh actual Git state")}
        val current=view
        current?.active?.let{active->
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text((active.kind?.label?:"Unverified operation")+" · "+(if(active.owned)"Owned paused operation"else"Not owned"),style=MaterialTheme.typography.titleSmall)
                    active.id?.let{Text(it,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelSmall)}
                    Note(active.detail)
                    if(active.conflictPaths.isNotEmpty()){
                        Text("Actual unresolved conflict paths",style=MaterialTheme.typography.titleSmall)
                        active.conflictPaths.forEach{path->Text(path,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)}
                    }
                    if(active.owned&&current?.owner!=null){
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            Button({finish=false},enabled=ready&&active.conflictPaths.isEmpty(),modifier=Modifier.testTag("git-pro-transfer-continue")){Text("Continue")}
                            OutlinedButton({finish=true},enabled=ready,modifier=Modifier.testTag("git-pro-transfer-abort")){Text("Review abort")}
                        }
                    }
                }
            }
        }
        if(current!=null&&current.active==null){
            SectionHeading("Select exact commit")
            OutlinedTextField(commitId,{commitId=it.take(64)},label={Text("Existing commit ID")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("git-pro-transfer-id"),enabled=tasks.job==null)
            Button({
                val id=commitId.trim();tasks.run({client.previewTransfer(id)}){preview=it}
            },enabled=tasks.job==null&&!dirty&&commitId.isNotBlank(),modifier=Modifier.testTag("git-pro-transfer-preview")){Text("Review commit")}
            Column(Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState())){
                current.commits.forEach{commit->TextButton({commitId=commit.id;preview=null},enabled=tasks.job==null){
                    Text(commit.id.take(8)+" · "+commit.summary)
                }}
            }
            preview?.let{review->
                Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                    Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text(review.commit.summary,style=MaterialTheme.typography.titleMedium)
                        Text("Commit · "+review.commit.id,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelSmall)
                        Text("Current branch · "+review.branch+" · "+review.head.take(12),style=MaterialTheme.typography.labelMedium)
                        GitProChangeRows(review.changes)
                        Note("Actual bounded Git diff. Binary changes are reported by Git, not rendered as source text.")
                        SelectionContainer{
                            Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())){
                                Text(review.patch,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Button({kind=GitProTransferKind.CHERRY_PICK},enabled=ready&&review.commit.id!=review.head,
                                modifier=Modifier.testTag("git-pro-transfer-review-pick")){Text("Review cherry-pick")}
                            OutlinedButton({kind=GitProTransferKind.REVERT},enabled=ready,modifier=Modifier.testTag("git-pro-transfer-review-revert")){Text("Review revert")}
                        }
                    }
                }
                kind?.let{operation->AlertDialog(onDismissRequest={kind=null},title={Text(operation.label+" reviewed commit?")},text={
                    Text((if(operation==GitProTransferKind.CHERRY_PICK)"Apply this commit's changes into "else"Create the inverse of this commit on ")+
                        review.branch+".\n"+review.commit.id+"\nA new unsigned local commit may be created. Git conflicts remain for manual resolution; no remote operation.")
                },confirmButton={TextButton({
                    kind=null
                    tasks.mutate({mutateTransferDesk(client,ownership){client.beginTransfer(operation,review)}}){result->tasks.status=result.message;loaded(result.view)}
                },enabled=ready,modifier=Modifier.testTag("git-pro-transfer-confirm")){Text(operation.label+" locally")}},dismissButton={TextButton({kind=null}){Text("Cancel")}})}
            }
        }
        finish?.let{abort->
            val saved=current?.owner
            if(saved!=null)AlertDialog(onDismissRequest={finish=null},title={Text(if(abort)"Abort this owned operation?"else"Continue this owned operation?")},text={
                Text(if(abort)"Git will restore the reviewed original branch state and may discard conflict-resolution edits made during this operation. No unrelated native operation may be aborted."
                else "Continue only the still-verified owned operation. Git may create the reviewed new commit if conflicts are resolved and staged.")
            },confirmButton={TextButton({
                finish=null
                tasks.mutate({mutateTransferDesk(client,ownership){client.finishTransfer(saved,abort)}}){result->tasks.status=result.message;loaded(result.view)}
            },enabled=ready,modifier=Modifier.testTag("git-pro-transfer-finish-confirm")){Text(if(abort)"Abort owned operation"else"Continue owned operation")}},
                dismissButton={TextButton({finish=null}){Text("Cancel")}})
        }
        GitProTaskStatus(tasks)
    }
}
