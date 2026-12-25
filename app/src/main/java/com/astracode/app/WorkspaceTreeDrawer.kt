package com.astracode.app

import com.astracode.ui.theme.*
import com.astracode.ui.screens.entryColor
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal enum class WorkspaceTreeWorkspaceKind { PRIVATE, MANAGED, EXTERNAL }

internal data class WorkspaceTreeWorkspace(
    val id: String,
    val name: String,
    val kind: WorkspaceTreeWorkspaceKind,
)

private data class WorkspaceTreeVisibleEntry(
    val entry: FileEntry,
    val depth: Int,
    val ancestorHasNext: List<Boolean>,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WorkspaceTreeDrawer(
    embedded: Boolean,
    storage: WorkspaceStorage,
    currentDirectory: String,
    openedFile: String?,
    workspaces: List<WorkspaceTreeWorkspace>,
    activeWorkspaceId: String,
    workspaceDisplayName: String,
    onCreateWorkspace: () -> Unit,
    onSelectWorkspace: (WorkspaceTreeWorkspace) -> Unit,
    onLongPressWorkspace: (WorkspaceTreeWorkspace) -> Unit,
    onNavigateToDirectory: (String) -> Unit,
    onSelectEntry: (String) -> Unit,
    onLongPressEntry: (FileEntry?) -> Unit,
    onDismiss: () -> Unit,
    refreshRevision:Int=0,
) {
    var childrenByDirectory by remember(storage) {
        mutableStateOf(emptyMap<String, List<FileEntry>>())
    }
    var expandedDirectories by remember(storage) { mutableStateOf(setOf("")) }
    var loadingDirectories by remember(storage) { mutableStateOf(emptySet<String>()) }
    var loadErrors by remember(storage) { mutableStateOf(emptyMap<String, String>()) }
    val scope = rememberCoroutineScope()
    var folderEpoch by remember(storage){mutableIntStateOf(0)}
    var storageChanges by remember(storage){mutableIntStateOf(0)}
    val limits=remember(storage){Semaphore(4)}
    val git=rememberExplorerGitSnapshot(storage,refreshRevision to storageChanges)
    DisposableEffect(storage){
        val subscription=storage.addChangeListener{scope.launch{storageChanges++}}
        onDispose{subscription.close()}
    }

    fun requestChildren(directory: String,force:Boolean=false) {
        if ((!force&&directory in childrenByDirectory) || directory in loadingDirectories) return
        val requestedEpoch=folderEpoch
        loadingDirectories = loadingDirectories + directory
        scope.launch {
            try {
                val entries = limits.withPermit{
                    explorerRead(storage){withContext(Dispatchers.IO) {
                        storage.listDirectory(directory).filterNot { com.astracode.app.storage.WorkspaceSafety.isReservedPath(it.path) }.sortedWith(
                            compareBy<FileEntry>(
                                { it.type != FileEntryType.DIRECTORY },
                                { it.name.lowercase() },
                            ),
                        )
                    }}
                }
                if(requestedEpoch==folderEpoch){
                    childrenByDirectory = childrenByDirectory + (directory to entries)
                    loadErrors = loadErrors - directory
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if(requestedEpoch==folderEpoch){
                    childrenByDirectory=childrenByDirectory-directory
                    loadErrors = loadErrors + (directory to safeExplorerLabel(error.message ?: "Could not load this folder.",200))
                }
            } finally {
                if(requestedEpoch==folderEpoch)loadingDirectories = loadingDirectories - directory
            }
        }
    }

    // A previously expanded editor tree used to retain cached children forever
    // after local create/delete/rename. Coalesce actual storage events and the
    // root's external-command revision, preserving the expanded layout while
    // rejecting completions from an older directory read generation.
    LaunchedEffect(storage,refreshRevision,storageChanges){
        delay(180)
        folderEpoch++
        loadingDirectories=emptySet()
        val wanted=(listOf("")+expandedDirectories.sortedBy{it.count{ch->ch=='/'}}).distinct()
        // Keep the first bounded set of expanded branches. Additional branches
        // can be reopened explicitly instead of retaining silently stale rows.
        val retained=wanted.take(64)
        if(wanted.size>retained.size)expandedDirectories=expandedDirectories.intersect(retained.toSet())
        childrenByDirectory=childrenByDirectory.filterKeys{it in retained}
        retained.forEach{directory->requestChildren(directory,force=true)}
    }

    fun toggleDirectory(path: String) {
        if (path in expandedDirectories) {
            expandedDirectories = expandedDirectories - path
        } else {
            expandedDirectories = expandedDirectories + path
            requestChildren(path)
        }
    }

    LaunchedEffect(storage,openedFile) {
        requestChildren("")
        if (embedded && openedFile != null) {
            var directory = ""
            for (segment in openedFile.split('/').dropLast(1).take(24)) {
                directory = if (directory.isEmpty()) segment else "$directory/$segment"
                expandedDirectories = expandedDirectories + directory
                requestChildren(directory)
            }
        }
    }

    val visibleEntries = remember(childrenByDirectory, expandedDirectories) {
        buildList {
            fun appendChildren(
                directory: String,
                depth: Int,
                ancestorHasNext: List<Boolean>,
                ancestry: Set<String>,
            ) {
                val entries = childrenByDirectory[directory].orEmpty()
                entries.forEachIndexed { index, entry ->
                    add(WorkspaceTreeVisibleEntry(entry, depth, ancestorHasNext))
                    if (
                        entry.type == FileEntryType.DIRECTORY &&
                        entry.path in expandedDirectories &&
                        entry.path !in ancestry
                    ) {
                        appendChildren(
                            directory = entry.path,
                            depth = depth + 1,
                            ancestorHasNext = ancestorHasNext + (index < entries.lastIndex),
                            ancestry = ancestry + entry.path,
                        )
                    }
                }
            }
            if ("" in expandedDirectories) {
                appendChildren("", depth = 1, ancestorHasNext = listOf(true), ancestry = setOf(""))
            }
        }
    }

    val tree: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().glass(radius=16).padding(horizontal = 5.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onCreateWorkspace,
                    modifier = Modifier.testTag("workspace-tree-create-workspace"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Create workspace")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (embedded) "Explorer" else "Project Tree",
                        style = if (embedded) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("workspace-tree-title"),
                    )
                    Text(
                        workspaceDisplayName.ifBlank { storage.displayName.ifBlank { "Workspace root" } },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("workspace-tree-active-name"),
                    )
                }
                if (!embedded) IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("workspace-tree-close"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close workspace tree")
                }
            }
            Divider()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("workspace-tree-list"),
            ) {
                if (!embedded) item(key = "workspace-tree-workspaces-title") {
                    Text(
                        "WORKSPACES",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 10.dp, bottom = 4.dp),
                    )
                }
                if (!embedded) items(workspaces, key = { "workspace-tree-workspace-" + it.id }) { workspace ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth().heightIn(min=48.dp)
                            .then(if(workspace.id==activeWorkspaceId)Modifier.glass(true,radius=12) else Modifier)
                            .semantics{selected=workspace.id==activeWorkspaceId}
                            .combinedClickable(
                                onClick = { onSelectWorkspace(workspace) },
                                onLongClick = { onLongPressWorkspace(workspace) },
                            )
                            .padding(horizontal = 8.dp, vertical = 9.dp)
                            .testTag("workspace-tree-workspace-" + workspace.id),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = if (workspace.id == activeWorkspaceId) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            workspace.name,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = if (workspace.id == activeWorkspaceId) {
                                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                        )
                        if (workspace.id == activeWorkspaceId) {
                            Text(
                                "Current",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (!embedded) item(key = "workspace-tree-files-title") {
                    Divider()
                    Text(
                        "FILES",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 10.dp, bottom = 4.dp),
                    )
                }
                item(key = "workspace-tree-root") {
                    WorkspaceTreeRow(
                        path = "",
                        name = workspaceDisplayName.ifBlank { "Workspace" },
                        isDirectory = true,
                        depth = 0,
                        ancestorHasNext = emptyList(),
                        expanded = "" in expandedDirectories,
                        selected = currentDirectory.isBlank() && openedFile == null,
                        isRoot = true,
                        onToggleExpansion = { toggleDirectory("") },
                        onSelect = { onNavigateToDirectory("") },
                        onLongPress = { onLongPressEntry(null) },
                        gitBadge=git.badge("",true),
                    )
                }
                items(visibleEntries, key = { it.entry.path }) { visible ->
                    val entry = visible.entry
                    val isDirectory = entry.type == FileEntryType.DIRECTORY
                    WorkspaceTreeRow(
                        path = entry.path,
                        name = entry.name,
                        isDirectory = isDirectory,
                        depth = visible.depth,
                        ancestorHasNext = visible.ancestorHasNext,
                        expanded = entry.path in expandedDirectories,
                        selected = if (openedFile != null) entry.path == openedFile else entry.path == currentDirectory,
                        onToggleExpansion = { toggleDirectory(entry.path) },
                        onSelect = {
                            if (isDirectory) toggleDirectory(entry.path)
                            else onSelectEntry(entry.path)
                        },
                        onLongPress = { onLongPressEntry(entry) },
                        gitBadge=git.badge(entry.path,isDirectory),
                    )
                }
            }
            loadErrors.values.firstOrNull()?.let { errorMessage ->
                Text(
                    errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("workspace-tree-error"),
                )
            }
            if (loadingDirectories.isNotEmpty()) {
                Text(
                    "Loading folders…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("workspace-tree-loading"),
                )
            }
        }
    }
    if (embedded) tree() else Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Sky(Modifier.fillMaxWidth().height(120.dp))
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back to workspace") }
                    Brand()
                }
                tree()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceTreeRow(
    path: String,
    name: String,
    isDirectory: Boolean,
    depth: Int,
    ancestorHasNext: List<Boolean>,
    expanded: Boolean,
    selected: Boolean,
    isRoot: Boolean = false,
    onToggleExpansion: () -> Unit,
    onSelect: () -> Unit,
    onLongPress: () -> Unit,
    gitBadge:ExplorerGitBadge?=null,
) {
    val connectorColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(if (selected) Modifier.glass(true,radius = 12) else Modifier)
            .semantics{this.selected=selected;if(isDirectory)stateDescription=if(expanded)"Expanded" else "Collapsed"}
            .combinedClickable(onClick = onSelect, onLongClick = onLongPress)
            .testTag(
                if (isRoot) "workspace-tree-root"
                else "workspace-tree-${if (isDirectory) "folder" else "file"}-${path.replace("/", "-")}",
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (depth > 0) {
            Canvas(
                modifier = Modifier
                    .width((depth.coerceAtMost(5) * 8).dp)
                    .height(48.dp),
            ) {
                val step = 8.dp.toPx()
                val centerY = size.height / 2f
                val stroke = 1.dp.toPx()
                ancestorHasNext.takeLast(5).forEachIndexed { index, hasNext ->
                    drawLine(
                        color = connectorColor,
                        start = Offset((index + 0.5f) * step, 0f),
                        end = Offset(
                            (index + 0.5f) * step,
                            if (hasNext) size.height else centerY,
                        ),
                        strokeWidth = stroke,
                    )
                }
                drawLine(
                    color = connectorColor,
                    start = Offset(size.width - step/2, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = stroke,
                )
            }
        }
        if (isDirectory) {
            IconButton(
                onClick = onToggleExpansion,
                modifier = Modifier
                    .size(48.dp)
                    .testTag(
                        "workspace-tree-expand-${if (isRoot) "root" else path.replace("/", "-")}",
                    ),
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
                    contentDescription = if (expanded) "Collapse $name" else "Expand $name",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Spacer(Modifier.width(24.dp))
        }
        Icon(
            imageVector = when {
                !isDirectory -> Icons.Filled.Description
                expanded -> Icons.Filled.FolderOpen
                else -> Icons.Filled.Folder
            },
            contentDescription = null,
            tint = entryColor(name, isDirectory, MaterialTheme.colorScheme),
            modifier = Modifier.size(18.dp),
        )
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp, end = 4.dp).weight(1f),
        )
        ExplorerGitBadgeView(gitBadge,path,Modifier.padding(end=4.dp))
    }
}
