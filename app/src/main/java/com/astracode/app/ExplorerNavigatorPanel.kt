package com.astracode.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.ui.theme.BlueprintLabel
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

/** Root-provided editor/navigation hooks. These do not create new workspaces,
 * grant storage permissions, or silently synchronize external copies. */
internal data class ExplorerNavigatorAccess(
    val storage:WorkspaceStorage,val records:ProjectRecords,val workspaceId:String,
    val currentDirectory:String,val currentFile:String?,val recentPaths:List<String>,
    val canMutate:()->Boolean,val onReveal:(String)->Unit,val onDiff:(String,Boolean)->Unit,
    val onCopiesChanged:(List<String>,List<String>)->Unit,
    val tryBeginMutation:()->Boolean=canMutate,
    val finishMutation:()->Unit={},
    val onEdited:(List<String>)->Unit={},
    val onPendingChanged:(Boolean)->Unit={}
)

/** Hold the root workspace lease until the journal/UI refresh is complete.
 * A denied acquire never receives a release or starts filesystem writes. */
internal fun acquireExplorerMutationLease(access:ExplorerNavigatorAccess):AutoCloseable{
    check(access.canMutate()&&access.tryBeginMutation()){"Workspace became busy or Plan mode is active; review again."}
    var closed=false
    return AutoCloseable{if(!closed){closed=true;access.finishMutation()}}
}

@Composable
internal fun rememberExplorerGitSnapshot(storage:WorkspaceStorage?,revision:Any?,enabled:Boolean=true):ExplorerGitSnapshot{
    var snapshot by remember(storage){mutableStateOf(ExplorerGitSnapshot.unavailable("Local Git status not checked."))}
    LaunchedEffect(storage,revision,enabled){
        if(storage !is FileManagementSystem||!enabled){
            snapshot=ExplorerGitSnapshot.unavailable(if(storage==null)"Git status unavailable."else if(!enabled)"Git status paused."else "Git requires a private repository.")
            return@LaunchedEffect
        }
        snapshot=ExplorerGitSnapshot.unavailable("Refreshing local Git status…")
        delay(240)
        try{
            snapshot=runInterruptible(Dispatchers.IO){readExplorerGit(storage)}
        }catch(cancel:CancellationException){throw cancel}catch(error:Exception){
            snapshot=ExplorerGitSnapshot.unavailable("Local Git status unavailable: "+safeExplorerLabel(error.message.orEmpty(),160))
        }
    }
    return snapshot
}

@Composable
internal fun ExplorerGitBadgeView(badge:ExplorerGitBadge?,path:String,modifier:Modifier=Modifier){
    if(badge==null||badge.marks.isEmpty())return
    val error=ExplorerGitMark.CONFLICT in badge.marks
    Surface(
        color=if(error)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor=if(error)MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape=MaterialTheme.shapes.small,
        modifier=modifier.testTag("explorer-git-badge-"+path).semantics{contentDescription=badge.description}
    ){
        Text(badge.compact,Modifier.padding(horizontal=5.dp,vertical=3.dp),style=MaterialTheme.typography.labelSmall,maxLines=1)
    }
}
@Composable
private fun NavigatorCard(title:String,description:String,content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().glass(radius=13).padding(11.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,style=MaterialTheme.typography.titleMedium)
        if(description.isNotBlank())Note(description)
        content()
    }
}

