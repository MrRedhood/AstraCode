package com.astracode.ui.screens

import com.astracode.app.DesignScreen
import com.astracode.app.ScreenDesign
import com.astracode.app.ExplorerNavigatorAccess
import com.astracode.app.ExplorerHistoryBar
import com.astracode.app.ExplorerNavigatorDialog
import com.astracode.app.ExplorerGitBadge
import com.astracode.app.ExplorerGitBadgeView
import com.astracode.app.rememberExplorerGitSnapshot
import com.astracode.app.readExplorerFavorites
import com.astracode.app.ExplorerGitSnapshot
import com.astracode.app.ExplorerDirectoryStatus
import com.astracode.app.BlueprintActivityStrip
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.*
import com.astracode.ui.theme.*
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.astracode.ui.models.AtelierFileItem

internal enum class FileOrder(val label: String) {
    DEFAULT("Folder order"), NAME("Name"), UPDATED("Recently changed"), SIZE("Largest files"), TYPE("Type")
}

internal fun folderView(items: List<AtelierFileItem>, search: String, order: FileOrder): List<AtelierFileItem> {
    val term = search.trim()
    val hits = if (term.isEmpty()) items else items.filter { it.name.contains(term, ignoreCase = true) }
    val name = compareBy<AtelierFileItem> { it.name.lowercase() }.thenBy { it.path }
    return when (order) {
        FileOrder.DEFAULT -> hits
        FileOrder.NAME -> hits.sortedWith(compareByDescending<AtelierFileItem> { it.isDirectory }.then(name))
        FileOrder.UPDATED -> hits.sortedWith(compareByDescending<AtelierFileItem> { it.modifiedAtMillis }.then(name))
        FileOrder.SIZE -> hits.sortedWith(compareBy<AtelierFileItem> { it.isDirectory }.thenByDescending { it.sizeBytes }.then(name))
        FileOrder.TYPE -> hits.sortedWith(compareBy<AtelierFileItem> { !it.isDirectory }.thenBy { it.kind }.then(name))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FilesScreen(
    navigate: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    rootName: String,
    currentDirectory: String,
    storageLabel: String,
    items: List<AtelierFileItem>,
    expanded: Set<String>,
    setExpanded: (Set<String>) -> Unit,
    revision: Pair<String,Int>,
    loadBranch: (String) -> List<AtelierFileItem>,
    selectedPaths: Set<String>,
    selectionMode: Boolean,
    savedWorkspaceCount: Int,
    onAddWorkspace: () -> Unit,
    onManageWorkspaces: () -> Unit,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onOpenStandaloneFile: () -> Unit,
    onManageSavedDocuments: () -> Unit,
    onOpenSafetyTools: () -> Unit,
    onSelectionModeChanged: (Boolean) -> Unit,
    onToggleSelection: (String, Boolean) -> Unit,
    onBulkAction: (String) -> Unit,
    onOpenEntry: (String) -> Unit,
    onInspectEntry: (String) -> Unit,
    onLongPressEntry: (String) -> Unit,
    onGoUp: () -> Unit,
    design: ScreenDesign = ScreenDesign(DesignScreen.Explorer),
    defaultOrder: FileOrder = FileOrder.DEFAULT,
    showDotfiles: Boolean = true,
    onOpenAdvancedFiles: (() -> Unit)? = null,
    navigator: ExplorerNavigatorAccess? = null,
    onNavigateFolder: ((String)->Unit)? = null,
    historyNavigationEnabled: Boolean = true,
    listingStatus: ExplorerDirectoryStatus = ExplorerDirectoryStatus.READY,
    listingStillCurrent: ()->Boolean = {true},
    onRetryListing: ()->Unit = {},
) {
    // Defend the UI too: a pending/failed read must never render the previous
    // directory's rows as though they belong to the current breadcrumb.
    val currentItems=if(listingStatus==ExplorerDirectoryStatus.READY)items else emptyList()
    var order by remember(revision.first, defaultOrder) { mutableStateOf(defaultOrder) }
    var orderMenu by remember { mutableStateOf(false) }
    var searching by remember(currentDirectory, rootName) { mutableStateOf(false) }
    var filter by remember(currentDirectory, rootName) { mutableStateOf("") }
    var showNavigator by remember(revision.first){mutableStateOf(false)}
    var gitRefresh by remember(revision.first){mutableIntStateOf(0)}
    var pinsRefresh by remember(revision.first){mutableIntStateOf(0)}
    var gitChangedOnly by remember(revision.first){mutableStateOf(false)}
    var favoritePaths by remember(revision.first){mutableStateOf(emptySet<String>())}
    var revealTarget by remember(revision.first){mutableStateOf<String?>(null)}
    val fileListState=rememberLazyListState()
    val git=rememberExplorerGitSnapshot(navigator?.storage,revision to gitRefresh)
    LaunchedEffect(navigator?.records,pinsRefresh){
        val records=navigator?.records
        favoritePaths=if(records==null)emptySet()else try{
            withContext(Dispatchers.IO){readExplorerFavorites(records).map{it.path}.toSet()}
        }catch(e:CancellationException){throw e}catch(_:Exception){emptySet()}
    }
    LaunchedEffect(revealTarget){val path=revealTarget?:return@LaunchedEffect;delay(5000);if(revealTarget==path)revealTarget=null}
    val changedOnly=gitChangedOnly&&!selectionMode&&git.branch!=null
    val visible = remember(currentItems,filter,order,showDotfiles,revealTarget,git,changedOnly) {
        val shown=currentItems.filter{(showDotfiles||!it.name.startsWith('.')||it.path==revealTarget)&&
            (!changedOnly||git.badge(it.path,it.isDirectory)!=null)}
        folderView(shown,filter,order)
    }
    var folders by remember(revision,currentDirectory,showDotfiles) { mutableStateOf(emptyMap<String,FolderContents>()) }
    val branchFolders=remember(folders,git,changedOnly){
        if(!changedOnly)folders else folders.mapValues{(_,row)->row.copy(children=row.children.filter{git.badge(it.path,it.isDirectory)!=null})}
    }
    val open = if (selectionMode || filter.isNotBlank()) emptySet() else expanded
    val rows = remember(visible,open,branchFolders,order) { fileBranches(visible,open,branchFolders,order) }
    LaunchedEffect(rows,revealTarget,currentDirectory){
        val target=revealTarget?:return@LaunchedEffect
        val index=rows.indexOfFirst{it.item.path==target}
        if(index>=0)fileListState.scrollToItem(index)
    }
    rows.filter { it.open && it.item.path !in folders }.forEach { branch ->
        val path = branch.item.path
        key(path) {
            LaunchedEffect(revision,currentDirectory,path,showDotfiles) {
                val result = try {
                    withContext(Dispatchers.IO) { FolderContents(loadBranch(path).filter { showDotfiles || !it.name.startsWith('.') }) }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { FolderContents(emptyList(),failed=true) }
                folders = folders + (path to result)
            }
        }
    }
    var createMenuExpanded by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
      // The wrapped controls can be taller than a short/IME-resized viewport.
      // Limit their own scroll area instead of giving the actual file list
      // zero height. On a regular phone these remain stationary when they fit.
      val minimumFilePane=minOf(144.dp,maxHeight*.36f)
      val headerMax=(maxHeight-minimumFilePane).coerceAtLeast(0.dp)
      val controlsScroll=key(revision.first,currentDirectory){rememberScrollState()}
      Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().heightIn(max=headerMax)
            .verticalScroll(controlsScroll)
            .testTag("workspace-file-controls-scroll")) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=design.spacing.gap.dp)
            .glass(radius=16).padding(horizontal=10.dp,vertical=4.dp)) {
            @Composable fun heading(modifier:Modifier){
                Column(modifier,verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text("Explorer",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                Text(if (currentDirectory.isNotEmpty()) "$rootName / $currentDirectory"
                    else if (savedWorkspaceCount > 0) "$rootName · $savedWorkspaceCount saved" else rootName,
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
            @Composable fun workspaceActions(){
            IconButton(onClick = onAddWorkspace, modifier = Modifier.testTag("add-workspace-button")) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = "Add workspace folder", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = onManageWorkspaces, modifier = Modifier.testTag("manage-workspaces-button")) {
                Icon(Icons.Outlined.Folder, contentDescription = "Manage workspaces", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(
                    onClick = { createMenuExpanded = true },
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("workspace-create-menu-button"),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Create file or folder", tint = MaterialTheme.colorScheme.onPrimary)
                }
                DropdownMenu(
                    expanded = createMenuExpanded,
                    onDismissRequest = { createMenuExpanded = false },
                ) {
                    design.visibleOrder.forEach { id ->
                        DropdownMenuItem(
                            text = { Text(design.label(id)) },
                            onClick = {
                                createMenuExpanded = false
                                when (id) {
                                    "new_file" -> onNewFile()
                                    "new_folder" -> onNewFolder()
                                    "open_file" -> onOpenStandaloneFile()
                                    "saved" -> onManageSavedDocuments()
                                    "project_terminal" -> navigate(Destination.TERMINAL)
                                    "project_chat" -> navigate(Destination.CHAT)
                                    "workspace_tree" -> navigate(Destination.TREE)
                                    "project_build" -> navigate(Destination.BUILD)
                                    else -> Unit
                                }
                            },
                            modifier = Modifier.testTag(when (id) {
                                "new_file" -> "new-file-button"
                                "new_folder" -> "new-folder-button"
                                else -> "explorer-shortcut-" + id
                            }),
                        )
                    }
                    if(onOpenAdvancedFiles!=null)DropdownMenuItem(text={Text("Dual-pane file manager")},onClick={createMenuExpanded=false;onOpenAdvancedFiles()},modifier=Modifier.testTag("workspace-dual-pane-files"))
                }
            }
            }
            // Reserve enough width for a readable heading when three fixed
            // workspace buttons are competing with system-scaled text.
            val compact=maxWidth<(144+120*LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
            if(compact)Column(Modifier.fillMaxWidth()){
                heading(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){workspaceActions()}
            }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                heading(Modifier.weight(1f))
                workspaceActions()
            }
        }

        // Keep common file actions in one compact launch deck rather than
        // separate full-width rows. Real measured width and font scale decide
        // when to wrap; actions remain labeled buttons, not hidden overflow.
        val shortcuts=buildList{
            add(ExplorerShortcut("Open file","open-standalone-file-button",Icons.Outlined.Description,onOpenStandaloneFile))
            add(ExplorerShortcut("Saved","manage-saved-documents-button",Icons.Outlined.Archive,onManageSavedDocuments))
            add(ExplorerShortcut("Tools","workspace-safety-tools",Icons.Outlined.Settings,onOpenSafetyTools))
            if(navigator!=null){
                add(ExplorerShortcut("Navigator","workspace-navigator",Icons.Outlined.TrackChanges,{showNavigator=true},enabled=!selectionMode))
                if(git.branch!=null)add(ExplorerShortcut(
                    if(git.bounded)"Git Δ ${git.paths.size}+"else"Git Δ ${git.paths.size}",
                    "workspace-git-changes-only",Icons.Outlined.AccountTree,{gitChangedOnly=!gitChangedOnly},
                    enabled=!selectionMode,selected=gitChangedOnly,
                    description=if(gitChangedOnly)"Only Git-changed paths"else"All paths"
                ))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=8.dp).glass(radius=14).padding(4.dp)
            .testTag("workspace-file-actions")) {
            val fontScale=LocalDensity.current.fontScale.coerceAtLeast(1f)
            val comfortableWidth=(72*fontScale).dp
            val columns=when{
                maxWidth>=comfortableWidth*shortcuts.size->shortcuts.size
                maxWidth>=comfortableWidth*3->3
                else->2
            }
            Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                shortcuts.chunked(columns).forEach{group->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
                        group.forEach{action->ExplorerShortcutButton(action,Modifier.weight(1f))}
                    }
                }
            }
        }

        // Measure this actual card, not the screen width. When icons and
        // large labels no longer fit in one Row, let them wrap instead of
        // measuring the Up/Select/Cancel actions to a clipped zero width.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp)
            .glass(radius=14).padding(horizontal=10.dp).testTag("workspace-folder-controls")) {
            val fontScale=LocalDensity.current.fontScale.coerceAtLeast(1f)
            val iconCount=if(!selectionMode&&currentItems.isNotEmpty()) (2+if(open.isNotEmpty())1 else 0) else 0
            val textWidth=(96f+(if(currentDirectory.isNotBlank())76f else 0f)+
                (if(selectionMode)88f else 80f))*fontScale
            val compact=maxWidth<(50f*iconCount+textWidth).dp
            @Composable fun count(modifier:Modifier=Modifier){
                Box(modifier,contentAlignment=Alignment.CenterStart) {
                    Text(
                        when(listingStatus){
                            ExplorerDirectoryStatus.LOADING->"LOADING"
                            ExplorerDirectoryStatus.FAILED->"UNAVAILABLE"
                            ExplorerDirectoryStatus.READY->visible.size.toString()+if(visible.size==1)" ITEM" else " ITEMS"
                        },
                        color = MaterialTheme.colorScheme.secondary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight=FontWeight.SemiBold,
                    )
                }
            }
            @Composable fun actions(){
                if (!selectionMode && currentItems.isNotEmpty()) {
                    if (open.isNotEmpty()) IconButton({ setExpanded(emptySet()) },Modifier.size(50.dp)) {
                        Icon(Icons.Filled.UnfoldLess, "Collapse all folders")
                    }
                    IconButton({
                        searching = !searching
                        if (!searching) filter = ""
                    },Modifier.size(50.dp)) { Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search,
                        if (searching) "Close filter" else "Filter this folder") }
                    Box {
                        IconButton({ orderMenu = true },Modifier.size(50.dp)) { Icon(Icons.Outlined.Sort, "Sort files") }
                        DropdownMenu(orderMenu, { orderMenu = false }) {
                            FileOrder.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = { order = option; orderMenu = false },
                                    trailingIcon = { if (order == option) Icon(Icons.Outlined.Check, "Selected") })
                            }
                        }
                    }
                }
                if (currentDirectory.isNotBlank()) {
                    TextButton(onClick = onGoUp, enabled = !selectionMode,
                        modifier = Modifier.heightIn(min=50.dp).testTag("workspace-go-up")) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Up")
                    }
                }
                TextButton(
                    onClick = { if(selectionMode||listingStillCurrent())onSelectionModeChanged(!selectionMode) },
                    enabled=selectionMode||listingStatus==ExplorerDirectoryStatus.READY,
                    modifier = Modifier.heightIn(min=50.dp).testTag("workspace-toggle-selection"),
                ) { Text(if (selectionMode) "Cancel" else "Select") }
            }
            if(compact){
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp),
                    verticalArrangement=Arrangement.spacedBy(2.dp)){
                    count(Modifier.heightIn(min=50.dp))
                    actions()
                }
            }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                count(Modifier.weight(1f))
                actions()
            }
        }

        if(navigator!=null&&onNavigateFolder!=null){
            // Folder validation may suspend. A switched workspace must dispose the
            // old history coroutine/dialog before the new root can receive callbacks.
            key(navigator.workspaceId,navigator.storage){
                ExplorerHistoryBar(navigator,currentDirectory,!selectionMode&&historyNavigationEnabled,onNavigateFolder)
            }
        }
        if (searching && !selectionMode) {
            OutlinedTextField(filter, { filter = it.take(250) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("folder-filter"),
                placeholder = { Text("Filter names in this folder") })
        }
        if (selectionMode&&listingStatus==ExplorerDirectoryStatus.READY) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                // Keep every action visible on a narrow pane. At larger text
                // scales two equal columns also avoid starving the file list
                // vertically with four separate full-width buttons.
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("workspace-bulk-actions")) {
                    val compact=maxWidth<(310*LocalDensity.current.fontScale.coerceAtLeast(1f)).dp&&maxWidth>=104.dp
                    @Composable fun selectionCount(){
                        Text(
                            selectedPaths.size.toString() + " selected",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("workspace-selection-count"),
                        )
                    }
                    @Composable fun bulkButton(id:String,label:String,shortLabel:String=label,
                        modifier:Modifier=Modifier,compactLabel:Boolean=false){
                        TextButton(onClick={if(listingStillCurrent())onBulkAction(id)},
                            enabled=selectedPaths.isNotEmpty(),
                            modifier=modifier.heightIn(min=50.dp).testTag("workspace-bulk-"+id)
                                .then(if(compactLabel&&shortLabel!=label)Modifier.semantics{
                                    contentDescription=label
                                }else Modifier),
                            contentPadding=if(compactLabel)PaddingValues(horizontal=4.dp,vertical=6.dp)
                                else PaddingValues(horizontal=12.dp,vertical=8.dp)){
                            Text(if(compactLabel)shortLabel else label,
                                color=if(id=="delete")MaterialTheme.colorScheme.error else Color.Unspecified)
                        }
                    }
                    if(compact)Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                        selectionCount()
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            bulkButton("zip","Create ZIP","ZIP",Modifier.weight(1f),true)
                            bulkButton("copy","Copy","Copy",Modifier.weight(1f),true)
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            bulkButton("move","Move","Move",Modifier.weight(1f),true)
                            bulkButton("delete","Move to Trash","Trash",Modifier.weight(1f),true)
                        }
                    }else FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp),
                        verticalArrangement=Arrangement.spacedBy(2.dp)){
                        selectionCount()
                        bulkButton("zip","Create ZIP")
                        bulkButton("copy","Copy")
                        bulkButton("move","Move")
                        bulkButton("delete","Move to Trash")
                    }
                }
            }
        }

        }
        Divider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp,vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            WorkspaceRail(false,navigate)
            Column(Modifier.fillMaxHeight().weight(1f).glass()) {
        if(listingStatus==ExplorerDirectoryStatus.LOADING){
            Box(Modifier.fillMaxWidth().weight(1f).padding(12.dp),contentAlignment=Alignment.Center){
                BlueprintActivityStrip(true,"Loading folder…",tag="workspace-folder-loading")
            }
        }else if(listingStatus==ExplorerDirectoryStatus.FAILED){
            Box(Modifier.fillMaxWidth().weight(1f).padding(12.dp),contentAlignment=Alignment.Center){
                Column(Modifier.testTag("workspace-folder-error"),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Icon(Icons.Outlined.Info,null,tint=MaterialTheme.colorScheme.error,modifier=Modifier.size(30.dp))
                    Text("Could not load folder",style=MaterialTheme.typography.titleMedium)
                    Text("Check storage access, then retry.",style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onRetryListing,Modifier.heightIn(min=48.dp).testTag("workspace-folder-retry")){Text("Retry")}
                }
            }
        }else if (currentItems.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(12.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(38.dp))
                    Text("A clean workspace.", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Add a file or open a project folder.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = { if(listingStillCurrent())onNewFile() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                        modifier = Modifier.testTag("empty-workspace-create-file"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Create your first file")
                    }
                }
            }
        } else if (visible.isEmpty()) {
            TextButton(onClick = { filter = "";gitChangedOnly=false }, modifier = Modifier.fillMaxWidth()) { Text(if(changedOnly)"No present changed paths · Clear filter"else"No matches · Clear filter") }
        } else {
            // Measure the list pane, not the device width (the workspace rail and
            // outer margins consume space). Use this same width for all rows.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val rowWidth=(maxWidth-8.dp).coerceAtLeast(0.dp)
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("workspace-file-list"),
                    state=fileListState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp,vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(rows, key = { it.item.path }) { branch ->
                        val item = branch.item
                        val folder = folders[item.path]
                        var count by remember(revision,item.path) { mutableStateOf<Int?>(null) }
                        if (branch.depth>0 && item.isDirectory && count==null && folder==null) {
                            LaunchedEffect(revision,item.path) {
                                count = try { withContext(Dispatchers.IO) { loadBranch(item.path).size } }
                                catch(e:CancellationException) { throw e }
                                catch(_:Exception) { null }
                            }
                        }
                        val tree = !selectionMode && filter.isBlank()
                        val toggle = {
                            if (branch.open) setExpanded(expanded - item.path)
                            else {
                                folders = folders - item.path
                                setExpanded(expanded + item.path)
                            }
                        }
                        AtelierFileRow(
                            item = item.copy(childCount = folder?.children?.size?.takeUnless { folder.failed } ?: count ?: item.childCount),
                            branch = branch,
                            availableWidth = rowWidth,
                            tree = tree,
                            enter = { if(listingStillCurrent())onOpenEntry(item.path) },
                            selected = item.path in selectedPaths,
                            selectionMode = selectionMode,
                            onClick = {
                                if(listingStillCurrent()){
                                    if (selectionMode) onToggleSelection(item.path, item.path !in selectedPaths)
                                    else if (item.isDirectory && tree) toggle() else onOpenEntry(item.path)
                                }
                            },
                            onToggleSelection = { checked -> if(listingStillCurrent())onToggleSelection(item.path, checked) },
                            onInspect = { if(listingStillCurrent())onInspectEntry(item.path) },
                            onLongPress = if (selectionMode) null else { { if(listingStillCurrent())onLongPressEntry(item.path) } },
                            gitBadge=git.badge(item.path,item.isDirectory),
                            favorite=item.path in favoritePaths,
                            revealed=item.path==revealTarget,
                        )
                        if (branch.open && branchFolders[item.path]?.children.isNullOrEmpty()) {
                            val note = when {
                                folder == null -> "Loading…"
                                folder.failed -> "Unable to read · Retry"
                                changedOnly -> "No present changed paths. See Navigator for missing Git files."
                                else -> "Empty folder"
                            }
                            Text(note,Modifier.padding(start=(30+branch.depth.coerceAtMost(6)*explorerIndentStep(rowWidth,LocalDensity.current.fontScale)).dp)
                                .clickable(enabled=folder?.failed==true) { folders = folders - item.path }
                                .padding(10.dp),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
            Row(Modifier.fillMaxWidth().padding(horizontal=7.dp,vertical=5.dp).glass(radius=10).padding(horizontal=8.dp,vertical=7.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Folder,null,Modifier.size(15.dp),tint=MaterialTheme.colorScheme.secondary)
                Text(storageLabel,Modifier.weight(1f),style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
            }
        }
      }
    }
    if(showNavigator&&navigator!=null)ExplorerNavigatorDialog(
        access=navigator,git=git,includeDotfiles=showDotfiles,onRefreshGit={gitRefresh++},
        onOpen={path->showNavigator=false;onOpenEntry(path)},
        onReveal={path->showNavigator=false;filter="";searching=false;gitChangedOnly=false;revealTarget=path;navigator.onReveal(path)},
        onFavoritesChanged={pinsRefresh++},onDismiss={showNavigator=false}
    )
}

private data class ExplorerShortcut(
    val label:String,val tag:String,val icon:ImageVector,val onClick:()->Unit,
    val enabled:Boolean=true,val selected:Boolean?=null,val description:String?=null
)

@Composable
private fun ExplorerShortcutButton(action:ExplorerShortcut,modifier:Modifier) {
    val colors=MaterialTheme.colorScheme
    val active=action.selected==true
    val shape=MaterialTheme.shapes.medium
    TextButton(
        onClick=action.onClick,
        modifier=modifier.heightIn(min=56.dp).then(
            if(active)Modifier.background(colors.primaryContainer,shape)else Modifier
        ).semantics{
            action.selected?.let{selected=it}
            action.description?.let{stateDescription=it}
        }.testTag(action.tag),
        enabled=action.enabled,shape=shape,
        colors=ButtonDefaults.textButtonColors(contentColor=if(active)colors.onPrimaryContainer else colors.onSurfaceVariant),
        contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=3.dp,vertical=5.dp)
    ){
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
            Icon(action.icon,null,Modifier.size(21.dp))
            Text(AnnotatedString(action.label),Modifier.testTag("${action.tag}-label"),
                style=MaterialTheme.typography.labelMedium,textAlign=TextAlign.Center,softWrap=true)
        }
    }
}

