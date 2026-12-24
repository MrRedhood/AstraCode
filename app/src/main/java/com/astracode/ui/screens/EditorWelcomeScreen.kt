package com.astracode.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.astracode.app.ui.drawer.WorkspaceUi
import com.astracode.ui.theme.*

internal enum class Destination { HOME, CHAT, BROWSER, PLANNER, AGENTS, PROJECTS, BUILD, TERMINAL, EXTENSIONS, SKILLS, MODELS, SETTINGS, SEARCH, MORE, TREE, TOOLS, GIT, GUIDE, PREVIEW, ACTIVITY, WORKBENCH }

private data class Tile(val title: String, val subtitle: String, val icon: ImageVector, val tint: Color, val target: Destination?)
private val tiles = listOf(
    Tile("New Project", "Start from scratch", Icons.Outlined.CreateNewFolder,Color(0xFF8DD8E4),null),
    Tile("AI Chat","Ask, plan, or code",Icons.Outlined.Forum,Color(0xFFF1BC90),Destination.CHAT),
    Tile("Multi-Agent","Run multiple agents",Icons.Outlined.Layers,Color(0xFF8DE1C4),Destination.AGENTS),
    Tile("Local Build","Assemble locally",Icons.Outlined.ViewInAr,Color(0xFFFBDD91),Destination.BUILD),
    Tile("Plugins","Extend with tools",Icons.Outlined.Extension,Color(0xFF8DD8E4),Destination.EXTENSIONS),
    Tile("Skill Sets","Reusable abilities",Icons.Outlined.Layers,Color(0xFFD8BFEE),Destination.SKILLS),
)

