package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.WorkspaceGit
import com.astracode.connectors.GitMergeInputs
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class EditorMergeDraft(val path:String,val local:String,val inputs:GitMergeInputs,val suggested:String?)
@Composable
internal fun Bench.threeWayEditorPanel(){
    var draft by remember{mutableStateOf<EditorMergeDraft?>(null)}
    var resolution by remember{mutableStateOf("")}
    SectionHeading("Three-way source merge")
    Note("Read two existing commits from the local repository: a common base and incoming commit. Compare saved workspace source, base and incoming; try deterministic nonoverlapping contiguous edits or resolve manually. No Git ref, index or working tree changes until Source tools reviews the final exact text.")
    input("mergePath","Saved source path",300)
    input("mergeBase","Common base commit full SHA",40)
    input("mergeIncoming","Incoming commit full SHA",40)
    task("Open actual Git conflict stages"){
        check(!dirty()){"Save open drafts before inspecting Git"}
        val path=get("mergePath").trim()
        val local=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"No eligible saved conflict source"}}
        val workspace=storage as? FileManagementSystem?:error("Use a private local workspace")
        val inputs=withContext(Dispatchers.IO){WorkspaceGit(workspace.rootDirectory.toFile()).mergeConflictInputs(path)}
        val ours=requireNotNull(inputs.ours)
        require(listOf(inputs.base,ours,inputs.incoming).all{it==cleaned(it)}){"Protected historical source"}
        val suggested=withContext(Dispatchers.Default){OfflineThreeWay.merge(inputs.base,ours,inputs.incoming)}
        draft=EditorMergeDraft(path,local,inputs,suggested);resolution=suggested?:ours
        "Loaded actual base/ours/incoming index stages. Review the resolution and save via Source tools; Stage resolved conflict is separate."
    }
    task("Open three-way editor"){
        check(!dirty()){"Save open drafts before inspecting Git"}
        val path=get("mergePath").trim();val base=get("mergeBase");val incoming=get("mergeIncoming")
        val local=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"No eligible saved source"}}
        val workspace=storage as? FileManagementSystem?:error("Use a private local workspace")
        val inputs=withContext(Dispatchers.IO){WorkspaceGit(workspace.rootDirectory.toFile()).mergeInputs(path,base,incoming)}
        require(inputs.base==cleaned(inputs.base)&&inputs.incoming==cleaned(inputs.incoming)){"Protected historical source"}
        val suggested=withContext(Dispatchers.Default){OfflineThreeWay.merge(inputs.base,local,inputs.incoming)}
        draft=EditorMergeDraft(path,local,inputs,suggested);resolution=suggested?:local
        if(suggested==null)"Overlapping/multiple edit ranges need manual resolution; nothing modified."
        else "A bounded nonoverlapping merge is available. Review all three versions; nothing modified."
    }
    draft?.let{current->
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            listOf("Base" to current.inputs.base,"Local / ours" to (current.inputs.ours?:current.local),"Incoming" to current.inputs.incoming).forEach{(label,body)->
                Column(Modifier.width(240.dp)){
                    Text(label+if(body.length>12000)" (first 12k chars)" else "",style=MaterialTheme.typography.titleSmall)
                    OutlinedTextField(body.take(12000),{},readOnly=true,minLines=3,maxLines=9,textStyle=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace))
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())){
            button("Use local"){resolution=current.inputs.ours?:current.local}
            button("Use incoming"){resolution=current.inputs.incoming}
            button("Use suggested merge",current.suggested!=null){resolution=current.suggested?:current.local}
        }
        OutlinedTextField(resolution,{resolution=it.take(160000)},modifier=Modifier.fillMaxWidth(),label={Text("Resolved source")},
            minLines=3,maxLines=10,textStyle=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace),enabled=idle)
        task("Review resolved three-way text"){
            check(preview.isEmpty()){"Review or discard the existing source preview first"}
            check(!dirty()){"Save open drafts first"}
            val workspace=storage as? FileManagementSystem?:error("Use a private workspace")
            val candidate=resolution
            require(candidate.toByteArray().size<=524288&&candidate==cleaned(candidate)&&candidate.lines().none{
                it.startsWith("<<<<<<<")||it.startsWith("=======")||it.startsWith(">>>>>>>")
            }){"Remove conflict markers or protected content before review"}
            withContext(Dispatchers.IO){
                require(projectText(storage,current.path)==current.local){"Saved source changed; reload the merge"}
                val git=WorkspaceGit(workspace.rootDirectory.toFile())
                require(git.summary().head==current.inputs.head){"Git HEAD changed; reopen merge"}
                current.inputs.conflictSignature?.let{signature->
                    require(git.mergeConflictInputs(current.path).conflictSignature==signature){"Conflict stages changed; reopen"}
                }
            }
            if(candidate==current.local)return@task "No source change selected."
            reviewMode=null;preview=listOf(Revision(current.path,current.local,candidate))
            "Open Source tools to review the exact resolved edit. Git refs are unchanged."
        }
        current.inputs.conflictSignature?.let{signature->
            task("Stage resolved conflict (after saved review)"){
                check(!dirty()&&preview.isEmpty()){"Apply reviewed source and save all drafts before staging"}
                val workspace=storage as? FileManagementSystem?:error("Use a private workspace")
                val candidate=resolution
                require(withContext(Dispatchers.IO){projectText(storage,current.path)}==candidate){"Saved source does not match the reviewed resolution"}
                check(gate.review("Stage the resolved local Git conflict?",
                    current.path+" · "+current.inputs.head.take(8)+"\nStages only these exact saved bytes. Does not commit or push.","Stage resolution"))
                withContext(Dispatchers.IO){WorkspaceGit(workspace.rootDirectory.toFile()).stageResolvedConflict(current.path,current.inputs.head,signature,candidate)}
                draft=null;resolution=""
                "Exact resolved source staged locally; inspect Git before committing."
            }
        }
        button("Discard three-way draft"){draft=null;resolution=""}
    }
}
