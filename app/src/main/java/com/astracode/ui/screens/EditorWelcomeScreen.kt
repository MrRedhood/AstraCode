package com.astracode.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun EditorWelcomeScreen(
    modifier: Modifier = Modifier,
    workspaceName: String,
    onOpenProjectFiles: () -> Unit,
    onOpenExternalFile: () -> Unit,
    onManageFiles: () -> Unit,
    onNewFile: () -> Unit,
    onNewProject: () -> Unit,
    onBuild: () -> Unit,
    onTerminal: () -> Unit,
    recent: List<String>,
    onResume: (String) -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Ready to code", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
                        Text(workspaceName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onNewFile, Modifier.weight(1f).testTag("home-new-file")) { Text("New file") }
                        OutlinedButton(onOpenProjectFiles, Modifier.weight(1f).testTag("editor-welcome-browse-project")) { Text("Browse") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeTile("Open file", Icons.Outlined.Description, onOpenExternalFile,
                    Modifier.weight(1f).testTag("editor-welcome-open-file"))
                HomeTile("Projects", Icons.Outlined.Folder, onManageFiles, Modifier.weight(1f).testTag("editor-welcome-manage-files"))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeTile("Build", Icons.Outlined.PlayArrow, onBuild, Modifier.weight(1f).testTag("home-build"))
                HomeTile("Terminal", Icons.Outlined.Terminal, onTerminal, Modifier.weight(1f))
            }
            TextButton(onNewProject, Modifier.testTag("home-new-project")) {
                Icon(Icons.Outlined.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New project")
            }
            if (recent.isNotEmpty()) {
                Text("Continue editing", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                recent.take(5).forEach { path ->
                    Surface({ onResume(path) }, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Outlined.Code, null, tint = MaterialTheme.colorScheme.secondary)
                            Text(path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(55.dp))
        }
    }
}

@Composable
private fun HomeTile(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier) {
    Surface(onClick, modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.heightIn(min = 62.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
