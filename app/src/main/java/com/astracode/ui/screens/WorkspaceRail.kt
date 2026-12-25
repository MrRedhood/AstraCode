package com.astracode.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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

/** File groups are still visually distinct, but use the active scheme rather
 * than a second hard-coded copper/mint palette in the core explorer. */
internal fun entryColor(name: String, directory: Boolean, colors: ColorScheme): Color {
    if (directory) return when (name.lowercase()) {
        "test", "tests", "src" -> colors.secondary
        "assets", "resources" -> colors.onSurfaceVariant
        else -> colors.primary
    }
    return when (name.substringAfterLast('.').lowercase()) {
        "kt", "kts", "java", "rs", "c", "cpp", "h", "go" -> colors.primary
        "yaml", "yml", "xml", "css", "html", "js", "jsx", "json", "ts", "tsx", "dart", "py" -> colors.secondary
        else -> colors.onSurfaceVariant
    }
}

@Composable
internal fun WorkspaceRail(editing: Boolean, go: (Destination) -> Unit) {
    Column(Modifier.width(50.dp).fillMaxHeight().glass(radius=14).verticalScroll(rememberScrollState())
        .padding(vertical = 6.dp),horizontalAlignment = Alignment.CenterHorizontally) {
        @Composable fun action(icon: ImageVector, name: String, destination: Destination, selected: Boolean = false) {
            IconButton({go(destination)},Modifier.size(48.dp).semantics{this.selected=selected}
                .then(if(selected)Modifier.glass(true,radius=12) else Modifier)) {
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                    if(selected)Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(22.dp)
                        .clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                    Icon(icon,name,Modifier.size(21.dp),
                        tint=if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        action(Icons.Outlined.Folder,"Project tree",Destination.TREE,!editing)
        action(Icons.Outlined.Code,"Code search",Destination.SEARCH,editing)
        action(Icons.Outlined.AccountTree,"Source control",Destination.GIT)
        action(Icons.Outlined.PlayArrow,"Build and run",Destination.BUILD)
        action(Icons.Outlined.Terminal,"Workspace terminal",Destination.TERMINAL)
        if (editing) action(Icons.Outlined.AutoAwesome,"Workspace assistant",Destination.CHAT)
        Spacer(Modifier.weight(1f))
        action(Icons.Outlined.Settings,"Workspace preferences",Destination.SETTINGS)
    }
}
