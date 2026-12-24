package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*

@Composable
internal fun AdvancedWorkspaceFiles(storage:WorkspaceStorage,initialDirectory:String,associations:WorkspaceFileAssociations,
    showDotfiles:Boolean,onOpen:(String)->Unit,onProperties:(String)->Unit,onBrowse:(String)->Unit,
    onBatch:(Set<String>,String,String)->Unit,onDismiss:()->Unit,pendingRename:List<BatchRenameStep> = emptyList(),onRollback:(()->Unit)?=null){
    var left by remember(storage,initialDirectory){mutableStateOf(initialDirectory)}
    var right by remember(storage,initialDirectory){mutableStateOf("")}
    var side by remember{mutableStateOf("Left")}
    var selected by remember(storage){mutableStateOf(emptySet<String>())}
    var nested by remember{mutableStateOf(true)}
    var hidden by remember(showDotfiles){mutableStateOf(showDotfiles)}
    var association by remember{mutableStateOf<FileEntry?>(null)}
    var review by remember{mutableStateOf<String?>(null)}
    var renamePrefix by remember{mutableStateOf("")}
    var note by remember{mutableStateOf("")}
    val destination=if(side=="Left")right else left
    fun batch(kind:String){
        runCatching{if(kind=="rename")reviewBatchPrefixRename(selected,renamePrefix) else reviewAdvancedBatch(selected,destination,kind)}.onSuccess{review=kind}.onFailure{note=it.message.orEmpty()}
    }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Text("Dual-pane file manager",style=MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss){Text("Close")}
                }
                Note("Two independent folders. Select paths, choose the other pane as destination, then review exact operations using existing file safety. No automatic extraction or execution.")
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    FilterChip(side=="Left",{side="Left"},{Text("From left")})
                    FilterChip(side=="Right",{side="Right"},{Text("From right")})
                    FilterChip(nested,{nested=!nested},{Text("Visual file nesting")})
                    FilterChip(hidden,{hidden=!hidden},{Text("Hidden files")})
                }
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    TextButton({batch("copy")},enabled=selected.isNotEmpty()){Text("Copy to other pane")}
                    TextButton({batch("move")},enabled=selected.isNotEmpty()){Text("Move to other pane")}
                    TextButton({batch("delete")},enabled=selected.isNotEmpty()){Text("Trash selected")}
                    if(selected.isNotEmpty())TextButton({selected=emptySet()}){Text("Clear "+selected.size)}
                }
                if(pendingRename.isNotEmpty()){Note("An interrupted rename is awaiting review.");TextButton({onRollback?.invoke()}){Text("Review rollback")}}
                OutlinedTextField(renamePrefix,{renamePrefix=it.take(24)},label={Text("Batch rename prefix")},singleLine=true)
                TextButton({batch("rename")},enabled=selected.isNotEmpty()&&renamePrefix.isNotBlank()&&pendingRename.isEmpty()){Text("Batch rename")}
                if(note.isNotBlank())Note(note)
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)){
                    @Composable fun pane(label:String,path:String,update:(String)->Unit,mod:Modifier){
                        AdvancedFilesPane(storage,label,path,selected,{
                            if(it in selected)selected=selected-it
                            else if(selected.size<24){selected=selected+it;side=label}
                            else note="Select at most 24 exact items"
                        },update,nested,hidden,onOpen={entry->
                            when(associations.get(entry.name)){
                                LocalFileAssociation.PROPERTIES->onProperties(entry.path)
                                LocalFileAssociation.ARCHIVE->onBrowse(entry.path)
                                else->onOpen(entry.path)
                            }
                        },onAssociation={association=it},onBrowse=onBrowse,modifier=mod)
                    }
                    if(maxWidth>=600.dp)Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        pane("Left",left,{left=it;side="Left"},Modifier.weight(1f).fillMaxHeight())
                        pane("Right",right,{right=it;side="Right"},Modifier.weight(1f).fillMaxHeight())
                    }else Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        pane("Left",left,{left=it;side="Left"},Modifier.weight(1f).fillMaxWidth())
                        pane("Right",right,{right=it;side="Right"},Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
    association?.let{entry->
        AlertDialog(onDismissRequest={association=null},title={Text("File association · ."+localAssociationKey(entry.name))},text={
            Column{
                Note("This choice applies to eligible files of this extension in this workspace. It never runs files or external apps.")
                allowedFileAssociations(entry.name).forEach{choice->
                    TextButton({
                        try{associations.set(entry.name,choice);association=null}catch(e:Exception){note=e.message.orEmpty()}
                    }){Text((if(associations.get(entry.name)==choice)"✓ " else "")+choice.name.lowercase().replaceFirstChar{it.uppercase()})}
                }
            }
        },confirmButton={TextButton({association=null}){Text("Close")}})
    }
    review?.let{kind->
        val plan=runCatching{if(kind=="rename")reviewBatchPrefixRename(selected,renamePrefix) else reviewAdvancedBatch(selected,destination,kind)}.getOrNull()
        AlertDialog(onDismissRequest={review=null},title={Text("Review "+kind+" of "+selected.size+" items")},text={
            Column(Modifier.heightIn(max=350.dp).verticalScroll(rememberScrollState())){
                if(plan==null)Note("Selection or destination is invalid.")
                else plan.forEach{(from,to)->Text(from+" → "+(to?:"Trash"),style=MaterialTheme.typography.bodySmall)}
                Note("The existing operation confirmation rechecks destination, saves dirty tabs and never overwrites existing entries. Cancel there to leave files unchanged.")
            }
        },confirmButton={TextButton({
            if(plan!=null){review=null;onBatch(plan.map{it.first}.toSet(),if(kind=="rename")renamePrefix else destination,kind)}
        },enabled=plan!=null){Text("Continue to file review")}},dismissButton={TextButton({review=null}){Text("Cancel")}})
    }
}
@Composable
private fun AdvancedFilesPane(storage:WorkspaceStorage,label:String,path:String,selected:Set<String>,toggle:(String)->Unit,
    navigate:(String)->Unit,nested:Boolean,hidden:Boolean,onOpen:(FileEntry)->Unit,onAssociation:(FileEntry)->Unit,
    onBrowse:(String)->Unit,modifier:Modifier=Modifier){
    var listing by remember(storage,path,hidden){mutableStateOf(emptyList<FileEntry>())}
    var message by remember(storage,path){mutableStateOf("Loading")}
    var expanded by remember(storage,path){mutableStateOf(emptySet<String>())}
    var refresh by remember(path){mutableIntStateOf(0)}
    LaunchedEffect(storage,path,hidden,refresh){
        try{
            listing=withContext(Dispatchers.IO){
                storage.listDirectory(path).filterNot{WorkspaceSafety.isReservedPath(it.path)}
                    .filter{hidden||!it.name.startsWith('.')}.take(1000).sortedWith(compareBy<FileEntry>{it.type!=FileEntryType.DIRECTORY}.thenBy{it.name.lowercase()})
            };message=listing.size.toString()+" listed (up to 1,000)"
        }catch(e:CancellationException){throw e}catch(e:Exception){listing=emptyList();message="Folder unavailable"}
    }
    Surface(modifier=modifier,shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
        Column(Modifier.fillMaxSize().padding(6.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(label+" · /"+path,Modifier.weight(1f),maxLines=2,style=MaterialTheme.typography.labelLarge)
                TextButton({navigate(path.substringBeforeLast('/',""))},enabled=path.isNotBlank()){Text("Up")}
                TextButton({refresh++}){Text("Refresh")}
            }
            Note(message)
            val groups=remember(listing,nested){if(nested)localFileNests(listing)else listing.map{LocalFileNest(it,emptyList())}}
            val flat=remember(groups,expanded){
                buildList{
                    groups.forEach{group->
                        add(group.parent to group.companions.size)
                        if(group.parent.path in expanded)group.companions.forEach{add(it to -1)}
                    }
                }
            }
            LazyColumn(Modifier.weight(1f)){
                items(flat,key={it.first.path}){(entry,count)->
                    Column{
                        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                            Checkbox(entry.path in selected,{toggle(entry.path)},enabled=entry.type in setOf(FileEntryType.DIRECTORY,FileEntryType.FILE))
                            TextButton({
                                when(entry.type){FileEntryType.DIRECTORY->navigate(entry.path);FileEntryType.FILE->onOpen(entry);else->Unit}
                            },modifier=Modifier.weight(1f),enabled=entry.type in setOf(FileEntryType.DIRECTORY,FileEntryType.FILE)){
                                Text((if(count==-1)"↳ " else "")+(if(entry.type==FileEntryType.DIRECTORY)"📁 " else "")+entry.name,maxLines=2)
                            }
                            if(count>0)TextButton({expanded=if(entry.path in expanded)expanded-entry.path else expanded+entry.path}){Text(if(entry.path in expanded)"− "+count else "+ "+count)}
                        }
                        if(entry.type==FileEntryType.FILE)Row(Modifier.horizontalScroll(rememberScrollState()).padding(start=12.dp)){
                            if(isVirtualArchiveName(entry.name))TextButton({onBrowse(entry.path)}){Text("Browse archive")}
                            if(localAssociationKey(entry.name).isNotBlank())TextButton({onAssociation(entry)}){Text("Association")}
                        }
                    }
                }
            }
        }
    }
}
@Composable
internal fun VirtualArchiveBrowser(storage:WorkspaceStorage,path:String,onDismiss:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var snapshot by remember(storage,path){mutableStateOf<VirtualArchiveSnapshot?>(null)}
    var directory by remember(storage,path){mutableStateOf("")}
    var preview by remember(storage,path){mutableStateOf<Pair<String,String>?>(null)}
    var status by remember(storage,path){mutableStateOf("Reading archive index")}
    var worker by remember(storage,path){mutableStateOf<Job?>(null)}
    LaunchedEffect(storage,path){
        try{
            snapshot=withContext(Dispatchers.IO){readVirtualArchive(storage,path,context.cacheDir)}
            status="Read-only archive index."
        }catch(e:CancellationException){throw e}catch(e:Exception){status=cleaned(e.message.orEmpty()).take(180)}
    }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Text("Virtual archive",style=MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss){Text("Close")}
                }
                Note(path+" · no extraction, executable or external app launch. ZIP/APK/AAB/JAR/AAR, bounded regular-file TAR/TGZ only. TAR links and special/PAX entries rejected, safe text preview up to 64 KiB.")
                Note(status)
                val current=snapshot
                if(current!=null){
                    Row{
                        Text("/"+directory,Modifier.weight(1f))
                        TextButton({if(preview!=null)preview=null else directory=directory.substringBeforeLast('/',"")},enabled=directory.isNotBlank()||preview!=null){Text("Back")}
                    }
                    val content=preview
                    if(content!=null){
                        Text(content.first)
                        SelectionContainer{Text(content.second,Modifier.weight(1f).verticalScroll(rememberScrollState()))}
                    }else{
                        val children=remember(current,directory){virtualArchiveChildren(current.items,directory)}
                        LazyColumn(Modifier.weight(1f)){
                            items(children,key={it.path}){item->
                                TextButton({
                                    if(item.directory)directory=item.path
                                    else worker=scope.launch{
                                        try{
                                            val next=withContext(Dispatchers.IO){readVirtualArchive(storage,path,context.cacheDir,item.path,current.digest)}
                                            val text=next.preview?:error("No preview data")
                                            preview=item.path to text
                                            status="Redacted local text preview"
                                        }catch(e:CancellationException){throw e}catch(e:Exception){status=cleaned(e.message.orEmpty()).take(160)}
                                        finally{worker=null}
                                    }
                                },enabled=worker==null&&(item.directory||item.size<=65536&&isAiWorkspaceTextFile(item.path)&&!isSigningMaterial(item.path))){
                                    Text(item.path.substringAfterLast('/')+(if(item.directory)"/" else " · "+item.size+" bytes"))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
