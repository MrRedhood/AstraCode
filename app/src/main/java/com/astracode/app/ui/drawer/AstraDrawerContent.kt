package com.astracode.app.ui.drawer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.app.Note
import com.astracode.app.SectionHeading
import com.astracode.ui.theme.Brand
import com.astracode.ui.theme.glass
import androidx.compose.foundation.background

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AstraDrawerContent(
    state: DrawerUiState,
    onEvent: (DrawerEvent) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun run(action: DrawerAction) = onEvent(DrawerEvent.Action(action))
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) WorkspaceGuide({ showGuide = false }, ::run)
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier, color = colors.surfaceContainerLow, shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Brand(Modifier.weight(1f))
                IconButton(onClose) { Icon(Icons.Filled.Close, "Close drawer") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=6.dp).glass(radius=16).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                DrawerSection.entries.forEach { section ->
                    val label = when (section) {
                        DrawerSection.Files -> "Files"
                        DrawerSection.Commands -> "Tools"
                        DrawerSection.Lsp -> "LSP"
                        DrawerSection.Prefs -> "Settings"
                    }
                    val active = state.selectedSection == section
                    Surface(
                        selected = active, onClick = { onEvent(DrawerEvent.SectionSelected(section)) },
                        modifier = Modifier.weight(if (section == DrawerSection.Prefs) 1.3f else 1f)
                            .heightIn(min = 48.dp).testTag("drawer-$label"),
                        color = if (active) colors.primaryContainer else colors.surfaceContainer,
                        contentColor = if (active) colors.primary else colors.onSurfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("drawer-content-list"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                when (state.selectedSection) {
                    DrawerSection.Files -> {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Workspaces", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
                                IconButton({ run(DrawerAction.CreateWorkspace) }) { Icon(Icons.Filled.Add, "Create workspace") }
                            }
                        }
                        items(state.workspaces, key = { "workspace-" + it.id }) { ws ->
                            Surface(shape=MaterialTheme.shapes.medium,color=if(ws.isActive)colors.primaryContainer else colors.surfaceContainer) {
                                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                    .combinedClickable(onClick = { onEvent(DrawerEvent.WorkspaceClicked(ws.id)) },
                                        onLongClick = { onEvent(DrawerEvent.WorkspaceLongPressed(ws.id)) })
                                    .testTag("drawer-workspace-" + ws.id).padding(start = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (ws.isActive) Icons.Filled.FolderOpen else Icons.Filled.Folder, null,
                                        tint=if(ws.isActive)colors.primary else colors.onSurfaceVariant)
                                    Text(ws.name, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton({ onEvent(DrawerEvent.WorkspaceLongPressed(ws.id)) }) {
                                        Icon(Icons.Filled.MoreVert, "Options for " + ws.name)
                                    }
                                }
                            }
                        }
                        item {
                            Link(Icons.Filled.AccountTree, "Open Explorer") { run(DrawerAction.OpenExplorer) }
                            if (state.buffers.isNotEmpty()) SectionHeading("Open files")
                        }
                        items(state.buffers, key = { "buffer-" + it.path }) { tab ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val suffix = tab.path.replace("/", "__")
                                TextButton({ onEvent(DrawerEvent.BufferClicked(tab.name, tab.path)) },
                                    Modifier.weight(1f).testTag("drawer-buffer-$suffix")) {
                                    Text((if (tab.isDirty) "● " else "") + tab.name, Modifier.fillMaxWidth(),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = if (tab.isActive) colors.primary else colors.onSurface)
                                }
                                IconButton({ onEvent(DrawerEvent.BufferClosed(tab.name, tab.path)) },
                                    Modifier.testTag("drawer-buffer-close-$suffix")) { Icon(Icons.Filled.Close, "Close " + tab.name) }
                            }
                        }
                        item {
                            SectionHeading("Project")
                            Link(Icons.Filled.NoteAdd, "New file") { run(DrawerAction.NewFile) }
                            Link(Icons.Filled.CreateNewFolder, "New folder") { run(DrawerAction.NewFolder) }
                            Link(Icons.Filled.History, "Recent files") { run(DrawerAction.RecentFiles) }
                            Link(Icons.Filled.Search, "Find in files") { run(DrawerAction.FindInFiles) }
                            Link(Icons.Filled.Save, "Save") { run(DrawerAction.Save) }
                            Link(Icons.Filled.SaveAs, "Save all") { run(DrawerAction.SaveAll) }
                        }
                    }
                    DrawerSection.Commands -> item {
                        SectionHeading("Develop")
                        Link(Icons.Filled.PlayArrow, "Build & test") { run(DrawerAction.Build) }
                        Link(Icons.Filled.Terminal, "Terminal") { run(DrawerAction.OpenTerminal) }
                        Link(Icons.Filled.AccountTree, "Source control") { run(DrawerAction.OpenGitChanges) }
                        Link(Icons.Filled.Language, "Preview") { run(DrawerAction.Preview) }
                        Link(Icons.Filled.Download, "Toolchains") { run(DrawerAction.Toolchains) }
                        Link(Icons.Filled.Extension, "Extensions & skills") { run(DrawerAction.Extensions) }
                        SectionHeading("Assistant")
                        Link(Icons.Filled.AutoAwesome, "Chat") { run(DrawerAction.Chat) }
                        Link(Icons.Filled.Groups, "Agents & accounts") { run(DrawerAction.Agents) }
                        SectionHeading("Project")
                        Link(Icons.Filled.Settings, "Project configuration") { run(DrawerAction.OpenConfig) }
                        Link(Icons.Filled.FormatListNumbered, "Go to line") { run(DrawerAction.GoToLine) }
                    }
                    DrawerSection.Lsp -> item {
                        Link(Icons.Filled.Code, "LANGUAGE SERVICES") { onEvent(DrawerEvent.ToggleLsp) }
                        Note(state.lspStatus)
                        if (state.lspExpanded) {
                            Link(Icons.Filled.Tune, "Configure") { run(DrawerAction.ConfigureLanguageServer) }
                            Link(Icons.Filled.Link, "Connect") { run(DrawerAction.ConnectLanguageServer) }
                            Link(Icons.Filled.LinkOff, "Disconnect") { run(DrawerAction.DisconnectLanguageServer) }
                            Note("${state.lspErrors} errors · ${state.lspWarnings} warnings")
                            Link(Icons.Filled.NearMe, "Go to definition") { run(DrawerAction.GoToDefinition) }
                            Link(Icons.Filled.Search, "Find references") { run(DrawerAction.FindReferences) }
                            Link(Icons.Filled.Info, "Hover") { run(DrawerAction.Hover) }
                        }
                    }
                    DrawerSection.Prefs -> item {
                        Link(Icons.Filled.Settings, "All settings") { run(DrawerAction.OpenSettings) }
                        SectionHeading("Editor")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Text size", Modifier.weight(1f))
                            IconButton({ onEvent(DrawerEvent.FontSizeStep(-1)) }) { Icon(Icons.Filled.Remove, "Smaller") }
                            Text("${state.fontSize} sp")
                            IconButton({ onEvent(DrawerEvent.FontSizeStep(1)) }) { Icon(Icons.Filled.Add, "Larger") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Word wrap", Modifier.weight(1f))
                            Switch(state.wordWrap, { onEvent(DrawerEvent.WordWrapToggled) })
                        }
                        AppearanceSettings()
                        SectionHeading("Setup")
                        Link(Icons.Filled.Groups, "AI & accounts") { run(DrawerAction.Agents) }
                        Link(Icons.Filled.Download, "Toolchains") { run(DrawerAction.Toolchains) }
                        Link(Icons.Filled.Extension, "Extensions & skills") { run(DrawerAction.Extensions) }
                        Link(Icons.Filled.Restore, "File recovery") { run(DrawerAction.Recovery) }
                        Link(Icons.Filled.HelpOutline, "Help & updates") { showGuide = true }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp).glass(radius=16),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton({ run(DrawerAction.OpenTerminal) }) { Icon(Icons.Filled.Terminal, "Open terminal") }
                IconButton({ run(DrawerAction.Build) }) { Icon(Icons.Filled.PlayArrow, "Build project") }
                IconButton({ run(DrawerAction.Chat) }) { Icon(Icons.Filled.AutoAwesome, "Open AI chat") }
            }
        }
    }
}

@Composable
private fun Link(icon: ImageVector, label: String, onClick: () -> Unit) {
    Surface(onClick=onClick,color=MaterialTheme.colorScheme.surfaceContainer,shape=MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(30.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh,MaterialTheme.shapes.small),
                contentAlignment=Alignment.Center){
                Icon(icon,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.secondary)
            }
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}
