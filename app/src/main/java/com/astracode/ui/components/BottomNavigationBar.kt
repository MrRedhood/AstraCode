package com.astracode.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.*

sealed class Screen(val route: String, val title: String) {
    data object Editor : Screen("editor", "Editor")
    data object Files : Screen("files", "Files")
    data object Search : Screen("search", "Search")
}

@Composable
internal fun AstraCodeBottomNav(
    currentScreen: Screen, navigate: (Destination) -> Unit, modifier: Modifier = Modifier,
) {
    Row(modifier.padding(horizontal = 10.dp, vertical = 8.dp).glass(radius = 21).padding(5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val tabs = listOf(
            Triple("Home",Icons.Outlined.Home,Destination.HOME),
            Triple("Chat",Icons.Outlined.ChatBubbleOutline,Destination.CHAT),
            Triple("Agents",Icons.Outlined.Hub,Destination.AGENTS),
            Triple("Projects",Icons.Outlined.FolderOpen,Destination.PROJECTS),
            Triple("Build",Icons.Outlined.PlayArrow,Destination.BUILD),
            Triple("More",Icons.Outlined.GridView,Destination.MORE))
        tabs.forEach { (title,icon,target) ->
            val active = (target == Destination.HOME && currentScreen == Screen.Editor) ||
                (target == Destination.PROJECTS && currentScreen == Screen.Files)
            val tag = when(target) {
                Destination.HOME -> "editor"
                Destination.PROJECTS -> "files"
                else -> title.lowercase()
            }
            Column(Modifier.weight(1f).height(48.dp).then(if (active) Modifier.glass(true) else Modifier)
                .clickable { navigate(target) }.testTag("bottom-nav-" + tag),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(icon,null,Modifier.size(20.dp),tint = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(title,maxLines = 1,fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}
