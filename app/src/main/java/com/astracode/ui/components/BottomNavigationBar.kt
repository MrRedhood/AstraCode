package com.astracode.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

sealed class Screen(val route: String, val title: String) {
    data object Editor : Screen("editor", "Editor")
    data object Files : Screen("files", "Files")
    data object Search : Screen("search", "Search")
    data object Safety : Screen("safety", "Safety")
    data object Trash : Screen("trash", "Trash")
}

@Composable
fun AstraCodeBottomNav(
    currentScreen: Screen,
    onTabSelected: (Screen) -> Unit,
    onBuild: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val screens = listOf(Screen.Editor, Screen.Files, Screen.Search)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        screens.forEach { screen ->
            val selected = currentScreen == screen
            val contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(
                onClick = { onTabSelected(screen) },
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .testTag("bottom-nav-${screen.route}"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val icon = when (screen) {
                        Screen.Editor -> Icons.Outlined.Code
                        Screen.Files -> Icons.Outlined.FolderOpen
                        Screen.Search -> Icons.Outlined.Search
                        Screen.Safety -> Icons.Outlined.VerifiedUser
                        Screen.Trash -> Icons.Outlined.DeleteOutline
                    }
                    Icon(imageVector = icon, contentDescription = null, tint = contentColor)
                    Text(
                        text = screen.title,
                        color = contentColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        Surface(onClick = onBuild, shape = MaterialTheme.shapes.medium, color = Color.Transparent,
            modifier = Modifier.weight(1f).height(54.dp).testTag("bottom-nav-build")) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
                Text("Build", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