@Composable
internal fun EditorWelcomeScreen(
    modifier: Modifier, displayName: String, model: String,
    markPosition: (androidx.compose.ui.geometry.Rect) -> Unit,
    prompt: String, onPrompt: (String) -> Unit, onContinue: (String) -> Unit,
    navigate: (Destination) -> Unit, projects: List<WorkspaceUi>, onSelectProject: (WorkspaceUi) -> Unit,
    onWorkspaces: () -> Unit, onNewProject: () -> Unit, onNewFile: () -> Unit, onOpenExternalFile: () -> Unit,
    recent: List<String>, onResume: (String) -> Unit, onAttach: () -> Unit,
) {
    var mode by remember { mutableStateOf("Build") }
    var popup by remember { mutableStateOf(false) }
    var voiceError by remember { mutableStateOf(false) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()?.let { onPrompt((prompt + " " + it).trimStart()) }
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val narrow = maxWidth < 380.dp
        val tileColumns = if (maxWidth < 510.dp) 2 else 3
        Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .imePadding().padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.Start) {
            BlueprintLabel("WORKBENCH · START", Modifier.padding(bottom = 8.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Welcome back" + displayName.takeIf { it.isNotBlank() }?.let { ", " + it }.orEmpty(),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Choose a project or start a new idea.", style=MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AstraMark(Modifier.size(46.dp).onGloballyPositioned { markPosition(it.boundsInRoot()) })
            }
            projects.firstOrNull { it.isActive }?.let { project ->
                Row(Modifier.fillMaxWidth().padding(top=12.dp).glass(radius=12)
                    .clickable { onSelectProject(project) }.testTag("home-active-workspace")
                    .heightIn(min=48.dp).padding(horizontal=12.dp,vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FolderOpen,null,tint=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text("Active workspace",style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(project.name,style=MaterialTheme.typography.bodyMedium,maxLines=1,
                            overflow=TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.ChevronRight,"Open active workspace")
                }
            }
            Spacer(Modifier.height(16.dp))
            BlueprintLabel("MODEL AND TOOLS",Modifier.padding(bottom = 6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).heightIn(min=48.dp).glass().clickable { navigate(Destination.MODELS) }
                    .testTag("home-model").padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(model, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(19.dp))
                }
                IconButton({ navigate(Destination.SKILLS) },Modifier.size(48.dp).glass()) { Icon(Icons.Outlined.Layers,"Select skills") }
                IconButton({ navigate(Destination.AGENTS) },Modifier.size(48.dp).glass()) { Icon(Icons.Outlined.Group,"Choose agents") }
            }
            Spacer(Modifier.height(14.dp))
            BlueprintLabel("DEVELOPMENT REQUEST",Modifier.padding(bottom=6.dp))
            run {
                Column(Modifier.fillMaxWidth().glass(radius = 17).padding(start = 10.dp, end = 9.dp, top = 13.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.AutoAwesome, null, Modifier.padding(2.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
                        BasicTextField(prompt,onPrompt, Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 2.dp).heightIn(min = 50.dp)
                            .testTag("home-prompt"), maxLines = 4, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                            decorationBox = { input ->
                                Box {
                                    if (prompt.isEmpty()) Text(when (mode) {
                                        "Debug" -> "What went wrong?"
                                        "Generate" -> "What should I generate?"
                                        else -> "What do you want to build today?"
                                    }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                                    input()
                                }
                            })
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
                        Box {
                            IconButton({ popup = true }, Modifier.size(48.dp)) { Icon(Icons.Outlined.Add,"Create or open", Modifier.size(21.dp)) }
                            DropdownMenu(popup, { popup = false }) {
                                DropdownMenuItem({ Text("New file") }, { popup = false; onNewFile() })
                                DropdownMenuItem({ Text("Open file") }, { popup = false; onOpenExternalFile() })
                                DropdownMenuItem({ Text("New project") }, { popup = false; onNewProject() })
                            }
                        }
                        IconButton({ navigate(Destination.TREE) }, Modifier.size(48.dp)) { Icon(Icons.Outlined.AlternateEmail,"Project files",Modifier.size(20.dp)) }
                        IconButton(onAttach, Modifier.size(48.dp)) { Icon(Icons.Outlined.AttachFile,"Attach text",Modifier.size(20.dp)) }
                        IconButton({
                            runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) }
                                .onFailure { voiceError = true }
                        }, Modifier.size(48.dp)) { Icon(Icons.Outlined.MicNone,"Dictate",Modifier.size(20.dp)) }
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton({ onContinue(mode) }, Modifier.size(48.dp).background(Nova,MaterialTheme.shapes.small)
                            .testTag("home-continue")) { Icon(Icons.Outlined.Send,"Continue with AI",Modifier.size(21.dp),tint=Color.White) }
                    }
                    if (voiceError) Text("Speech recognition unavailable", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Build" to Icons.Outlined.Code,"Generate" to Icons.Outlined.AutoAwesome,
                        "Debug" to Icons.Outlined.BugReport).forEach { (title,icon) ->
                        Row(Modifier.weight(if (title == "Generate") 1.22f else 1f).heightIn(min=48.dp)
                            .glass(mode == title, radius = 8).clickable { mode = title },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            Icon(icon,null,Modifier.size(15.dp))
                            Text(title, Modifier.padding(start = 4.dp),fontSize = if (narrow) 11.sp else 13.sp, maxLines = 1)
                        }
                    }
                }
            }
            BlueprintLabel("WORKSTATIONS",Modifier.padding(bottom=6.dp))
            Row(Modifier.fillMaxWidth().glass(radius=12).padding(14.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Box(Modifier.size(46.dp).glass(radius=8),contentAlignment=Alignment.Center){
                    Icon(Icons.Outlined.Dashboard,null,Modifier.size(26.dp),tint=MaterialTheme.colorScheme.secondary)
                }
                Column(Modifier.weight(1f)){
                    Text("System directory",style=MaterialTheme.typography.titleMedium)
                    Text("Build, test, design, automate and manage tools.",style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({navigate(Destination.WORKBENCH)},modifier=Modifier.heightIn(min=48.dp).testTag("home-workbench")){Text("Open")}
            }
            Spacer(Modifier.height(16.dp))
            BlueprintLabel("QUICK ACCESS",Modifier.padding(bottom=8.dp))
            tiles.chunked(tileColumns).forEach { group ->
                Row(Modifier.fillMaxWidth().padding(bottom = 9.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { tile ->
                        Row(Modifier.weight(1f).heightIn(min = 66.dp).glass(tint = tile.tint,radius = 12)
                            .testTag(if (tile.target == null) "home-new-project" else "home-" + tile.target.name.lowercase())
                            .clickable { if (tile.target == null) onNewProject() else navigate(tile.target) }
                            .padding(horizontal = if (narrow) 8.dp else 12.dp,vertical = 10.dp),verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(if (narrow) 29.dp else 35.dp).background(tile.tint.copy(.175f),MaterialTheme.shapes.small),contentAlignment = Alignment.Center) {
                                Icon(tile.icon,null,Modifier.size(19.dp),tint = tile.tint)
                            }
                            Column(Modifier.padding(start = 5.dp)) {
                                Text(tile.title,fontSize = 13.sp, lineHeight = 17.sp,fontWeight = FontWeight.Bold,maxLines = 2)
                                Text(tile.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,lineHeight = 14.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(top = 8.dp,bottom=12.dp).fillMaxWidth().glass(radius = 12).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FolderOpen,null,Modifier.size(20.dp),tint = Lilac)
                    Text("Recent Projects",Modifier.weight(1f).padding(start = 8.dp),fontWeight = FontWeight.Bold,fontSize = 15.sp)
                    TextButton(onWorkspaces, Modifier.heightIn(min=48.dp)) { Text("View All →",fontSize = 12.sp) }
                }
                projects.sortedByDescending { it.isActive }.take(3).forEach { project ->
                    Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clickable { onSelectProject(project) }.padding(vertical = 5.dp),verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Code,null,Modifier.size(36.dp).glass(radius = 10).padding(7.dp),tint = Lilac)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(project.name,maxLines = 1,overflow = TextOverflow.Ellipsis,fontWeight = FontWeight.SemiBold,fontSize = 14.sp)
                            Text(project.subtitle,fontSize = 11.sp,maxLines = 1,overflow = TextOverflow.Ellipsis,color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (project.isActive) Text("Active",Modifier.glass(tint = Mint,radius = 18).padding(horizontal = 10.dp,vertical = 3.dp),color = Mint,fontSize = 11.sp)
                        IconButton(onWorkspaces,Modifier.size(48.dp)) { Icon(Icons.Outlined.MoreHoriz,"Manage projects",tint = Lilac) }
                    }
                }
                recent.take(4).forEach { path ->
                    TextButton({ onResume(path) }, Modifier.fillMaxWidth()) { Text(path,maxLines = 1,overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
