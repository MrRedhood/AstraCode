package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private data class PreparedProblemFix(val row:WorkspaceProblem,val edit:Revision)
private data class CurrentSourceRecheck(val path:String,val digest:String,val findings:List<WorkspaceProblem>,val limited:Boolean)
private data class ProblemCommandResult(val okay:Boolean,val mapped:WorkspaceCompilerScan,val output:String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Bench.workspaceProblemsPanel(access:ChatAccess){
    if(!access.privateProject){XStudioCard("Workspace problems","Choose a private project",Icons.Outlined.Rule){Note("Local source inspection and checked corrections require a private workspace.")};return}
    val uiScope=rememberCoroutineScope()
    var mode by remember(run.workspace){mutableStateOf("Saved sources")}
    var prefix by remember(run.workspace){mutableStateOf("")}
    var scan by remember(run.workspace){mutableStateOf<WorkspaceProblemScan?>(null)}
    var compilerScan by remember(run.workspace){mutableStateOf<WorkspaceCompilerScan?>(null)}
    var log by remember(run.workspace){mutableStateOf("")}
    var query by remember(run.workspace){mutableStateOf("")}
    var severity by remember(run.workspace){mutableStateOf("All")}
    var count by remember{mutableIntStateOf(40)}
    var selected by remember(run.workspace){mutableStateOf<WorkspaceProblem?>(null)}
    var excerpt by remember(run.workspace){mutableStateOf("")}
    var draft by remember(run.workspace){mutableStateOf<PreparedProblemFix?>(null)}
    var recheck by remember(run.workspace){mutableStateOf<CurrentSourceRecheck?>(null)}
    var commandResult by remember(run.workspace){mutableStateOf<ProblemCommandResult?>(null)}
    var navigationMessage by remember{mutableStateOf("")}
    fun clearSelection(){selected=null;excerpt="";draft=null;recheck=null;navigationMessage=""}
    XStudioCard("Workspace problems & fixes","Inspect exact saved content and reviewed local corrections",Icons.Outlined.Rule){
        choices(listOf("Saved sources","Compiler output"),mode){mode=it;clearSelection();count=40;severity="All"}
        if(mode=="Saved sources"){
            Note("Scan bounded private saved JSON/XML/YAML/TOML and supported brace-language source. Compiler-level semantics are not inferred. TODO/FIXME/HACK/XXX matches are taken from parsed comments, not strings.")
            OutlinedTextField(prefix,{prefix=it.take(300);scan=null;clearSelection()},label={Text("Optional relative project folder")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth().testTag("workspace-problems-prefix"))
            task("Scan saved workspace problems"){
                authorize(ChatTool.READ,"Inspect current saved source for local diagnostics and comments")
                checkResources()
                val observed=withContext(Dispatchers.IO){scanWorkspaceProblems(storage,prefix,scan)}
                scan=observed;clearSelection()
                "Inspected ${observed.files.size}/${observed.candidates} supported files; ${observed.findings.size} findings, ${observed.reused} unchanged results reused."
            }
            scan?.let{result->
                Text("${result.files.size} / ${result.candidates} eligible files",style=MaterialTheme.typography.titleLarge)
                if(result.candidates>0)LinearProgressIndicator(progress={result.files.size.toFloat()/result.candidates},modifier=Modifier.fillMaxWidth())
                Note("Scanned ${result.scannedBytes/1024} KiB · ${result.reused} exact-digest cache hits · ${result.refreshed} fresh analyses · ${result.skipped} skipped")
                Note(if(result.complete)"All observed eligible files analyzed within supported local rules." else "Partial inspection: skipped or bounded files/findings remain. No whole-project quality claim.")
            }
        }else{
            Note("Paste actual local compiler/build output. Recognized paths are constrained to this project and fresh readable source. Output is never executed or used as model instructions.")
            OutlinedTextField(log,{log=it.take(100000);compilerScan=null;clearSelection()},label={Text("Compiler output")},enabled=idle,maxLines=10,modifier=Modifier.fillMaxWidth().testTag("workspace-problems-compiler-log"))
            task("Analyze compiler output",log.isNotBlank()){
                authorize(ChatTool.READ,"Match pasted diagnostic locations only against readable saved project sources")
                val result=withContext(Dispatchers.IO){inspectCompilerProblems(storage,log)}
                compilerScan=result;log="";clearSelection()
                "Recognized ${result.recognized} contained diagnostics; mapped ${result.findings.size} to supported saved source locations."
            }
            compilerScan?.let{result->
                Text("${result.findings.size} mapped / ${result.recognized} recognized",style=MaterialTheme.typography.titleLarge)
                if(result.capped)Note("Diagnostic mapping reached its bounded limit.")
                Note("Other formats, foreign paths, changed/missing or unsupported sources may not be mapped. Importing log text is not a current build.")
            }
        }
    }
    val rows=remember(mode,scan,compilerScan){if(mode=="Saved sources")scan?.findings.orEmpty() else compilerScan?.findings.orEmpty()}
    val hasAnalysis=if(mode=="Saved sources")scan!=null else compilerScan!=null
    if(hasAnalysis){
        XStudioCard("Findings","Filter actionable source locations, then inspect one finding",Icons.Outlined.FindInPage){
            val counts=remember(rows){WorkspaceProblemLevel.entries.associateWith{level->rows.count{it.severity==level}}}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                WorkspaceProblemLevel.entries.forEach{level->
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),
                        color=if(level==WorkspaceProblemLevel.ERROR)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer){
                        Column(Modifier.padding(8.dp)){Text(counts[level].toString(),style=MaterialTheme.typography.titleLarge);Text(level.title,style=MaterialTheme.typography.labelSmall)}
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                (listOf("All")+WorkspaceProblemLevel.entries.map{it.title}).forEach{level->
                    FilterChip(severity==level,{severity=level;count=40;clearSelection()},{Text(level)},enabled=idle)
                }
                FilterChip(severity=="Has fix",{severity="Has fix";count=40;clearSelection()},{Text("Has fix")},enabled=idle)
            }
            OutlinedTextField(query,{query=it.take(140);count=40;clearSelection()},label={Text("Filter path or issue")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
            val matches=remember(rows,severity,query){rows.filter{row->
                (severity=="All"||severity==row.severity.title||severity=="Has fix"&&row.repair!=null)&&
                    (row.path.contains(query,true)||row.message.contains(query,true))
            }.sortedWith(compareBy<WorkspaceProblem>{it.severity.ordinal}.thenBy{it.path}.thenBy{it.line?:0})}
            Text("${matches.size} matches · showing ${minOf(count,matches.size)}",style=MaterialTheme.typography.labelSmall)
            if(matches.isEmpty())Note("No matching observed local findings. This is not a compiler or security certification.")
            matches.take(count).forEachIndexed{index,row->
                Surface(onClick={selected=row;excerpt="";draft=null;recheck=null;navigationMessage=""},enabled=idle,
                    modifier=Modifier.fillMaxWidth().testTag("workspace-problem-row-"+index),shape=RoundedCornerShape(12.dp),
                    color=if(selected==row)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface){
                    Row(Modifier.padding(10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                        Icon(if(row.repair!=null)Icons.Outlined.Build else if(row.severity==WorkspaceProblemLevel.ERROR)Icons.Outlined.ErrorOutline else Icons.Outlined.Info,null,
                            tint=if(row.severity==WorkspaceProblemLevel.ERROR)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)){
                            Text(row.message,maxLines=2,style=MaterialTheme.typography.titleSmall)
                            Text(row.path+row.line?.let{":$it"}.orEmpty(),maxLines=2,style=MaterialTheme.typography.bodySmall)
                            Text(row.kind.title+if(row.repair!=null)" · deterministic candidate" else "",style=MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if(matches.size>count&&count<160)TextButton({count=(count+40).coerceAtMost(160)}){Text("Show next 40")}
            if(matches.size>160&&count==160)Note("Filter a narrower set to inspect other findings.")
        }
    }
    selected?.let{row->
        XStudioCard("Selected finding",row.path,Icons.Outlined.Code){
            Text(row.severity.title+" · "+row.kind.title,style=MaterialTheme.typography.labelMedium)
            Text(row.message,style=MaterialTheme.typography.titleSmall)
            if(row.kind==WorkspaceProblemKind.COMPILER)diagnosticAdvice(row.message)?.let{Note(it)}
            if(row.line==null)Note("No exact line supplied by this analyzer; open the source at its start.")
            task("Inspect current source excerpt"){
                authorize(ChatTool.READ,row.path)
                val current=withContext(Dispatchers.IO){requireNotNull(currentProblemSource(storage,row.path)){"Current source unavailable"}}
                check(contentId(current.toByteArray())==row.digest){"Source changed since inspection; rescan"}
                val lines=current.lines();val at=(row.line?:1).coerceIn(1,lines.size)
                excerpt=(maxOf(0,at-4) until minOf(lines.size,at+3)).joinToString("\n"){i->(if(i+1==at)"▶ " else "  ")+(i+1)+": "+lines[i].take(200)}
                "Verified exact source digest and prepared local excerpt."
            }
            if(excerpt.isNotBlank())Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                SelectionContainer{Text(excerpt,Modifier.fillMaxWidth().padding(10.dp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
            TextButton({
                uiScope.launch{
                    if(ChatTool.READ !in run.enabled()){navigationMessage="Project read is disabled.";return@launch}
                    val current=withContext(Dispatchers.IO){runCatching{currentProblemSource(run.storage,row.path)}.getOrNull()}
                    if(current!=null&&contentId(current.toByteArray())==row.digest)access.jump?.invoke(row.path,row.line?:1)
                    else navigationMessage="Source changed; refresh the inspection before navigating."
                }
            },enabled=idle&&access.jump!=null){Text("Open verified source")}
            if(navigationMessage.isNotBlank())Note(navigationMessage)
            if(row.repair!=null){
                task("Preview deterministic correction"){
                    authorize(ChatTool.READ,"Prepare an exact local correction for "+row.path)
                    val source=withContext(Dispatchers.IO){requireNotNull(currentProblemSource(storage,row.path))}
                    val all=if(row.repair==WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT)readSources() else emptyMap()
                    val revision=withContext(Dispatchers.Default){prepareProblemRevision(row,source,all)}
                    draft=PreparedProblemFix(row,revision)
                    "Prepared reviewed source diff. Nothing written."
                }
            }
            draft?.takeIf{it.row==row}?.let{prepared->
                Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    SelectionContainer{Text(prepared.edit.diff(),Modifier.fillMaxWidth().padding(10.dp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                }
                task("Review and apply correction"){
                    applyReviewedProblemRevision(row,prepared.edit)
                    val current=withContext(Dispatchers.IO){requireNotNull(currentProblemSource(storage,row.path))}
                    val observed=withContext(Dispatchers.Default){inspectWorkspaceSource(row.path,current)}
                    recheck=CurrentSourceRecheck(row.path,observed.digest,observed.findings,observed.limited);draft=null;excerpt=""
                    if(mode=="Saved sources")scan=scan?.let{current->current.copy(files=current.files.map{if(it.path==row.path)observed else it})}
                    "Saved verified correction. Local source reanalysis: ${observed.findings.size} observed findings; use a compiler check for compiler-level verification."
                }
                TextButton({draft=null},enabled=idle){Text("Discard proposed correction")}
            }
            task("Recheck current saved source"){
                authorize(ChatTool.READ,"Reinspect current source "+row.path)
                val current=withContext(Dispatchers.IO){requireNotNull(currentProblemSource(storage,row.path))}
                val observed=withContext(Dispatchers.Default){inspectWorkspaceSource(row.path,current)}
                recheck=CurrentSourceRecheck(row.path,observed.digest,observed.findings,observed.limited)
                if(mode=="Saved sources")scan=scan?.let{old->old.copy(files=old.files.map{if(it.path==row.path)observed else it})}
                "Reanalyzed current saved source; ${observed.findings.size} observed findings."
            }
            recheck?.let{result->
                Text("Current local reanalysis · "+result.digest.take(12),style=MaterialTheme.typography.titleSmall)
                if(result.digest!=row.digest)Note("The originally selected finding is historical; the current saved source differs from its original digest.")
                if(result.findings.isEmpty())Note("No supported local findings in this file. This does not certify a successful build.")
                result.findings.take(30).forEach{finding->Note(finding.severity.title+" · "+finding.message)}
                if(result.limited)Note("Local reanalysis reached a safe limit or unsupported syntax.")
            }
            if(row.path.substringAfterLast('.').lowercase() in setOf("kt","java","js","mjs","cjs")){
                task("Review and run local compiler check"){
                    check(!dirty()&&!pending)
                    require(ChatTool.TERMINAL in enabled())
                    authorize(ChatTool.READ,"Inspect actual selected source and required local build configuration")
                    val path=row.path
                    val before=withContext(Dispatchers.IO){loadProblemVerificationContext(storage,path)}
                    val script=withContext(Dispatchers.Default){problemVerificationCommand(path,before)}
                    val inventory=withContext(Dispatchers.IO){requireNotNull(chatSnapshot(storage)).mapValues{it.value.sizeBytes to it.value.modifiedAt}}
                    check(gate.review("Run local verification command?",path+"\n"+script+
                        "\nUses supported cached Gradle or installed Node tooling. Gradle is offline; trusted project scripts may have other effects. No AI or external build service is used.","Run check"))
                    check(!dirty()&&withContext(Dispatchers.IO){loadProblemVerificationContext(storage,path)==before&&requireNotNull(chatSnapshot(storage)).mapValues{it.value.sizeBytes to it.value.modifiedAt}==inventory}){"Selected source/build configuration changed during review"}
                    val result=command(script,privateOutput=true)
                    val output=cleaned(result.text).takeLast(100000)
                    val mapped=withContext(Dispatchers.IO){inspectCompilerProblems(storage,output)}
                    commandResult=ProblemCommandResult(result.ok,mapped,output.takeLast(4000))
                    check(result.ok){"Verification command failed; actual output captured below"}
                    "Local compiler/test command completed successfully; no inferred test coverage."
                }
            }
        }
    }
    commandResult?.let{result->
        XStudioCard("Actual verification output",if(result.okay)"Successful command exit" else "Failed command exit",Icons.Outlined.Terminal){
            Note("Recognized ${result.mapped.recognized} contained diagnostics in the bounded output tail; ${result.mapped.findings.size} mapped to saved files.")
            if(result.output.isNotBlank())SelectionContainer{Text(result.output,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            if(result.mapped.findings.isNotEmpty())OutlinedButton({
                compilerScan=result.mapped;mode="Compiler output";count=40;severity="All";query="";clearSelection()
            },modifier=Modifier.fillMaxWidth(),enabled=idle){Text("Open verification diagnostics")}
        }
    }
}
