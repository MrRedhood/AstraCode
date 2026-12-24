package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** Extends the existing syntax-tree screen rather than creating a second
 * index or global editor route. The user selects a real parsed local. */
@Composable
internal fun Bench.checkedLocalRenamePanel(tree:LocalStructure.Tree?,currentPath:String,updateTree:(LocalStructure.Tree)->Unit,jump:(String,Int)->Unit){
    val station=this
    if(!currentPath.endsWith(".kt"))return
    var expanded by remember(run.workspace,currentPath){mutableStateOf(false)}
    var filter by remember(run.workspace,currentPath){mutableStateOf("")}
    var selected by remember(run.workspace,currentPath){mutableStateOf<LocalRenameTarget?>(null)}
    var name by remember(run.workspace,currentPath){mutableStateOf("")}
    var plan by remember(run.workspace,currentPath){mutableStateOf<LocalRenamePlan?>(null)}
    var applied by remember(run.workspace,currentPath){mutableStateOf<AppliedLocalRename?>(null)}
    var status by remember(run.workspace,currentPath){mutableStateOf("")}
    var visibleOccurrences by remember(run.workspace,currentPath){mutableIntStateOf(30)}
    val scope=rememberCoroutineScope()
    val current=tree?.takeIf{it.path==currentPath}
    val digest=remember(current){current?.let{contentId(it.source.toByteArray())}}
    val candidates=remember(current){current?.let(::localRenameTargets).orEmpty()}
    LaunchedEffect(digest){
        if(selected !in candidates)selected=null
        if(plan?.sourceDigest!=digest)plan=null
    }
    XStudioCard("Checked Kotlin local rename","Inspect exact lexical tokens, apply a reviewed single-file diff, or undo",Icons.Outlined.Rule){
        OutlinedButton({expanded=!expanded},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("checked-rename-expand")){Text(if(expanded)"Close checked rename" else "Inspect a local rename")}
        if(!expanded)return@XStudioCard
        Note("Conservative offline Kotlin support: direct immutable val declarations on their own line, literal-only initializers and simple non-shadowed reads. Quoted identifiers, templates, nested scopes, types, member/label uses and ambiguous names need semantic refactoring. The result is not proof of compilation.")
        if(current==null){Note("Analyze the current saved source above to list actual local declarations.");return@XStudioCard}
        if(run.latest?.invoke()?.privateProject!=true){Note("Apply and undo require a private project. Saved lexical source remains inspectable.");return@XStudioCard}
        OutlinedTextField(filter,{filter=it.take(80)},label={Text("Find a direct immutable local")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth())
        val shown=candidates.filter{it.name.contains(filter,true)}
        if(shown.isEmpty())Note("No matching direct immutable Kotlin local declaration in the current analyzed snapshot.")
        Text(shown.size.toString()+" declaration candidates · "+digest.orEmpty().take(12),style=MaterialTheme.typography.labelMedium)
        shown.take(40).forEachIndexed{ordinal,candidate->
            Surface(onClick={selected=candidate;plan=null;status=""},enabled=idle,
                modifier=Modifier.fillMaxWidth().testTag("checked-rename-target-"+ordinal),shape=RoundedCornerShape(10.dp),
                color=if(selected==candidate)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest){
                Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Icon(Icons.Outlined.Edit,null,tint=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)){Text("val "+candidate.name,style=MaterialTheme.typography.titleSmall);Text("Line "+candidate.line+" : "+candidate.column,style=MaterialTheme.typography.bodySmall)}
                    if(selected==candidate)Icon(Icons.Outlined.CheckCircle,"Selected local")
                }
            }
        }
        if(shown.size>40||candidates.size>=100)Note("The declaration list is bounded. Narrow the name filter to inspect another listed declaration.")
        selected?.let{target->
            Text("Selected: "+target.name+" · line "+target.line,style=MaterialTheme.typography.titleMedium)
            OutlinedTextField(name,{name=it.take(64);plan=null;status=""},label={Text("New Kotlin local name")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth().testTag("checked-rename-new-name"))
            task("Preview checked local rename",name.isNotBlank()){
                check(!dirty()&&!pending&&preview.isEmpty()){"Save drafts or review/discard the existing source preview first."}
                authorize(ChatTool.READ,"Read the selected saved source and calculate exact local identifier edits")
                val path=current.path
                val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
                check(contentId(source.toByteArray())==digest){"Saved source changed. Reanalyze before selecting a local declaration."}
                val next=withContext(Dispatchers.Default){planCheckedLocalRename(path,source,target,name)}
                plan=next;visibleOccurrences=30;status="No source changed. Review the exact token list and diff."
                next.occurrences.size.toString()+" exact lexical tokens would change in "+path+". No source written."
            }
        }
        plan?.let{proposal->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.secondaryContainer){
                    Column(Modifier.padding(10.dp)){Text(proposal.occurrences.size.toString(),style=MaterialTheme.typography.headlineMedium);Text("Exact lexical tokens",style=MaterialTheme.typography.labelSmall)}
                }
                Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    Column(Modifier.padding(10.dp)){Text("1",style=MaterialTheme.typography.headlineMedium);Text("Saved file only",style=MaterialTheme.typography.labelSmall)}
                }
            }
            Text(proposal.target.name+" → "+proposal.nextName,style=MaterialTheme.typography.titleLarge)
            proposal.occurrences.take(visibleOccurrences).forEachIndexed{ordinal,occurrence->
                Surface(onClick={
                    scope.launch{
                        if(ChatTool.READ !in run.enabled()){station.report="Project read is disabled.";return@launch}
                        val fresh=withContext(Dispatchers.IO){runCatching{projectText(run.storage,proposal.edit.path)}.getOrNull()}
                        if(fresh!=null&&contentId(fresh.toByteArray())==proposal.sourceDigest&&ChatTool.READ in run.enabled())jump(proposal.edit.path,occurrence.line)
                        else station.report="Source changed after preview; reanalyze before navigating."
                    }
                },enabled=idle,shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier=Modifier.fillMaxWidth().testTag("checked-rename-occurrence-"+ordinal)){
                    Column(Modifier.padding(8.dp)){
                        Text((if(occurrence.declaration)"Declaration" else "Read candidate")+" · "+occurrence.line+":"+occurrence.column,style=MaterialTheme.typography.labelMedium)
                        Text(occurrence.excerpt,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if(proposal.occurrences.size>visibleOccurrences)TextButton({visibleOccurrences=(visibleOccurrences+30).coerceAtMost(120)},enabled=idle){Text("Show next rename occurrences")}
            Note("Source diff excerpt (bounded); every changed token is available above and listed in the final review.")
            Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surface){
                SelectionContainer{Text(proposal.edit.diff(),Modifier.fillMaxWidth().padding(10.dp).testTag("checked-rename-diff"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
            Note("Only these exact parser tokens would change. The shared source journal verifies the write and stores a one-file undo checkpoint. No project-wide rename or compiler guarantee.")
            task("Review and apply local rename"){
                val result=applyCheckedLocalRename(proposal)
                applied=result;plan=null;selected=null;name=""
                val saved=withContext(Dispatchers.IO){requireNotNull(projectText(storage,result.plan.edit.path))}
                val parsed=withContext(Dispatchers.Default){LocalStructure.parse(result.plan.edit.path,saved)}
                updateTree(parsed)
                status="Applied exactly "+result.plan.occurrences.size+" verified source token edits. Run the compiler/tests for semantic verification."
                "Reviewed rename applied; saved bytes verified and scoped source undo checkpoint recorded."
            }
            TextButton({plan=null;status="Rename preview discarded. No edit applied."},enabled=idle){Text("Discard rename preview")}
        }
        applied?.let{receipt->
            Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.primaryContainer){
                Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Icon(Icons.Outlined.CheckCircle,null)
                    Column{Text("Last applied rename",style=MaterialTheme.typography.labelMedium);Text(receipt.plan.target.name+" → "+receipt.plan.nextName,style=MaterialTheme.typography.titleMedium)}
                }
            }
            task("Review undo local rename"){
                undoCheckedLocalRename(receipt)
                applied=null;plan=null;selected=null;name=""
                val saved=withContext(Dispatchers.IO){requireNotNull(projectText(storage,receipt.plan.edit.path))}
                updateTree(withContext(Dispatchers.Default){LocalStructure.parse(receipt.plan.edit.path,saved)})
                status="Original saved source restored exactly. No unrelated files changed."
                "Undid the reviewed rename with the shared journal; restored original source."
            }
            Note("Direct undo refuses changed source or a replaced checkpoint. The scoped checkpoint also appears in Source tools.")
        }
        if(status.isNotBlank())Note(status)
    }
}
