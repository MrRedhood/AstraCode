package com.astracode.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.*

internal fun entryColor(name: String, directory: Boolean): Color {
    if (directory) return when (name.lowercase()) {
        "android","res" -> Color(0xFF97DD67)
        "test","tests","src" -> Mint
        "assets","resources" -> Color(0xFFFFCB50)
        "web","lib","app" -> Color(0xFF5DBAFF)
        else -> Color(0xFF8DD8E4)
    }
    return when (name.substringAfterLast('.').lowercase()) {
        "kt","kts","yaml","yml","xml","css" -> Lilac
        "java","html","gitignore","rs" -> Color(0xFFFF9767)
        "js","jsx","py","zip" -> Color(0xFFFFD45E)
        "json","ts","tsx","dart","md" -> Aurora
        else -> Color(0xFFA8B8FF)
    }
}

@Composable
internal fun WorkspaceRail(editing: Boolean, go: (Destination) -> Unit) {
    Column(Modifier.width(50.dp).fillMaxHeight().glass(radius=8).verticalScroll(rememberScrollState())
        .padding(vertical = 6.dp),horizontalAlignment = Alignment.CenterHorizontally) {
        @Composable fun action(icon: ImageVector, name: String, destination: Destination, selected: Boolean = false) {
            IconButton({ go(destination) },Modifier.size(48.dp).then(if (selected) Modifier.glass(true,radius = 8) else Modifier)) {
                Icon(icon,name,Modifier.size(21.dp),tint=if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        action(Icons.Outlined.Folder,"Project tree",Destination.TREE,!editing)
        action(Icons.Outlined.Dashboard,"Workstations",Destination.WORKBENCH)
        action(Icons.Outlined.Code,"Code search",Destination.SEARCH,editing)
        action(Icons.Outlined.AccountTree,"Source control",Destination.GIT)
        action(Icons.Outlined.PlayArrow,"Build and run",Destination.BUILD)
        action(Icons.Outlined.Terminal,"Workspace terminal",Destination.TERMINAL)
        action(Icons.Outlined.Extension,"Workspace extensions",Destination.EXTENSIONS)
        if (editing) action(Icons.Outlined.AutoAwesome,"Workspace assistant",Destination.CHAT)
        Spacer(Modifier.weight(1f))
        action(Icons.Outlined.Settings,"Workspace preferences",Destination.SETTINGS)
    }
}