private fun explorerIndentStep(width:Dp,fontScale:Float)=when{width<220.dp->4;width<360.dp||fontScale>1.3f->6;else->10}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AtelierFileRow(
    item: AtelierFileItem,
    branch: Branch,
    availableWidth: Dp,
    tree: Boolean,
    enter: () -> Unit,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onToggleSelection: (Boolean) -> Unit,
    onInspect: () -> Unit,
    onLongPress: (() -> Unit)?,
    gitBadge: ExplorerGitBadge? = null,
    favorite:Boolean=false,
    revealed:Boolean=false,
) {
    // Keep the gesture attached while autosave refreshes the size and timestamp.
    val click = rememberUpdatedState(onClick)
    val longPress = rememberUpdatedState(onLongPress)
    val gestures = remember(item.path) {
        Modifier.combinedClickable(
            onClick = { click.value() },
            onLongClickLabel = "File actions",
            onLongClick = { longPress.value?.invoke() },
        )
    }
    val isSelected=selected
    val depth = branch.depth.coerceAtMost(6)
    val fontScale=LocalDensity.current.fontScale
    val indentStep=explorerIndentStep(availableWidth,fontScale)
    // Reserve a useful filename column after the actual indentation, icon,
    // chevron/checkbox and actions. Deep rows on narrow panes and large text
    // receive a second action line rather than losing the filename.
    val leading=6+indentStep*depth+2+34+9+(if(tree)22 else if(selectionMode)52 else 0)
    val actionSpace=(if(tree&&item.isDirectory)52 else 0)+(if(selectionMode&&selected)20 else 52)
    val badgeSpace=(if(favorite)20 else 0)+(gitBadge?.let{14+it.compact.length*8*fontScale}?:0f)
    val stacked=availableWidth<(leading+actionSpace+badgeSpace+96*fontScale.coerceAtLeast(1f)).dp
    val colors=MaterialTheme.colorScheme
    val treeGuide=colors.outlineVariant
    val rowBackground=when {
        selected -> colors.primaryContainer
        revealed -> colors.secondaryContainer
        branch.open -> lerp(colors.surfaceContainerHigh,colors.primary,.06f)
        else -> colors.surfaceContainerLow
    }
    val rowEdge=when {
        selected -> colors.primary
        revealed -> colors.secondary
        branch.open -> lerp(colors.outlineVariant,colors.primary,.35f)
        else -> lerp(colors.outlineVariant,colors.surfaceContainerLow,.55f)
    }
    Surface(
        color=rowBackground,
        shape = MaterialTheme.shapes.medium,
        border=BorderStroke(1.dp,rowEdge),
        modifier = Modifier.fillMaxWidth()
            .then(
                if (selectionMode) Modifier
                else gestures,
            )
            .semantics {
                if(selectionMode) this.selected=isSelected
                val states=buildList{
                    if(tree&&item.isDirectory)add(if(branch.open)"Expanded" else "Collapsed")
                    if(revealed)add("Revealed path")
                }
                if(states.isNotEmpty())stateDescription=states.joinToString(" · ")
            }
            .testTag("entry-${item.name}"),
    ) {
        Column(Modifier.fillMaxWidth().drawBehind {
            if(selected || revealed || branch.open) {
                val mark=if(revealed && !selected)colors.secondary else colors.primary
                drawLine(mark,Offset(2.dp.toPx(),8.dp.toPx()),Offset(2.dp.toPx(),(size.height-8.dp.toPx()).coerceAtLeast(8.dp.toPx())),
                    strokeWidth=2.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round)
            }
            repeat(depth) {
                val x = (6+indentStep*it).dp.toPx()
                drawLine(treeGuide.copy(alpha=.8f),Offset(x,0f),Offset(x,size.height),1.dp.toPx())
            }
        }.padding(start=(6+indentStep*depth).dp,end=2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min=48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tree) {
                    if (item.isDirectory) Icon(if (branch.open) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
                        null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                    else Spacer(Modifier.width(18.dp))
                }
                if (selectionMode) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = onToggleSelection,
                        modifier = Modifier.testTag("workspace-select-${item.name}"),
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (selectionMode) Modifier.clickable(onClick = onClick) else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        modifier = Modifier.size(34.dp).clip(MaterialTheme.shapes.small).background(
                            if(selected)lerp(colors.primaryContainer,colors.primary,.15f)
                            else lerp(colors.surfaceContainerHigh,if(item.isDirectory)colors.primary else colors.secondary,.08f),
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        val icon = when {
                            branch.open -> Icons.Outlined.FolderOpen
                            item.isDirectory -> Icons.Filled.Folder
                            item.kind.equals("archive", ignoreCase = true) || item.name.endsWith(".zip", true) -> Icons.Outlined.Archive
                            item.kind in setOf("KT", "KTS", "JAVA", "PY", "SH", "C", "CPP", "H", "RS", "DART", "TS", "TSX", "JS", "JSX", "HTML", "CSS", "XML", "JSON") -> Icons.Outlined.Code
                            item.kind in setOf("JPG", "JPEG", "PNG", "WEBP", "SVG", "GIF") -> Icons.Outlined.Image
                            else -> Icons.Outlined.Description
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = item.kind,
                            tint = when {
                                selected -> colors.onPrimaryContainer
                                item.isDirectory -> colors.primary
                                com.astracode.app.LocalAstraExperience.current.customColors -> colors.secondary
                                else -> entryColor(item.name, false, colors)
                            },
                            modifier = Modifier.size(20.dp).testTag("entry-icon-${item.name}"),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(item.name,Modifier.weight(1f).testTag("entry-name-${item.path}"),color=if(selected)colors.onPrimaryContainer else if(revealed)colors.onSecondaryContainer else colors.onSurface,fontWeight=FontWeight.Medium,maxLines=if(stacked)2 else 1,overflow=TextOverflow.Ellipsis)
                            if(!stacked){
                                if(favorite)Icon(Icons.Outlined.Star,"Pinned favorite",Modifier.size(16.dp).testTag("explorer-favorite-"+item.path),tint=MaterialTheme.colorScheme.secondary)
                                ExplorerGitBadgeView(gitBadge,item.path)
                            }
                        }
                        Text(
                            buildString {
                                if (item.name.startsWith(".") && item.isDirectory) append("Hidden folder · ")
                                else if (item.name.startsWith(".") && !item.isDirectory) append("Hidden file · ")
                                if (item.childCount != null && item.isDirectory) append(item.childCount).append(" items")
                                else if (item.isDirectory) append("Folder") else append(formatSize(item.sizeBytes))
                                if (item.modifiedLabel.isNotBlank()) append(" · ").append(item.modifiedLabel)
                            },
                            color = when {
                                selected -> colors.onPrimaryContainer.copy(alpha=.82f)
                                revealed -> colors.onSecondaryContainer.copy(alpha=.82f)
                                else -> colors.onSurfaceVariant
                            },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if(stacked&&(favorite||gitBadge!=null))Row(Modifier.fillMaxWidth(),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            if(favorite)Icon(Icons.Outlined.Star,"Pinned favorite",Modifier.size(16.dp).testTag("explorer-favorite-"+item.path),tint=MaterialTheme.colorScheme.secondary)
                            ExplorerGitBadgeView(gitBadge,item.path)
                        }
                    }
                    if(!stacked) AtelierEntryActions(item,tree,selected,selectionMode,enter,onInspect)
                }
            }
            if(stacked)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,
                verticalAlignment=Alignment.CenterVertically){
                AtelierEntryActions(item,tree,selected,selectionMode,enter,onInspect)
            }
        }
    }
}

@Composable
private fun AtelierEntryActions(item:AtelierFileItem,tree:Boolean,selected:Boolean,selectionMode:Boolean,
    enter:()->Unit,onInspect:()->Unit){
    if (tree && item.isDirectory) {
        IconButton(enter,Modifier.size(48.dp).testTag("workspace-enter-${item.path}")) {
            Icon(Icons.Outlined.FolderOpen,"Enter ${item.name}",Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
        }
    }
    if (selectionMode && selected) {
        Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    } else {
        IconButton(onClick = onInspect, modifier = Modifier.size(48.dp).testTag("workspace-inspect-${item.path}")) {
            Icon(Icons.Outlined.MoreHoriz, contentDescription = "Inspect ${item.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}
