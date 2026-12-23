package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.isolatedAgentsPage(){
    var leftCommand by remember(run.workspace){mutableStateOf("")}
    var rightCommand by remember(run.workspace){mutableStateOf("")}
    var leftPaths by remember(run.workspace){mutableStateOf("")}
    var rightPaths by remember(run.workspace){mutableStateOf("")}
    var receipt by remember(run.workspace){mutableStateOf<IsolatedWorkReceipt?>(null)}
    fun paths(value:String)=value.lines().map{it.trim()}.filter{it.isNotEmpty()}.toSet()
    SectionHeading("Isolated agent execution")
    Note("Run two explicitly reviewed local agent command assignments in separate detached Git worktrees of one clean HEAD, with non-overlapping allowed text-file paths. Each has a 45-second command bound, original HEAD/status checked before/after, mode/path/result validated. Separate working directories are not OS sandboxes: authorized scripts can access the host. No automated merge, branch creation, push or commit.")
    OutlinedTextField(leftCommand,{leftCommand=it.take(800);receipt=null},label={Text("Agent A trusted command")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    OutlinedTextField(leftPaths,{leftPaths=it.take(1800);receipt=null},label={Text("Agent A exact allowed paths · one per line")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    OutlinedTextField(rightCommand,{rightCommand=it.take(800);receipt=null},label={Text("Agent B trusted command")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    OutlinedTextField(rightPaths,{rightPaths=it.take(1800);receipt=null},label={Text("Agent B exact allowed paths · one per line")},modifier=Modifier.fillMaxWidth(),enabled=idle)
    task("Review and run isolated assignments",leftCommand.isNotBlank() && rightCommand.isNotBlank() && leftPaths.isNotBlank() && rightPaths.isNotBlank()){
        require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
        check(!dirty() && !pending)
        val left=IsolatedAgentWork("Agent A",leftCommand,paths(leftPaths))
        val right=IsolatedAgentWork("Agent B",rightCommand,paths(rightPaths))
        require(left.paths.intersect(right.paths).isEmpty()){"Assign disjoint exact paths."}
        val observed=command("test -z \"$(git status --porcelain --untracked-files=normal)\" && git rev-parse HEAD",privateOutput=true)
        check(observed.ok){"Clean private Git project required."}
        val base=observed.text.lines().map{it.trim()}.filter{it.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))}.singleOrNull() ?:error("Missing exact HEAD.")
        val script=isolatedAgentScript(base,left,right)
        check(gate.review("Execute two isolated agent assignments?","Clean HEAD "+base+"\nAgent A "+left.command+"\nAllowed paths "+left.paths.joinToString()+"\nAgent B "+right.command+"\nAllowed paths "+right.paths.joinToString()+"\nDetached private worktrees; each trusted command runs up to 45 seconds. They are not OS-sandboxed. No source merge.","Run isolated worktrees"))
        // One reviewed compound terminal tool; reserve the second worker operation as well.
        budget.command(commandLimit)
        val result=command(script,privateOutput=true)
        check(result.ok){"Isolated execution failed, scope invalid or cleanup uncertain. Review Git status before retrying."}
        receipt=parseIsolatedWork(result.text,base,left,right)
        "Observed isolated assignments: left exit "+receipt!!.left.exit+", right exit "+receipt!!.right.exit+". Original source unchanged by controlled worktree operations."
    }
    receipt?.let{value->
        Note("Exact base "+value.base)
        listOf(value.left,value.right).forEach{side->
            Note(side.label+" · exit "+side.exit)
            side.patch?.let{SelectionContainer{Text(it.text)}}
        }
        if(value.left.exit==0 && value.right.exit==0 && value.left.patch!=null && value.right.patch!=null){
            task("Validate combined patch and review controlled merge"){
                require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
                check(!dirty() && !pending)
                val combined=combinedIsolatedPatch(value)
                check(gate.review("Validate combined disjoint patches in a fresh worktree?","Base "+value.base+" · SHA "+combined.digest+"\n"+combined.text+"\nOnly reads exact before/after text from temporary combined worktree; original source not written.","Validate combined patch"))
                val result=command(isolatedMergeScript(value.base,combined),privateOutput=true)
                check(result.ok)
                val revisions=parseIsolatedMerge(result.text,combined)
                val current=withContext(Dispatchers.IO){revisions.all{edit->projectText(storage,edit.path)==edit.before}}
                check(current){"Current source changed; do not merge."}
                check(gate.review("Apply exact validated source revisions?",revisions.joinToString("\n"){it.diff()}+"\nExisting permissions and transactional source recovery apply; run relevant build/tests separately.","Apply reviewed merge"))
                check(!dirty() && !pending)
                checkpoint();applyBatch(revisions,true)
                receipt=null
                "Applied validated disjoint source revisions through the existing recovery transaction. Review and run build/tests."
            }
        }
    }
}
