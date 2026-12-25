package com.astracode.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.astracode.app.ExperienceNavigationIcons
import com.astracode.app.LocalAstraExperience
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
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
    val experience=LocalAstraExperience.current
    val scheme=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(24.dp)
    val shell=if(experience.customColors)Modifier.clip(shape).background(scheme.surface).border(1.dp,scheme.outline,shape)
        else Modifier.glass(radius=24)
    Row(modifier.padding(horizontal = 8.dp, vertical = 5.dp).then(shell).padding(4.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically) {
        val tabs = listOf(
            Triple("Home",Icons.Outlined.Home,Destination.HOME),
            Triple("Chat",Icons.Outlined.ChatBubbleOutline,Destination.CHAT),
            Triple("Terminal",Icons.Outlined.Terminal,Destination.TERMINAL),
            Triple("Files",Icons.Outlined.FolderOpen,Destination.PROJECTS),
            Triple("Build",Icons.Outlined.PlayArrow,Destination.BUILD))
        tabs.forEach { (title,icon,target) ->
            val active = (target == Destination.HOME && currentScreen == Screen.Editor) ||
                (target == Destination.PROJECTS && currentScreen == Screen.Files)
            val tag = when(target) {
                Destination.HOME -> "editor"
                Destination.PROJECTS -> "files"
                else -> title.lowercase()
            }
            val activeShape=MaterialTheme.shapes.small
            val selectedStyle=if(!active)Modifier else if(experience.customColors)
                Modifier.clip(activeShape).background(scheme.surfaceContainer).border(1.dp,scheme.primary,activeShape)
                else Modifier.glass(true,radius=16)
            val filled=when(target){
                Destination.HOME->Icons.Filled.Home
                Destination.CHAT->Icons.Filled.ChatBubble
                Destination.TERMINAL->Icons.Filled.Terminal
                Destination.PROJECTS->Icons.Filled.FolderOpen
                Destination.BUILD->Icons.Filled.PlayArrow
                else->icon
            }
            val glyph=if(experience.navigationIcons==ExperienceNavigationIcons.FILLED)filled else icon
            Column(Modifier.weight(1f).heightIn(min=54.dp).then(selectedStyle)
                .selectable(selected=active,role=Role.Tab,onClick={navigate(target)}).testTag("bottom-nav-" + tag),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.width(18.dp).height(2.dp).background(if(active)scheme.primary else Color.Transparent))
                Spacer(Modifier.height(3.dp))
                Icon(glyph,null,Modifier.size(21.dp).testTag("bottom-nav-icon-"+experience.navigationIcons.name+"-"+tag),
                    tint=if(active)scheme.primary else scheme.onSurfaceVariant)
                // Let longer labels wrap naturally when a narrow phone or Android's
                // larger text setting reduces the available width. The tab and bar
                // grow to fit the text instead of clipping it or shrinking type.
                Text(title,Modifier.fillMaxWidth(),fontSize=11.sp,lineHeight=15.sp,
                    textAlign=TextAlign.Center,softWrap=true,
                    color=if(active)scheme.primary else scheme.onSurfaceVariant)
            }
        }
    }
}