@Composable
private fun NavigatorPathIdentity(entry:ExplorerIndexedEntry){
    val icon=when(entry.kind){
        ExplorerKind.FOLDER->Icons.Outlined.FolderOpen
        ExplorerKind.CONFIG->Icons.Outlined.Settings
        ExplorerKind.ENTRY->Icons.Outlined.Launch
        ExplorerKind.TEST->Icons.Outlined.BugReport
        ExplorerKind.RESOURCE,ExplorerKind.ASSET->Icons.Outlined.Image
        ExplorerKind.DOC->Icons.Outlined.Description
        ExplorerKind.SOURCE->Icons.Outlined.Code
        ExplorerKind.OTHER->Icons.Outlined.InsertDriveFile
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
        Box(Modifier.size(34.dp).glass(radius=7),contentAlignment=Alignment.Center){Icon(icon,null,Modifier.size(21.dp),tint=MaterialTheme.colorScheme.secondary)}
        Column(Modifier.weight(1f)){
            Text(entry.name,style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(entry.path,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
            Note(entry.kind.label+if(!entry.directory&&entry.bytes>=0)" · "+entry.bytes+" B"else "")
        }
    }
}

@Composable
internal fun ExplorerNavigatorDialog(
    access:ExplorerNavigatorAccess,git:ExplorerGitSnapshot,includeDotfiles:Boolean,
    onRefreshGit:()->Unit,onOpen:(String)->Unit,onReveal:(String)->Unit,onFavoritesChanged:()->Unit,
    onDismiss:()->Unit
){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var page by remember(access.workspaceId){mutableStateOf("Quick open")}
    var query by remember(access.workspaceId){mutableStateOf("")}
    var kind by remember(access.workspaceId){mutableStateOf<ExplorerKind?>(null)}
    var includeHidden by remember(access.workspaceId){mutableStateOf(includeDotfiles)}
    var includeGenerated by remember(access.workspaceId){mutableStateOf(false)}
    var scans by remember(access.workspaceId){mutableIntStateOf(0)}
    var index by remember(access.workspaceId){mutableStateOf<ExplorerIndex?>(null)}
    var scanning by remember(access.workspaceId){mutableStateOf(true)}
    var indexError by remember(access.workspaceId){mutableStateOf("")}
    var favorites by remember(access.workspaceId){mutableStateOf(emptyList<ExplorerFavorite>())}
    var pinsLoaded by remember(access.workspaceId){mutableStateOf(false)}
    var pinsBusy by remember(access.workspaceId){mutableStateOf(false)}
    var pinsError by remember(access.workspaceId){mutableStateOf("")}
    var renameFavorite by remember{mutableStateOf<ExplorerFavorite?>(null)}
    var renameLabel by remember{mutableStateOf("")}
    var copyRequests by remember(access.workspaceId){mutableStateOf(linkedMapOf<String,String>())}
    var compareLeft by remember(access.workspaceId){mutableStateOf("")}
    var compareRight by remember(access.workspaceId){mutableStateOf("")}
    var copyJob by remember(access.workspaceId){mutableStateOf<Job?>(null)}
    var status by remember(access.workspaceId){mutableStateOf("")}
    fun chooseCompare(path:String){
        if(!explorerSafePath(path)||path==compareLeft||path==compareRight)return
        if(compareLeft.isEmpty()){compareLeft=path;status="First comparison path selected; choose a second file."}
        else {compareRight=path;page="Compare";status="Both comparison paths selected. Check exact files before making changes."}
    }

    LaunchedEffect(access.storage,includeHidden,includeGenerated,scans){
        scanning=true;indexError="";index=null
        try{index=withContext(Dispatchers.IO){indexExplorer(access.storage,includeHidden,includeGenerated)}}
        catch(cancel:CancellationException){throw cancel}catch(error:Exception){indexError=safeExplorerLabel(error.message.orEmpty(),180).ifBlank{"Could not index eligible paths."}}
        finally{scanning=false}
    }
    LaunchedEffect(access.records){
        try{favorites=withContext(Dispatchers.IO){readExplorerFavorites(access.records)};pinsLoaded=true}
        catch(cancel:CancellationException){throw cancel}catch(_:Exception){pinsError="Saved favorites could not be read. Existing data is preserved.";pinsLoaded=false}
    }
    fun persistPins(next:List<ExplorerFavorite>){
        if(pinsBusy||!pinsLoaded)return
        pinsBusy=true
        scope.launch{
            try{
                withContext(Dispatchers.IO){saveExplorerFavorites(access.records,next)}
                favorites=next;onFavoritesChanged();pinsError=""
            }catch(cancel:CancellationException){throw cancel}catch(error:Exception){pinsError=safeExplorerLabel(error.message.orEmpty(),160).ifBlank{"Could not save favorites."}}
            finally{pinsBusy=false}
        }
    }
    fun togglePin(entry:ExplorerIndexedEntry){
        if(pinsBusy||!pinsLoaded)return
        if(favorites.any{it.path==entry.path}){persistPins(favorites.filter{it.path!=entry.path});return}
        pinsBusy=true
        scope.launch{
            try{
                require(favorites.size<40){"Remove a favorite before adding another."}
                val found=explorerRead(access.storage){withContext(Dispatchers.IO){findWorkspaceEntry(access.storage,entry.path)}}
                require(found!=null&&found.type==(if(entry.directory)FileEntryType.DIRECTORY else FileEntryType.FILE)){"Selected path changed or no longer exists."}
                val next=favorites+ExplorerFavorite(entry.path,entry.directory,safeExplorerLabel(entry.name,64).ifBlank{"Favorite"})
                withContext(Dispatchers.IO){saveExplorerFavorites(access.records,next)}
                favorites=next;onFavoritesChanged();pinsError=""
            }catch(cancel:CancellationException){throw cancel}catch(error:Exception){pinsError=safeExplorerLabel(error.message.orEmpty(),180).ifBlank{"Could not save favorite."}}
            finally{pinsBusy=false}
        }
    }
    fun queueCopy(path:String){
        if(copyRequests.containsKey(path)){copyRequests=LinkedHashMap(copyRequests).apply{remove(path)};return}
        if(copyRequests.size>=12){status="Choose at most twelve regular files.";return}
        val name=path.substringAfterLast('/')
        fun inCurrent(file:String)=if(access.currentDirectory.isBlank())file else access.currentDirectory+"/"+file
        val destination=inCurrent(name).let{if(it==path)inCurrent("copy-"+name)else it}
        copyRequests=LinkedHashMap(copyRequests).apply{put(path,destination)}
        status="Added exact source path to the copy draft."
    }
    val pinPaths=remember(favorites){favorites.map{it.path}.toSet()}
    var ranked by remember(index,query,kind,pinPaths){mutableStateOf(emptyList<ExplorerIndexedEntry>())}
    var ranking by remember(index,query,kind,pinPaths){mutableStateOf(index!=null)}
    LaunchedEffect(index,query,kind,pinPaths,access.recentPaths){
        val current=index
        if(current!=null){
            delay(100)
            ranked=withContext(Dispatchers.Default){rankExplorer(current.entries,query,kind,access.recentPaths,pinPaths)}
        }
        ranking=false
    }
    val indexedByPath=remember(index){index?.entries?.associateBy{it.path}.orEmpty()}
    fun checkedReveal(path:String){
        scope.launch{
            try{
                require(explorerSafePath(path))
                val actual=explorerRead(access.storage){withContext(Dispatchers.IO){findWorkspaceEntry(access.storage,path)}}
                require(actual!=null&&actual.type in setOf(FileEntryType.FILE,FileEntryType.DIRECTORY)){"That path is absent or unsupported. For a missing Git path, open its diff instead."}
                onReveal(path)
            }catch(cancel:CancellationException){throw cancel}catch(error:Exception){status=safeExplorerLabel(error.message.orEmpty(),180)}
        }
    }
    fun favoriteAction(file:ExplorerFavorite,open:Boolean){
        scope.launch{
            try{
                val actual=explorerRead(access.storage){withContext(Dispatchers.IO){findWorkspaceEntry(access.storage,file.path)}}
                require(actual!=null&&actual.type==(if(file.directory)FileEntryType.DIRECTORY else FileEntryType.FILE)){"Favorite no longer points to the same eligible type. Remove or pin a fresh path."}
                if(open)onOpen(file.path)else onReveal(file.path)
            }catch(cancel:CancellationException){throw cancel}catch(error:Exception){pinsError=safeExplorerLabel(error.message.orEmpty(),180)}
        }
    }
    Dialog(onDismissRequest={if(copyJob==null&&!pinsBusy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Row(Modifier.fillMaxWidth().glass(radius=14).padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                    IconButton({if(copyJob==null&&!pinsBusy)onDismiss()},enabled=copyJob==null&&!pinsBusy){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Close project navigator")}
                    Column(Modifier.weight(1f)){
                        BlueprintLabel("PROJECT NAVIGATOR")
                        Text(access.storage.displayName,style=MaterialTheme.typography.titleLarge,maxLines=1)
                    }
                    Icon(Icons.Outlined.FolderOpen,null,Modifier.size(26.dp),tint=MaterialTheme.colorScheme.secondary)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("Quick open","Favorites","Entry points","Git changes","Copy review","Compare").forEachIndexed{i,label->
                        FilterChip(page==label,{page=label;status=""},{Text(if(label=="Copy review"&&copyRequests.isNotEmpty())"$label (${copyRequests.size})"else label)},
                            enabled=copyJob==null,modifier=Modifier.testTag("explorer-navigator-tab-"+i))
                    }
                }
                if(status.isNotBlank())Note(status)
                when(page){
                    "Quick open","Entry points"->{
                        Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            if(page=="Quick open"){
                                OutlinedTextField(query,{query=it.take(140)},label={Text("Fuzzy file or folder path")},singleLine=true,
                                    modifier=Modifier.fillMaxWidth().testTag("explorer-quick-open-query"),leadingIcon={Icon(Icons.Outlined.Search,null)})
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                    FilterChip(kind==null,{kind=null},{Text("All")})
                                    ExplorerKind.entries.forEach{item->FilterChip(kind==item,{kind=item},{Text(item.label)})}
                                }
                            }else Note("Actual saved paths grouped by common Android, web, native, backend and test entry/config conventions. No framework execution or generated app.")
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                FilterChip(includeHidden,{includeHidden=!includeHidden},{Text("Hidden")})
                                FilterChip(includeGenerated,{includeGenerated=!includeGenerated},{Text("Generated/deps")})
                                OutlinedButton({scans++},enabled=!scanning,modifier=Modifier.testTag("explorer-navigator-rescan")){Text("Rescan paths")}
                            }
                            if(scanning)LinearProgressIndicator(Modifier.fillMaxWidth())
                            if(indexError.isNotBlank())Note(indexError)
                            index?.let{measured->
                                Note("${measured.entries.size} eligible paths · ${measured.visited} visited"+
                                    (if(measured.skippedGenerated>0)" · ${measured.skippedGenerated} dependency/generated folders not expanded"else"")+
                                    (if(measured.unreadable>0)" · ${measured.unreadable} unreadable folders"else"")+
                                    (if(measured.bounded)" · scanning bound reached; refine your project scope"else""))
                            }
                            if(page=="Quick open"&&query.isBlank()&&access.currentFile?.let(::explorerSafePath)==true){
                                OutlinedButton({checkedReveal(requireNotNull(access.currentFile))},modifier=Modifier.fillMaxWidth().testTag("explorer-reveal-active")){
                                    Icon(Icons.Outlined.MyLocation,null);Spacer(Modifier.width(6.dp));Text("Reveal active file")
                                }
                            }
                            val entries=if(page=="Entry points"){
                                index?.entries?.filter{it.kind in setOf(ExplorerKind.ENTRY,ExplorerKind.CONFIG,ExplorerKind.TEST)}?.sortedWith(
                                    compareBy<ExplorerIndexedEntry>{when(it.kind){ExplorerKind.ENTRY->0;ExplorerKind.CONFIG->1;else->2}}
                                        .thenBy{it.path.count{c->c=='/'}}.thenBy{it.path})?.take(100).orEmpty()
                            }else ranked
                            if(!scanning&&page=="Quick open"&&ranking)Note("Ranking eligible paths…")
                            else if(!scanning&&entries.isEmpty())Note("No eligible matching paths. Try another name or rescan.")
                            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("explorer-navigator-results"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                items(entries,key={it.path}){entry->
                                    NavigatorEntryRow(entry,git.badge(entry.path,entry.directory),entry.path in pinPaths,pinsLoaded&&!pinsBusy,
                                        onOpen={onOpen(entry.path)},onReveal={checkedReveal(entry.path)},onPin={togglePin(entry)},
                                        copied=entry.path in copyRequests,onCopy=if(!entry.directory&&access.storage is FileManagementSystem)({queueCopy(entry.path)})else null,
                                        onCompare=if(!entry.directory&&access.storage is FileManagementSystem)({chooseCompare(entry.path)})else null,
                                        compareChosen=entry.path==compareLeft||entry.path==compareRight)
                                }
                            }
                        }
                    }
                    "Favorites"->{
                        Column(Modifier.weight(1f).fillMaxWidth()){
                            Note("Encrypted per-workspace pins, independent of editor tabs. Missing paths stay visible until you explicitly remove or repin them.")
                            if(pinsError.isNotBlank())Note(pinsError)
                            if(!pinsLoaded&&pinsError.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
                            if(favorites.isEmpty()&&pinsLoaded)Note("Pin any eligible file or folder from Quick open or Entry points.")
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                items(favorites,key={it.path}){favorite->
                                    NavigatorCard(favorite.title,favorite.path){
                                        val observed=indexedByPath[favorite.path]
                                        Note(if(observed==null)"Not in current bounded index; verified before opening." else observed.kind.label)
                                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                            TextButton({favoriteAction(favorite,true)},enabled=!pinsBusy){Text("Open")}
                                            TextButton({favoriteAction(favorite,false)},enabled=!pinsBusy){Text("Reveal")}
                                            TextButton({renameFavorite=favorite;renameLabel=favorite.title},enabled=!pinsBusy){Text("Label")}
                                            TextButton({val next=favorites.toMutableList();val at=next.indexOf(favorite);if(at>0)next.add(at-1,next.removeAt(at));persistPins(next)},enabled=!pinsBusy&&favorites.firstOrNull()!=favorite){Text("Up")}
                                            TextButton({val next=favorites.toMutableList();val at=next.indexOf(favorite);if(at>=0&&at<next.lastIndex)next.add(at+1,next.removeAt(at));persistPins(next)},enabled=!pinsBusy&&favorites.lastOrNull()!=favorite){Text("Down")}
                                            TextButton({persistPins(favorites.filter{it.path!=favorite.path})},enabled=!pinsBusy){Text("Unpin")}
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "Git changes"->{
                        Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            NavigatorCard(git.branch?.let{"Branch · "+it}?:"Local repository",git.message){
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                    ExplorerCount("Staged",git.paths.count{ExplorerGitMark.STAGED in it.value},Modifier.weight(1f))
                                    ExplorerCount("Working",git.paths.count{ExplorerGitMark.WORKING in it.value},Modifier.weight(1f))
                                    ExplorerCount("Conflict",git.paths.count{ExplorerGitMark.CONFLICT in it.value},Modifier.weight(1f))
                                }
                                OutlinedButton(onRefreshGit,modifier=Modifier.fillMaxWidth().testTag("explorer-navigator-git-refresh")){Text("Refresh local Git status")}
                                Note("Working includes modified, missing and untracked files. No shell, fetch, push or staging. A missing path can still have a Git diff.")
                            }
                            var changesQuery by remember{mutableStateOf("")}
                            var markFilter by remember{mutableStateOf<ExplorerGitMark?>(null)}
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                FilterChip(markFilter==null,{markFilter=null},{Text("All")})
                                ExplorerGitMark.entries.forEach{mark->FilterChip(markFilter==mark,{markFilter=mark},{Text(mark.name.lowercase().replaceFirstChar{it.uppercase()})})}
                            }
                            OutlinedTextField(changesQuery,{changesQuery=it.take(140)},label={Text("Filter changed paths")},singleLine=true,modifier=Modifier.fillMaxWidth())
                            val rows=remember(git,changesQuery,markFilter){git.paths.entries.filter{it.key.contains(changesQuery,true)&&(markFilter==null||markFilter in it.value)}
                                .sortedWith(compareByDescending<Map.Entry<String,Set<ExplorerGitMark>>>{ExplorerGitMark.CONFLICT in it.value}.thenBy{it.key}).take(160)}
                            if(rows.isEmpty())Note("No matching eligible changed paths.")
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                items(rows,key={it.key}){(path,marks)->
                                    NavigatorCard(path,ExplorerGitBadge(marks).description){
                                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                            ExplorerGitBadgeView(ExplorerGitBadge(marks),path)
                                            if(ExplorerGitMark.STAGED in marks)TextButton({onDismiss();access.onDiff(path,true)},enabled=astraValidLink(AstraLink.GitDiff(path,true))){Text("Staged diff")}
                                            if(ExplorerGitMark.WORKING in marks||ExplorerGitMark.CONFLICT in marks)TextButton({onDismiss();access.onDiff(path,false)},enabled=astraValidLink(AstraLink.GitDiff(path,false))){Text("Working diff")}
                                            TextButton({checkedReveal(path)}){Text("Reveal path")}
                                        }
                                    }
                                }
                            }
                            if(git.paths.size>160)Note("Showing up to 160 matching changed paths; use filter to narrow.")
                        }
                    }
                    "Copy review"->ExplorerCopyReviewPanel(access,copyRequests,{copyRequests=LinkedHashMap(it)},copyJob,{copyJob=it},
                        onStatus={status=it},modifier=Modifier.weight(1f).fillMaxWidth())
                    "Compare"->ExplorerComparePanel(access,compareLeft,compareRight,
                        {compareLeft=it.take(400)},{compareRight=it.take(400)},copyJob,{copyJob=it},
                        onStatus={status=it},modifier=Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
    renameFavorite?.let{favorite->
        AlertDialog(onDismissRequest={renameFavorite=null},title={Text("Favorite label")},text={
            OutlinedTextField(renameLabel,{renameLabel=it.take(64)},label={Text("Friendly label")},singleLine=true)
        },confirmButton={TextButton({
            val text=renameLabel.trim()
            if(runCatching{ExplorerFavorite(favorite.path,favorite.directory,text)}.isSuccess){
                persistPins(favorites.map{if(it.path==favorite.path)it.copy(title=text)else it});renameFavorite=null
            }
        },enabled=renameLabel.trim().isNotBlank()&&renameLabel.trim()==safeExplorerLabel(renameLabel.trim(),64)&&!pinsBusy){Text("Save label")}},dismissButton={TextButton({renameFavorite=null}){Text("Cancel")}})
    }
}

@Composable
private fun NavigatorEntryRow(entry:ExplorerIndexedEntry,badge:ExplorerGitBadge?,pinned:Boolean,pinsEnabled:Boolean,
    onOpen:()->Unit,onReveal:()->Unit,onPin:()->Unit,copied:Boolean,onCopy:(()->Unit)?,
    onCompare:(()->Unit)?=null,compareChosen:Boolean=false){
    Column(Modifier.fillMaxWidth().glass(radius=10).padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){NavigatorPathIdentity(entry)}
            ExplorerGitBadgeView(badge,entry.path)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
            Button(onOpen,modifier=Modifier.testTag("explorer-quick-open-"+entry.path)){Text(if(entry.directory)"Enter"else"Open")}
            TextButton(onReveal,modifier=Modifier.testTag("explorer-reveal-"+entry.path)){Text("Reveal")}
            IconButton(onPin,enabled=pinsEnabled,modifier=Modifier.testTag("explorer-pin-"+entry.path)){
                Icon(if(pinned)Icons.Outlined.Star else Icons.Outlined.StarBorder,if(pinned)"Unpin "+entry.name else "Pin "+entry.name,
                    tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.size(22.dp))
            }
            if(onCopy!=null)TextButton(onCopy){Text(if(copied)"Remove copy"else"Queue copy")}
            if(onCompare!=null)TextButton(onCompare,enabled=!compareChosen,modifier=Modifier.testTag("explorer-compare-choose-"+entry.path)){
                Text(if(compareChosen)"Compared path"else"Compare")
            }
        }
    }
}
@Composable
private fun ExplorerCount(label:String,count:Int,modifier:Modifier){
    Column(modifier.glass(radius=7).padding(7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Text(count.toString(),style=MaterialTheme.typography.titleMedium)
        Text(label,style=MaterialTheme.typography.labelSmall)
    }
}

private enum class CopyReviewAction{START,RESUME,ROLLBACK,FORGET}
private data class CopyReviewConfirmation(val action:CopyReviewAction,val plan:ExplorerCopyPlan?,val receipt:ExplorerCopyJournal?)
@Composable
private fun ExplorerCopyReviewPanel(access:ExplorerNavigatorAccess,requests:Map<String,String>,setRequests:(Map<String,String>)->Unit,
    job:Job?,setJob:(Job?)->Unit,onStatus:(String)->Unit,modifier:Modifier){
    val context=LocalContext.current
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    val latest by rememberUpdatedState(access)
    val latestRequests by rememberUpdatedState(requests)
    val scope=rememberCoroutineScope()
    var manualSource by remember{mutableStateOf("")}
    var commonTarget by remember{mutableStateOf(access.currentDirectory)}
    // A review belongs to these exact paths and this exact storage. Do not
    // invalidate it with a later asynchronous effect after preview succeeds.
    var proposal by remember(access.workspaceId,access.storage,requests){mutableStateOf<ExplorerCopyPlan?>(null)}
    var journal by remember(access.workspaceId){mutableStateOf<ExplorerCopyJournal?>(null)}
    var observed by remember(access.workspaceId){mutableStateOf(emptyList<ExplorerCopyObserved>())}
    var loaded by remember(access.workspaceId){mutableStateOf(false)}
    var failed by remember(access.workspaceId){mutableStateOf("")}
    var confirmation by remember(access.workspaceId){mutableStateOf<CopyReviewConfirmation?>(null)}
    val privateWorkspace=access.storage is FileManagementSystem
    val canRun=privateWorkspace&&job==null&&loaded&&failed.isBlank()&&access.canMutate()
    LaunchedEffect(access.records){
        if(!privateWorkspace)return@LaunchedEffect
        try{
            val current=withContext(Dispatchers.IO){readExplorerCopyJournal(access.records)}
            journal=current
            observed=if(current==null)emptyList()else withContext(Dispatchers.IO){inspectExplorerCopy(access.storage,current)}
            loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(error:Exception){failed="Recovery could not be read: "+safeExplorerLabel(error.message.orEmpty(),160);loaded=false}
    }
    fun guard(paths:List<String>){ProjectAiRuleMemory(context,access.workspaceId).read().checkMutation(paths)}
    fun requestReview(action:CopyReviewAction){
        if(!canRun||!latest.canMutate())return
        if(action==CopyReviewAction.START&&proposal==null||action!=CopyReviewAction.START&&journal==null)return
        if(action==CopyReviewAction.START&&proposal?.items?.associate{it.source to it.destination}!=latestRequests)return
        focus.clearFocus(force=true)
        keyboard?.hide()
        confirmation=CopyReviewConfirmation(action,proposal,journal)
    }
    fun executeCopy(review:CopyReviewConfirmation){
        if(!canRun||!latest.canMutate()||confirmation!=review)return
        val action=review.action
        val before=review.receipt
        val plan=review.plan
        if(action==CopyReviewAction.START&&plan?.items?.associate{it.source to it.destination}!=latestRequests){
            confirmation=null;onStatus("Copy paths changed; prepare a fresh exact review.");return
        }
        confirmation=null
        lateinit var running:Job
        running=scope.launch(start=CoroutineStart.LAZY){
            var lease:AutoCloseable?=null
            try{
                lease=acquireExplorerMutationLease(latest)
                check(latest.canMutate()){"Workspace became busy or Plan mode is active; review again."}
                val result=runInterruptible(Dispatchers.IO){
                    when(action){
                        CopyReviewAction.START->{
                            val reviewed=requireNotNull(plan){"Prepare an exact plan first."}
                            guard(reviewed.items.flatMap{listOf(it.source,it.destination)})
                            val initial=beginExplorerCopy(access.records,reviewed)
                            resumeExplorerCopy(access.storage,access.records,initial,::guard)
                            "All destination copies verified; source files unchanged. Recovery receipt retained for rollback."
                        }
                        CopyReviewAction.RESUME->{
                            resumeExplorerCopy(access.storage,access.records,requireNotNull(before),::guard)
                            "Reviewed pending copies resumed and verified."
                        }
                        CopyReviewAction.ROLLBACK->{
                            rollbackExplorerCopy(access.storage,access.records,requireNotNull(before),::guard)
                            "Recorded unchanged copies rolled back to Trash. Original sources unchanged."
                        }
                        CopyReviewAction.FORGET->{
                            forgetExplorerCopy(access.storage,access.records,requireNotNull(before))
                            "Recovery receipt cleared; all destination and source files kept."
                        }
                    }
                }
                onStatus(result);proposal=null
                if(action==CopyReviewAction.START)setRequests(emptyMap())
            }catch(cancel:CancellationException){onStatus("Stopped. Inspect the retained exact recovery receipt; no automatic rollback.");throw cancel}
            catch(error:Exception){onStatus(safeExplorerLabel(error.message.orEmpty(),250).ifBlank{"Copy operation stopped; inspect recovery."})}
            finally{
                withContext(NonCancellable){
                    try{
                        if(lease!=null)try{
                        val after=withContext(Dispatchers.IO){readExplorerCopyJournal(access.records)}
                        journal=after;loaded=true;failed=""
                        observed=if(after==null)emptyList()else withContext(Dispatchers.IO){inspectExplorerCopy(access.storage,after)}
                        // Only report recorded outcomes; ambiguous existing destinations are
                        // visible on the next Explorer refresh, never claimed as successful.
                        val old=before?.takeIf{after?.plan?.id==it.plan.id}
                        val created=after?.plan?.items?.mapIndexedNotNull{i,item->
                            if(after.phases[i]==ExplorerCopyPhase.PUBLISHED&&old?.phases?.getOrNull(i)!=ExplorerCopyPhase.PUBLISHED)item.destination else null
                        }.orEmpty()
                        val trashed=after?.plan?.items?.mapIndexedNotNull{i,item->
                            if(after.phases[i]==ExplorerCopyPhase.TRASHED&&old?.phases?.getOrNull(i)!=ExplorerCopyPhase.TRASHED)item.destination else null
                        }.orEmpty()
                        // A move-to-Trash can complete before receipt persistence. Remove
                        // stale editor references to actually absent outputs even then, but
                        // leave the ambiguous journal and never claim it was our move.
                        val absentAfterRollback=if(action==CopyReviewAction.ROLLBACK&&old!=null)
                            observed.mapIndexedNotNull{i,row->row.item.destination.takeIf{
                                old.phases.getOrNull(i)==ExplorerCopyPhase.PUBLISHED&&row.destination=="Absent"
                            }} else emptyList()
                        access.onCopiesChanged(created,(trashed+absentAfterRollback).distinct())
                    }catch(error:Exception){loaded=false;failed="Copy recovery could not be refreshed. Existing files and records preserved.";access.onCopiesChanged(emptyList(),emptyList())}
                    }finally{
                        try{lease?.close()}finally{setJob(null)}
                    }
                }
            }
        }
        setJob(running);running.start()
    }
    // The navigator itself is a full-screen Dialog. A second dialog above an
    // active text-field/IME can lose focus or hide its actions on newer Android.
    // Show the exact confirmation in the same window, with a fixed footer.
    confirmation?.let{review->
        val text=when(review.action){
            CopyReviewAction.START->"Create only the reviewed absent destination files with exact source bytes and hashes. The sources remain untouched. A recoverable receipt is saved first."
            CopyReviewAction.RESUME->"Resume only recorded waiting items whose source and absent destination still match. Ambiguous or changed files remain untouched."
            CopyReviewAction.ROLLBACK->"Move only recorded, unchanged verified published copies to this workspace's Trash. Sources are not moved. Ambiguous/changed destinations and unexpected stage data are preserved."
            CopyReviewAction.FORGET->"Keep all source and destination files. Remove only exact verified staging copies and clear the copy receipt. No published file is deleted."
        }
        val exact=if(review.action==CopyReviewAction.START)review.plan else review.receipt?.plan
        Column(modifier.testTag("explorer-copy-confirmation"),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())){
                NavigatorCard("Review local copy transaction",text){
                    exact?.let{plan->
                        BlueprintLabel("${plan.items.size} FILES · ${plan.items.sumOf{it.bytes}} BYTES")
                        plan.items.forEachIndexed{index,item->
                            Column(Modifier.fillMaxWidth().glass(radius=6).padding(7.dp)){
                                SelectionContainer{Text(item.source+"\n→ "+item.destination+"\nSHA-256 "+item.digest,style=MaterialTheme.typography.bodySmall)}
                                review.receipt?.phases?.getOrNull(index)?.let{Note("Recorded phase · "+it.name)}
                            }
                        }
                    }
                    if(!canRun)Note("Workspace is busy or Plan mode is active. Finish current work before confirming.")
                }
            }
            Button({executeCopy(review)},enabled=canRun&&exact!=null,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("explorer-copy-confirm")){
                Text("Confirm reviewed action")
            }
            OutlinedButton({confirmation=null},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("explorer-copy-cancel")){Text("Cancel review")}
        }
        return
    }
    // Exact preview is a dedicated, read-only review surface. Keeping the
    // draft fields underneath it made the primary action depend on scrolling
    // and transient IME insets (especially on Android 8). Keep the footer in
    // the navigator's weighted, keyboard-aware viewport, like confirmation.
    val reviewed=proposal
    if(privateWorkspace&&journal==null&&reviewed!=null){
        Column(modifier.testTag("explorer-copy-preview-ready"),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())){
                NavigatorCard("Exact copy preview","No files changed. Check each source, new destination and digest before the separate confirmation."){
                    BlueprintLabel("EXACT COPY REVIEW")
                    Text("${reviewed.items.size} files · ${reviewed.items.sumOf{it.bytes}} bytes",
                        style=MaterialTheme.typography.titleMedium)
                    reviewed.items.forEach{item->
                        Column(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp)){
                            SelectionContainer{Text(item.source+"\n→ "+item.destination+"\nSHA-256 "+item.digest,style=MaterialTheme.typography.bodySmall)}
                        }
                    }
                    if(!access.canMutate())Note("Workspace is busy or Plan mode is active. Finish current work before reviewing.")
                    if(job!=null){
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton({job.cancel()}){Text("Stop after current safe operation")}
                    }
                }
            }
            Button({requestReview(CopyReviewAction.START)},enabled=canRun,
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("explorer-copy-apply")){
                Text("Review and create new copies")
            }
            OutlinedButton({proposal=null;onStatus("Copy draft retained. Edit paths and prepare a fresh preview.")},
                enabled=job==null,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("explorer-copy-edit-paths")){
                Text("Edit copy paths")
            }
        }
        return
    }
    Column(modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(!privateWorkspace){
            Note("Exact no-overwrite copy recovery requires an app-managed private file-backed workspace. External document trees keep their existing ordinary file operations.")
            return@Column
        }
        NavigatorCard("Verified copy planner","Up to twelve existing regular files, 4 MiB per file / 16 MiB total. No overwrite, no source deletion, no automatic external sync. Folder trees use existing bulk tools."){
            if(!loaded&&failed.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
            if(failed.isNotBlank())Note(failed)
            if(!access.canMutate())Note("Save drafts and finish active work or Plan mode before mutating files.")
            if(job!=null){
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({job.cancel()}){Text("Stop after current safe operation")}
            }
            if(journal==null){
                OutlinedTextField(manualSource,{manualSource=it.take(400)},label={Text("Exact source file path")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-source"))
                OutlinedButton({
                    if(explorerSafePath(manualSource)&&requests.size<12){
                        val name=manualSource.substringAfterLast('/')
                        val dest=if(access.currentDirectory.isEmpty())"copy-"+name else access.currentDirectory+"/copy-"+name
                        setRequests(requests+(manualSource to dest));manualSource="";proposal=null
                        focus.clearFocus(force=true);keyboard?.hide()
                    }
                },enabled=job==null&&explorerSafePath(manualSource)&&manualSource !in requests&&requests.size<12,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-add")){Text("Add selected regular file")}
                if(requests.isNotEmpty()){
                    OutlinedTextField(commonTarget,{commonTarget=it.take(400)},label={Text("Existing destination folder · blank is root")},enabled=job==null,singleLine=true,modifier=Modifier.fillMaxWidth())
                    TextButton({
                        val normalized=commonTarget.trim()
                        setRequests(requests.keys.associateWith{source->if(normalized.isEmpty())source.substringAfterLast('/')else normalized+"/"+source.substringAfterLast('/')})
                    },enabled=job==null&&(commonTarget.isBlank()||explorerSafePath(commonTarget))){Text("Use this folder for all names")}
                }
                requests.forEach{(source,target)->key(source){
                    Column(Modifier.fillMaxWidth().glass(radius=8).padding(8.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(source,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                            IconButton({setRequests(requests-source)},enabled=job==null){Icon(Icons.Outlined.Close,"Remove copy request")}
                        }
                        OutlinedTextField(target,{setRequests(requests+(source to it.take(400)))},label={Text("New exact destination path")},enabled=job==null,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-destination-"+source))
                    }
                }}
                Button({
                    focus.clearFocus(force=true)
                    keyboard?.hide()
                    val requested=LinkedHashMap(requests)
                    val requestedStorage=access.storage
                    val requestedWorkspace=access.workspaceId
                    lateinit var preview:Job
                    preview=scope.launch(start=CoroutineStart.LAZY){
                        try{
                            proposal=null
                            val reviewed=runInterruptible(Dispatchers.IO){
                                prepareExplorerCopies(requestedStorage,requested.map{(source,dest)->ExplorerCopyRequest(source,dest)},::guard)
                            }
                            if(latest.storage!==requestedStorage||latest.workspaceId!=requestedWorkspace||latestRequests!=requested){
                                onStatus("Copy paths changed; prepare a fresh exact review.")
                            }else{
                                proposal=reviewed;onStatus("Exact source digest and absent destinations reviewed; no files changed.")
                            }
                        }catch(cancel:CancellationException){throw cancel}catch(error:Exception){onStatus(safeExplorerLabel(error.message.orEmpty(),220).ifBlank{"Copy preview unavailable."})}
                        finally{setJob(null)}
                    }
                    setJob(preview);preview.start()
                },enabled=canRun&&requests.isNotEmpty(),modifier=Modifier.fillMaxWidth().testTag("explorer-copy-preview")){Text("Preview exact bytes and destinations")}
            }
        }
        journal?.let{record->
            NavigatorCard("Copy transaction receipt","Encrypted exact plan. Nothing resumes, rolls back or overwrites silently."){
                Text("${record.phases.count{it==ExplorerCopyPhase.PUBLISHED}} published · ${record.phases.count{it==ExplorerCopyPhase.WAITING}} waiting · ${record.phases.count{it==ExplorerCopyPhase.TRASHED}} in Trash",style=MaterialTheme.typography.titleMedium)
                observed.forEach{row->
                    Column(Modifier.fillMaxWidth().glass(radius=6).padding(6.dp)){
                        Text(row.item.destination,style=MaterialTheme.typography.bodyMedium)
                        Note(row.phase.name+" · "+row.destination+" · "+row.staging)
                    }
                }
                if(record.phases.any{it==ExplorerCopyPhase.WAITING}&&record.phases.all{it==ExplorerCopyPhase.WAITING||it==ExplorerCopyPhase.PUBLISHED})
                    Button({requestReview(CopyReviewAction.RESUME)},enabled=canRun,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-resume")){Text("Review and resume pending copies")}
                if(record.phases.any{it==ExplorerCopyPhase.PUBLISHED||it==ExplorerCopyPhase.WAITING})
                    OutlinedButton({requestReview(CopyReviewAction.ROLLBACK)},enabled=canRun,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-rollback")){Text("Review rollback to Trash")}
                OutlinedButton({requestReview(CopyReviewAction.FORGET)},enabled=canRun,modifier=Modifier.fillMaxWidth().testTag("explorer-copy-forget")){Text("Keep files & clear receipt")}
                Note("An existing but unrecorded destination is ambiguous. Recovery preserves it. Changed outputs or unexpected stage contents are never silently deleted.")
            }
        }
    }

}
