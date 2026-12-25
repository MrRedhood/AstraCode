package com.astracode.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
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

/** The Files page keeps its compact rail contract. The expanded editor
 * supplies the actual explorer visibility and its retained tool routes. */
@Composable
internal fun WorkspaceRail(editing: Boolean, go: (Destination) -> Unit) {
    WorkspaceRail(treeVisible=!editing,expandedTools=editing,go=go)
}

@Composable
internal fun WorkspaceRail(treeVisible:Boolean,expandedTools:Boolean,go:(Destination)->Unit){
    Column(Modifier.width(50.dp).fillMaxHeight().glass(radius=14).padding(vertical=6.dp),
        horizontalAlignment=Alignment.CenterHorizontally){
        @Composable fun action(icon:ImageVector,name:String,destination:Destination,active:Boolean=false){
            IconButton({go(destination)},Modifier.size(48.dp).semantics{
                selected=active
                if(destination==Destination.TREE)stateDescription=if(active)"Explorer visible" else "Explorer hidden"
            }.testTag("workspace-rail-"+destination.name.lowercase())
                .then(if(active)Modifier.glass(true,radius=12)else Modifier)){
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                    if(active)Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(22.dp)
                        .clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                    Icon(icon,name,Modifier.size(21.dp),
                        tint=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        // The selected mark follows the real explorer panel, never a
        // different destination such as project search. The settings action
        // remains at the end of the fixed-width rail.
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).testTag("workspace-rail-scroll"),
            horizontalAlignment=Alignment.CenterHorizontally){
            action(Icons.Outlined.Folder,"Project tree",Destination.TREE,treeVisible)
            action(Icons.Outlined.Code,"Code search",Destination.SEARCH)
            action(Icons.Outlined.AccountTree,"Source control",Destination.GIT)
            action(Icons.Outlined.PlayArrow,"Build and run",Destination.BUILD)
            action(Icons.Outlined.Terminal,"Workspace terminal",Destination.TERMINAL)
            if(expandedTools){
                HorizontalDivider(Modifier.width(30.dp).padding(vertical=4.dp),color=MaterialTheme.colorScheme.outlineVariant)
                action(Icons.Outlined.AutoAwesome,"AI Chat",Destination.CHAT)
                action(Icons.Outlined.Groups,"Agents",Destination.AGENTS)
                action(Icons.Outlined.Layers,"Skills",Destination.SKILLS)
                action(Icons.Outlined.Visibility,"Preview",Destination.PREVIEW)
            }
        }
        HorizontalDivider(Modifier.width(30.dp).padding(vertical=3.dp),color=MaterialTheme.colorScheme.outlineVariant)
        action(Icons.Outlined.Settings,"Workspace preferences",Destination.SETTINGS)
    }
}
