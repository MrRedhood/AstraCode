package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.BlueprintLabel
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

private enum class CompareAction{MERGE,UNDO,CLEAR}
private data class CompareApproval(val action:CompareAction,val text:String,
    val comparison:ExplorerComparison?=null,val side:ExplorerCompareSide?=null,
    val selected:Set<Int> = emptySet(),val receipt:ExplorerCompareUndo?=null)

@Composable
private fun CompareCard(title:String,content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().glass(radius=12).padding(10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,style=MaterialTheme.typography.titleMedium)
        content()
    }
}
private fun lineForReview(token:String,limit:Int=240):String{
    val end=when{
        token.endsWith("\r\n")->" ⟨CRLF⟩"
        token.endsWith("\n")->" ⟨LF⟩"
        else->" ⟨no LF⟩"
    }
    val body=token.removeSuffix("\n").removeSuffix(if(token.endsWith("\r\n"))"\r" else "")
        .replace("\t","⇥").replace("\r","⟨CR⟩").replace("\uFEFF","⟨BOM⟩")
    val raw=if(body.length<=limit)body else body.take(limit).let{if(it.lastOrNull()?.let{Character.isHighSurrogate(it)}==true)it.dropLast(1)else it}+"…"
    val shortened=buildString{
        for(char in raw){
            if(Character.getType(char)==Character.FORMAT.toInt())append("⟨U+"+char.code.toString(16).uppercase().padStart(4,'0')+"⟩")
            else append(char)
        }
    }
    val trailing=shortened.takeLastWhile{it==' '}.length
    return shortened.dropLast(trailing)+"·".repeat(trailing)+end
}
@Composable
private fun LineHunkCard(hunk:ExplorerLineHunk,side:ExplorerCompareSide,checked:Boolean,canSelect:Boolean,onSelect:(Boolean)->Unit){
    val left=if(hunk.left.isEmpty())"between lines "+hunk.leftStart+" and "+(hunk.leftStart+1) else
        "line "+(hunk.leftStart+1)+(if(hunk.left.size==1)""else"–"+(hunk.leftStart+hunk.left.size))
    val right=if(hunk.right.isEmpty())"between lines "+hunk.rightStart+" and "+(hunk.rightStart+1) else
        "line "+(hunk.rightStart+1)+(if(hunk.right.size==1)""else"–"+(hunk.rightStart+hunk.right.size))
    CompareCard("Change "+(hunk.id+1)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                BlueprintLabel("LEFT · "+left)
                Note("RIGHT · "+right)
            }
            Checkbox(checked,onSelect,enabled=canSelect&&hunk.selectable,modifier=Modifier.testTag("explorer-compare-hunk-"+hunk.id))
        }
        fun preview(rows:List<String>,start:Int):String{
            if(rows.isEmpty())return "(no lines)"
            val shown=if(hunk.selectable)rows else rows.take(8)
            return shown.mapIndexed{i,row->"${start+i+1}  "+lineForReview(row)}.joinToString("\n")+
                if(shown.size<rows.size)"\n… ${rows.size-shown.size} more lines (read-only)"else""
        }
        val targetRows=if(side==ExplorerCompareSide.LEFT)hunk.left else hunk.right
        val sourceRows=if(side==ExplorerCompareSide.LEFT)hunk.right else hunk.left
        val targetStart=if(side==ExplorerCompareSide.LEFT)hunk.leftStart else hunk.rightStart
        val sourceStart=if(side==ExplorerCompareSide.LEFT)hunk.rightStart else hunk.leftStart
        Surface(color=MaterialTheme.colorScheme.errorContainer,contentColor=MaterialTheme.colorScheme.onErrorContainer,
            shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(7.dp)){
                Text("− TARGET · "+side.name,style=MaterialTheme.typography.labelMedium)
                SelectionContainer{Text(preview(targetRows,targetStart),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
        }
        Surface(color=MaterialTheme.colorScheme.secondaryContainer,contentColor=MaterialTheme.colorScheme.onSecondaryContainer,
            shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(7.dp)){
                Text("+ SOURCE · "+(if(side==ExplorerCompareSide.LEFT)"RIGHT"else"LEFT"),style=MaterialTheme.typography.labelMedium)
                SelectionContainer{Text(preview(sourceRows,sourceStart),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
        }
        if(!hunk.selectable)Note("This change exceeds complete review limits; it cannot be selected for writing.")
    }
}
@Composable
private fun ComparisonIdentity(label:String,file:ExplorerCompareFile){
    Column(Modifier.fillMaxWidth().glass(radius=7).padding(7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
            Icon(Icons.Outlined.Description,null,Modifier.size(18.dp))
            BlueprintLabel(label+" · "+file.bytes.size+" bytes")
        }
        Text(file.path,style=MaterialTheme.typography.bodyMedium)
        SelectionContainer{Text("SHA-256 "+file.hash,style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)}
        Note(if(file.writable)"Eligible exact UTF-8 source"else"Read-only comparison")
    }
}

@Composable
internal fun ExplorerComparePanel(access:ExplorerNavigatorAccess,leftPath:String,rightPath:String,
    onLeft:(String)->Unit,onRight:(String)->Unit,job:Job?,setJob:(Job?)->Unit,onStatus:(String)->Unit,modifier:Modifier){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val latest by rememberUpdatedState(access)
    var comparison by remember(access.workspaceId){mutableStateOf<ExplorerComparison?>(null)}
    var target by remember(access.workspaceId){mutableStateOf(ExplorerCompareSide.LEFT)}
    var selected by remember(access.workspaceId){mutableStateOf(emptySet<Int>())}
    var receipt by remember(access.workspaceId){mutableStateOf<ExplorerCompareUndo?>(null)}
    var receiptState by remember(access.workspaceId){mutableStateOf<ExplorerMergeReceiptState?>(null)}
    var loaded by remember(access.workspaceId){mutableStateOf(false)}
    var receiptError by remember(access.workspaceId){mutableStateOf("")}
    var approval by remember(access.workspaceId){mutableStateOf<CompareApproval?>(null)}
    val privateWorkspace=access.storage is FileManagementSystem
    val canMutate=privateWorkspace&&job==null&&loaded&&receiptError.isBlank()&&access.canMutate()
    LaunchedEffect(leftPath,rightPath){comparison=null;selected=emptySet();approval=null}
    suspend fun reloadReceipt(){
        try{
            val pending=try{withContext(Dispatchers.IO){access.records.read("pending").isNotEmpty()}}
                catch(cancel:CancellationException){throw cancel}
                catch(error:Exception){access.onPendingChanged(true);throw error}
            access.onPendingChanged(pending)
            val read=withContext(Dispatchers.IO){
                val saved=readExplorerCompareUndo(access.records)
                saved to saved?.let{inspectExplorerCompareUndo(access.storage,access.records,it)}
            }
            receipt=read.first;receiptState=read.second;receiptError="";loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(error:Exception){
            loaded=false;receiptError="Comparison receipt unavailable; existing data preserved."
        }
    }
    LaunchedEffect(access.records){if(privateWorkspace)reloadReceipt()}
    fun launchRead(){
        if(!privateWorkspace||job!=null)return
        lateinit var reading:Job
        reading=scope.launch(start=CoroutineStart.LAZY){
            try{
                comparison=null;selected=emptySet()
                comparison=runInterruptible(Dispatchers.IO){prepareExplorerComparison(access.storage,leftPath,rightPath)}
                onStatus("Compared exact local bytes. No files changed.")
            }catch(cancel:CancellationException){onStatus("Comparison stopped.");throw cancel}
            catch(error:Exception){onStatus(safeExplorerLabel(error.message.orEmpty(),220).ifBlank{"Could not compare selected files."})}
            finally{setJob(null)}
        }
        setJob(reading);reading.start()
    }
    fun requestMerge(){
        val review=comparison?:return
        if(!canMutate||receipt!=null||selected.isEmpty())return
        try{
            val changed=comparedMergedText(review,target,selected)
            val file=review.target(target)
            approval=CompareApproval(CompareAction.MERGE,
                "Apply only selected, fully reviewed changes "+selected.sorted().joinToString{(it+1).toString()}+
                    " to "+file.path+"?\n\nSource remains unchanged: "+review.source(target).path+
                    "\n\nExpected current SHA-256:\n"+file.hash+
                    "\nResult SHA-256:\n"+contentId(changed.toByteArray(Charsets.UTF_8))+
                    "\n\nBoth reviewed files are rechecked. The project transaction and exact Undo receipt are saved first.",
                review,target,selected.toSet())
        }catch(error:Exception){onStatus(safeExplorerLabel(error.message.orEmpty(),200))}
    }
    fun execute(request:CompareApproval){
        if(!canMutate||!latest.canMutate())return
        approval=null
        lateinit var running:Job
        running=scope.launch(start=CoroutineStart.LAZY){
            var lease:AutoCloseable?=null
            var affected:String?=null
            try{
                lease=acquireExplorerMutationLease(latest)
                check(latest.canMutate()){"Workspace became busy; inspect review again."}
                val rules=ProjectAiRuleMemory(context,access.workspaceId)
                fun guard(paths:List<String>){rules.read().checkMutation(paths)}
                affected=when(request.action){
                    CompareAction.MERGE->requireNotNull(request.comparison).target(requireNotNull(request.side)).path
                    CompareAction.UNDO->requireNotNull(request.receipt).path
                    CompareAction.CLEAR->null
                }
                val message=runInterruptible(Dispatchers.IO){
                    when(request.action){
                        CompareAction.MERGE->{
                            applyExplorerComparison(access.storage,access.records,requireNotNull(request.comparison),requireNotNull(request.side),request.selected,::guard)
                            "Selected line changes applied and exact result verified. Undo is available."
                        }
                        CompareAction.UNDO->{
                            undoExplorerComparison(access.storage,access.records,requireNotNull(request.receipt),::guard)
                            "Verified previous bytes restored; source unchanged."
                        }
                        CompareAction.CLEAR->{
                            clearExplorerComparisonReceipt(access.records,requireNotNull(request.receipt))
                            "Receipt cleared. No workspace file changed."
                        }
                    }
                }
                if(affected!=null){comparison=null;selected=emptySet()}
                onStatus(message)
            }catch(cancel:CancellationException){onStatus("Stopped. Inspect project recovery and comparison receipt before further changes.");throw cancel}
            catch(error:Exception){onStatus(safeExplorerLabel(error.message.orEmpty(),230).ifBlank{"Reviewed action stopped; inspect receipt."})}
            finally{
                withContext(NonCancellable){
                    try{
                        if(lease!=null){
                            reloadReceipt()
                            affected?.let{access.onEdited(listOf(it))}
                        }
                    }finally{try{lease?.close()}finally{setJob(null)}}
                }
            }
        }
        setJob(running);running.start()
    }
    if(!privateWorkspace){
        Column(modifier.padding(12.dp)){Note("File comparison and exact Undo require a private workspace; external document providers stay untouched.")}
        return
    }
    val snapshot=comparison
    LazyColumn(modifier.testTag("explorer-compare-panel"),verticalArrangement=Arrangement.spacedBy(8.dp)){
        item{
            CompareCard("Compare two local files"){
                Note("Compare arbitrary safe regular paths up to 128 KiB each. Exact line diff, byte hashes and read-only binary differences. No provider or internet.")
                OutlinedTextField(leftPath,onLeft,label={Text("Left exact path")},singleLine=true,enabled=job==null,modifier=Modifier.fillMaxWidth().testTag("explorer-compare-left"))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                    IconButton({val prior=leftPath;onLeft(rightPath);onRight(prior)},enabled=job==null&&leftPath!=rightPath){Icon(Icons.Outlined.CompareArrows,"Swap left and right paths")}
                }
                OutlinedTextField(rightPath,onRight,label={Text("Right exact path")},singleLine=true,enabled=job==null,modifier=Modifier.fillMaxWidth().testTag("explorer-compare-right"))
                Button(::launchRead,enabled=job==null&&leftPath!=rightPath&&explorerSafePath(leftPath)&&explorerSafePath(rightPath),
                    modifier=Modifier.fillMaxWidth().testTag("explorer-compare-read")){Text("Compare exact files")}
                if(job!=null){
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    TextButton({job.cancel()}){Text("Stop after current safe step")}
                }
            }
        }
        item{
            CompareCard("Last reviewed merge"){
                if(!loaded&&receiptError.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
                if(receiptError.isNotBlank())Note(receiptError)
                val undo=receipt
                if(loaded&&undo==null)Note("No comparison Undo receipt. Successful selected changes retain one encrypted exact reverse edit.")
                if(undo!=null){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                        Icon(Icons.Outlined.History,null)
                        Text(undo.path,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    }
                    Note(if(undo.committed)"Verified merge receipt"else"Interrupted or unconfirmed receipt; inspect actual bytes and existing project recovery.")
                    Note(when(receiptState){
                        ExplorerMergeReceiptState.MERGED->"Exact reviewed result is present. Explicit Undo can restore prior bytes."
                        ExplorerMergeReceiptState.ORIGINAL->"Original bytes are present already; no write needed."
                        ExplorerMergeReceiptState.CONFLICT->"Target bytes changed after review. Undo is blocked; no overwrite."
                        ExplorerMergeReceiptState.PENDING_RECOVERY->"A pending project revision transaction must be recovered before Undo."
                        else->"Current target cannot be verified; Undo is unavailable."
                    })
                    SelectionContainer{Text("Prior SHA-256\n"+contentId(undo.before.toByteArray(Charsets.UTF_8))+"\nMerged SHA-256\n"+contentId(undo.after.toByteArray(Charsets.UTF_8)),
                        fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                    if(receiptState==ExplorerMergeReceiptState.MERGED)Button({
                        approval=CompareApproval(CompareAction.UNDO,
                            "Restore exact prior bytes to "+undo.path+" only if the target still equals the reviewed merged bytes?\n\nExisting project transaction rules apply. Source files are unchanged.",receipt=undo)
                    },enabled=canMutate,modifier=Modifier.fillMaxWidth().testTag("explorer-compare-undo")){Text("Review Undo")}
                    OutlinedButton({
                        approval=CompareApproval(CompareAction.CLEAR,
                            "Forget the saved comparison Undo receipt for "+undo.path+"? All source and target files remain as they are.",receipt=undo)
                    },enabled=canMutate&&receiptState!=ExplorerMergeReceiptState.PENDING_RECOVERY,modifier=Modifier.fillMaxWidth().testTag("explorer-compare-clear")){Text("Keep files & clear receipt")}
                }
                if((loaded&&receipt!=null)||receiptError.isNotBlank()){
                    TextButton({
                        lateinit var checking:Job
                        checking=scope.launch(start=CoroutineStart.LAZY){try{reloadReceipt()}finally{setJob(null)}}
                        setJob(checking);checking.start()
                    },enabled=job==null){Text("Refresh receipt")}
                }
            }
        }
        if(snapshot!=null){
            item{
                CompareCard(if(snapshot.identical)"Exact byte match"else"Verified comparison"){
                    ComparisonIdentity("LEFT",snapshot.left)
                    ComparisonIdentity("RIGHT",snapshot.right)
                    if(snapshot.identical)Note("The files contain identical bytes.")
                    if(snapshot.text!=null&&!snapshot.identical){
                        val diff=snapshot.text
                        Note(if(diff.limited)"Diff exceeded the bounded line/cell/hunk budget; no selected write is permitted."else "${diff.hunks.size} exact change blocks")
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            FilterChip(target==ExplorerCompareSide.LEFT,{target=ExplorerCompareSide.LEFT;selected=emptySet()},{Text("Right → Left")},enabled=job==null)
                            FilterChip(target==ExplorerCompareSide.RIGHT,{target=ExplorerCompareSide.RIGHT;selected=emptySet()},{Text("Left → Right")},enabled=job==null)
                        }
                        if(!snapshot.canMerge(target))Note("Selected merge is available only for exact eligible UTF-8 source with a complete bounded line diff.")
                        if(receipt!=null)Note("Review or clear the prior receipt before starting a new selected merge.")
                        if(!access.canMutate())Note("Finish active work, save drafts and leave Plan mode before applying changes.")
                        Text("${selected.size} selected · only "+snapshot.target(target).path+" will be changed.")
                        Button(::requestMerge,enabled=canMutate&&receipt==null&&snapshot.canMerge(target)&&selected.isNotEmpty(),
                            modifier=Modifier.fillMaxWidth().testTag("explorer-compare-review")){Text("Review selected changes")}
                    }
                }
            }
            snapshot.binary?.let{bytes->
                item{
                    CompareCard("Binary positional differences"){
                        Note("${bytes.count} differing offsets (including length differences). This is not an insertion/deletion alignment.")
                        if(snapshot.showBinaryBytes){
                            val hex:(Int?)->String={value->value?.toString(16)?.uppercase()?.padStart(2,'0')?:"—"}
                            SelectionContainer{Text(bytes.firstDifferences.take(32).joinToString("\n"){
                                "0x"+it.offset.toString(16).uppercase().padStart(4,'0')+"   "+hex(it.left)+"  →  "+hex(it.right)
                            }.ifBlank{"No different offsets"},fontFamily=FontFamily.Monospace)}
                            if(bytes.count>32)Note("Showing first 32 differences.")
                        }else Note("Unknown binary type; raw byte values are withheld. Hash and count remain available.")
                        Note("Binary merge and writes are not supported here.")
                    }
                }
            }
            snapshot.text?.let{diff->
                items(diff.hunks,key={it.id}){hunk->
                    LineHunkCard(hunk,target,hunk.id in selected,canMutate&&receipt==null&&snapshot.canMerge(target)){
                        selected=if(it)selected+hunk.id else selected-hunk.id
                    }
                }
            }
        }
    }
    approval?.let{request->
        AlertDialog(onDismissRequest={approval=null},title={Text("Review comparison action")},text={
            Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
                SelectionContainer{Text(request.text)}
            }
        },confirmButton={TextButton({execute(request)},enabled=canMutate,modifier=Modifier.testTag("explorer-compare-confirm")){Text("Confirm reviewed action")}},
            dismissButton={TextButton({approval=null}){Text("Cancel")}})
    }
}
