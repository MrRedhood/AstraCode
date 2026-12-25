package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

private data class PendingFolderNavigation(val path:String,val intent:FolderHistoryIntent?)
private fun folderHistoryLabel(path:String)=if(path.isEmpty())"Workspace root"else safeExplorerLabel(path,400)

@Composable
internal fun ExplorerHistoryBar(access:ExplorerNavigatorAccess,currentDirectory:String,enabled:Boolean,
    onNavigateFolder:(String)->Unit,modifier:Modifier=Modifier){
    val scope=rememberCoroutineScope()
    val latestDirectory by rememberUpdatedState(currentDirectory)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestNavigate by rememberUpdatedState(onNavigateFolder)
    val latestAccess by rememberUpdatedState(access)
    fun sameWorkspace(owner:ExplorerNavigatorAccess)=
        latestAccess.workspaceId==owner.workspaceId&&latestAccess.storage===owner.storage
    var history by remember(access.workspaceId){mutableStateOf(ExplorerFolderHistory())}
    var loaded by remember(access.workspaceId){mutableStateOf(false)}
    var observedDirectory by remember(access.workspaceId){mutableStateOf<String?>(null)}
    var pending by remember(access.workspaceId){mutableStateOf<PendingFolderNavigation?>(null)}
    var busy by remember(access.workspaceId){mutableStateOf(false)}
    var status by remember(access.workspaceId){mutableStateOf("")}
    var error by remember(access.workspaceId){mutableStateOf("")}
    var reload by remember(access.workspaceId){mutableIntStateOf(0)}
    var showing by remember(access.workspaceId){mutableStateOf(false)}
    var timeline by remember(access.workspaceId){mutableStateOf(false)}
    var confirmClear by remember(access.workspaceId){mutableStateOf(false)}

    // The current folder reaching the Explorer is the evidence of navigation.
    // A requested but refused/cancelled callback never advances the cursor.
    LaunchedEffect(access.records,currentDirectory,reload){
        val requested=pending
        val coroutine=currentCoroutineContext()
        try{
            val result=withContext(Dispatchers.IO){
                observeFolderHistory(access.records,currentDirectory,requested?.takeIf{it.path==currentDirectory}?.intent){coroutine.isActive&&sameWorkspace(access)}
            }
            if(!sameWorkspace(access))return@LaunchedEffect
            history=result;observedDirectory=currentDirectory;loaded=true;error=""
            if(pending==requested&&requested!=null){
                pending=null
                status=if(requested.path==currentDirectory)""else"Another folder opened; recorded the actual visible location."
            }
        }catch(cancel:CancellationException){throw cancel}
        catch(_:Exception){
            loaded=false;error="Folder history could not be read or saved; existing data is preserved."
            pending=null
        }
    }
    LaunchedEffect(pending){
        val request=pending?:return@LaunchedEffect
        delay(2500)
        if(pending==request&&latestDirectory!=request.path){
            pending=null;status="Folder navigation was not completed. History did not advance."
        }
    }
    val aligned=loaded&&observedDirectory==currentDirectory
    val available=enabled&&aligned&&!busy&&pending==null
    val back=history.backIndex(currentDirectory)
    val forward=history.forwardIndex(currentDirectory)

    fun navigate(path:String,index:Int?){
        if(!available||!latestEnabled)return
        val prior=history
        val from=currentDirectory
        val owner=access
        val intent=index?.let{FolderHistoryIntent(prior,it,path)}
        busy=true;status=""
        scope.launch{
            try{
                val exists=withContext(Dispatchers.IO){verifyHistoryFolder(owner.storage,path)}
                // A matching path/history in another project is not authorization.
                currentCoroutineContext().ensureActive()
                if(!sameWorkspace(owner))throw CancellationException("Workspace changed during folder verification.")
                require(exists){"Folder no longer exists or is not an eligible directory. Its saved history is preserved."}
                check(latestEnabled&&latestDirectory==from&&history==prior){"The visible folder changed; retry navigation."}
                if(path==from){
                    if(intent!=null){
                        val coroutine=currentCoroutineContext()
                        val result=withContext(Dispatchers.IO){observeFolderHistory(owner.records,path,intent){coroutine.isActive&&sameWorkspace(owner)}}
                        if(!sameWorkspace(owner))throw CancellationException("Workspace changed during history navigation.")
                        history=result;observedDirectory=path
                    }
                    showing=false
                }else{
                    currentCoroutineContext().ensureActive()
                    if(!sameWorkspace(owner))throw CancellationException("Workspace changed before folder navigation.")
                    pending=PendingFolderNavigation(path,intent)
                    latestNavigate(path)
                    showing=false
                }
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){
                pending=null;status=safeExplorerLabel(error.message.orEmpty(),180).ifBlank{"Cannot verify folder access. History is preserved."}
            }finally{busy=false}
        }
    }
    fun forget(path:String){
        if(!available||path==currentDirectory)return
        val prior=history;val actual=currentDirectory
        busy=true
        scope.launch{
            try{
                history=withContext(Dispatchers.IO){forgetFolderHistory(access.records,prior,path,actual)}
                status="Removed saved visits only; no files or folders changed."
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){status=safeExplorerLabel(error.message.orEmpty(),180);reload++}
            finally{busy=false}
        }
    }
    fun clear(){
        if(!available)return
        val prior=history;val actual=currentDirectory
        confirmClear=false;busy=true
        scope.launch{
            try{
                history=withContext(Dispatchers.IO){clearFolderHistory(access.records,prior,actual)}
                status="History cleared. Current eligible folder retained; no project files changed."
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){status=safeExplorerLabel(error.message.orEmpty(),180);reload++}
            finally{busy=false}
        }
    }
    Column(modifier.fillMaxWidth().padding(horizontal=8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Row(Modifier.fillMaxWidth().glass(radius=10).padding(horizontal=3.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
            IconButton({back?.let{navigate(history.entries[it],it)}},enabled=available&&back!=null,
                modifier=Modifier.testTag("explorer-history-back")){
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Previous folder")
            }
            IconButton({forward?.let{navigate(history.entries[it],it)}},enabled=available&&forward!=null,
                modifier=Modifier.testTag("explorer-history-forward")){
                Icon(Icons.AutoMirrored.Outlined.ArrowForward,"Next folder")
            }
            Column(Modifier.weight(1f)){
                Text(if(!loaded)"Folder history"else if(history.current!=currentDirectory)"Outside saved history"
                    else "${history.cursor+1} / ${history.entries.size} visited",
                    style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.testTag("explorer-history-position"))
                if(!historyFolderPath(currentDirectory))Text("Protected path not recorded",style=MaterialTheme.typography.labelSmall,maxLines=1)
            }
            if(error.isNotBlank()){
                TextButton({reload++},enabled=!busy){Text("Retry")}
            }else TextButton({showing=true},enabled=available,modifier=Modifier.testTag("explorer-history-open")){
                Icon(Icons.Outlined.History,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("History")
            }
        }
        BlueprintActivityStrip(busy||pending!=null,if(pending!=null)"Waiting for folder navigation…" else "Updating folder history…",tag="explorer-history-activity")
        if(!enabled)Text("Finish selection or save the active draft before history navigation.",style=MaterialTheme.typography.labelSmall,maxLines=2)
        if(error.isNotBlank())Text(error,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
        if(status.isNotBlank()&&!showing)Text(status,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
    if(showing){
        AlertDialog(onDismissRequest={if(!busy){showing=false;confirmClear=false}},
            title={Text(if(confirmClear)"Clear folder history?"else"Folder history")},
            text={
                if(confirmClear){
                    Text("Remove only saved folder visits and recent-folder metadata for this workspace. The current eligible folder remains. No project files or directories will be removed.")
                }else Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        FilterChip(!timeline,{timeline=false},{Text("Recent folders")},modifier=Modifier.testTag("explorer-history-recent"))
                        FilterChip(timeline,{timeline=true},{Text("Timeline")},modifier=Modifier.testTag("explorer-history-timeline"))
                    }
                    if(status.isNotBlank())Note(status)
                    BlueprintActivityStrip(busy,"Updating folder history…",tag="explorer-history-dialog-activity")
                    val rows=if(timeline)history.entries else history.recent
                    Note(if(timeline)"Jump to a saved timeline position. New navigation from an earlier position replaces its forward branch."
                        else "Most recently visited eligible folders, saved privately for this workspace.")
                    if(rows.isEmpty())Note("No eligible folders recorded yet.")
                    else LazyColumn(Modifier.fillMaxWidth().heightIn(max=340.dp).testTag("explorer-history-list"),
                        verticalArrangement=Arrangement.spacedBy(5.dp)){
                        itemsIndexed(rows,key={index,path->"$index:$path"}){index,path->
                            val active=if(timeline)index==history.cursor&&path==currentDirectory else path==currentDirectory
                            Row(Modifier.fillMaxWidth().glass(radius=7).padding(5.dp),verticalAlignment=Alignment.CenterVertically){
                                Icon(Icons.Outlined.FolderOpen,null,Modifier.size(20.dp),tint=MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(5.dp))
                                Column(Modifier.weight(1f)){
                                    Text(folderHistoryLabel(path),style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                    if(active)Note("Current")
                                    else if(timeline)Text("Visit "+(index+1),style=MaterialTheme.typography.labelSmall)
                                }
                                TextButton({navigate(path,if(timeline)index else null)},enabled=available&&!active,
                                    modifier=Modifier.testTag("explorer-history-jump-"+index)){Text("Open")}
                                IconButton({forget(path)},enabled=available&&path!=currentDirectory,
                                    modifier=Modifier.testTag("explorer-history-forget-"+index)){
                                    Icon(Icons.Outlined.Close,"Forget saved visits to "+folderHistoryLabel(path),Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton={
                if(confirmClear)TextButton(::clear,enabled=available,modifier=Modifier.testTag("explorer-history-clear-confirm")){Text("Clear saved visits")}
                else TextButton({showing=false},enabled=!busy){Text("Done")}
            },
            dismissButton={
                if(confirmClear)TextButton({confirmClear=false}){Text("Cancel")}
                else TextButton({confirmClear=true},enabled=available&&(history.entries.size>1||history.recent.size>1),
                    modifier=Modifier.testTag("explorer-history-clear")){Text("Clear history")}
            })
    }
}
