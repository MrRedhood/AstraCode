package com.astracode.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.astracode.app.LocalAstraMotionAllowed
import com.astracode.app.ui.drawer.WorkspaceUi
import com.astracode.ui.theme.*

internal enum class Destination { HOME, CHAT, BROWSER, PLANNER, AGENTS, PROJECTS, BUILD, TERMINAL, EXTENSIONS, SKILLS, MODELS, SETTINGS, SEARCH, MORE, TREE, TOOLS, GIT, GUIDE, PREVIEW, ACTIVITY, WORKBENCH }

/** Session-local evidence only; a last artifact does not prove that current sources still build. */
internal enum class HomeOperationState(val label: String) {
    Idle("Idle"), Working("In progress"), ArtifactReady("Last artifact available"),
    SessionOpen("Session open"), ResultAvailable("Last result available")
}

private data class HomeTile(val title: String, val subtitle: String, val icon: ImageVector, val target: Destination)
private val homeTiles = listOf(
    HomeTile("AI Chat", "Ask, plan, or code", Icons.Outlined.Forum, Destination.CHAT),
    HomeTile("Version control", "Review changes", Icons.Outlined.AccountTree, Destination.GIT),
    HomeTile("Preview", "Open local output", Icons.Outlined.OpenInNew, Destination.PREVIEW),
)

@Composable
internal fun EditorWelcomeScreen(
    modifier: Modifier, displayName: String, model: String,
    markPosition: (androidx.compose.ui.geometry.Rect) -> Unit,
    prompt: String, onPrompt: (String) -> Unit, onContinue: (String) -> Unit,
    navigate: (Destination) -> Unit, projects: List<WorkspaceUi>, onSelectProject: (WorkspaceUi) -> Unit,
    onWorkspaces: () -> Unit, onNewProject: () -> Unit, onNewFile: () -> Unit, onOpenExternalFile: () -> Unit,
    recent: List<String>, onResume: (String) -> Unit, onAttach: () -> Unit,
    buildState: HomeOperationState = HomeOperationState.Idle,
    terminalState: HomeOperationState = HomeOperationState.Idle,
    providerLabel:String = "",
) {
    var mode by remember { mutableStateOf("Build") }
    var popup by remember { mutableStateOf(false) }
    var voiceError by remember { mutableStateOf(false) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()?.let { onPrompt((prompt + " " + it).trimStart()) }
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Derive the layout from the measured pane and the user's actual
        // text scale. A wide tablet pane may still need the compact layout at
        // large text sizes, and a narrow pane never shrinks readable text.
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val effectiveWidth = maxWidth / fontScale
        val compact = effectiveWidth < 340.dp
        val showMastheadSubtitle = maxHeight / fontScale >= 620.dp
        val columns = when {
            compact -> 1
            effectiveWidth < 530.dp -> 2
            else -> 3
        }
        val screenPadding = if (maxWidth < 360.dp) 12.dp else 16.dp
        Column(Modifier.widthIn(max = 820.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .imePadding().padding(horizontal = screenPadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if(compact)10.dp else 8.dp)) {
            HomeMasthead(displayName, markPosition, compact, showMastheadSubtitle)
            HomeProjectCard(projects.firstOrNull { it.isActive }, projects.size, recent.size,
                onSelectProject, onNewProject, onWorkspaces, { navigate(Destination.TREE) }, compact)
            HomeSection("Development request", "Optional AI", Icons.Outlined.AutoAwesome)
            HomeAssistantPicker(model,providerLabel,navigate)
            val modes = listOf("Build" to Icons.Outlined.Code, "Generate" to Icons.Outlined.AutoAwesome,
                "Debug" to Icons.Outlined.BugReport)
            // Keep mode choices on the full available content width; the
            // inset composer has its own decoration and padding, which must
            // not reduce or clip these independently reachable controls.
            if (compact) {
                Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    modes.forEach { (title,icon) ->
                        HomeRequestMode(title,icon,mode==title,Modifier.fillMaxWidth()){mode=title}
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    modes.forEach { (title,icon) ->
                        HomeRequestMode(title,icon,mode==title,
                            Modifier.weight(if(title=="Generate")1.25f else 1f)){mode=title}
                    }
                }
            }
            Column(Modifier.fillMaxWidth().homeFrame(featured=true).padding(horizontal=14.dp,vertical=12.dp)) {
                // On a regular phone, keep the primary action alongside its
                // field, above the secondary tool strip. Even a growing
                // multi-line request must not push Continue out of view.
                // Very narrow/large-text panes instead keep the field's
                // complete width and the scrollable toolbar layout.
                if (compact) {
                    HomePromptField(prompt,onPrompt,mode,Modifier.fillMaxWidth(),76.dp)
                } else {
                    Row(Modifier.fillMaxWidth().testTag("home-primary-action-row"),horizontalArrangement=Arrangement.spacedBy(8.dp),
                        verticalAlignment=Alignment.Top) {
                        HomePromptField(prompt,onPrompt,mode,Modifier.weight(1f),64.dp)
                        HomeContinueButton(showLabel=effectiveWidth>=380.dp) { onContinue(mode) }
                    }
                }
                HorizontalDivider(Modifier.padding(top=4.dp),color=MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
                        Box {
                            IconButton({ popup = true }, Modifier.size(48.dp)) { Icon(Icons.Outlined.Add,"Create or open",Modifier.size(22.dp)) }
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
                    if (compact) {
                        Spacer(Modifier.width(8.dp))
                        HomeContinueButton(showLabel=false) { onContinue(mode) }
                    }
                }
                if (voiceError) Text("Speech recognition unavailable", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.error)
            }
            HomeConsole(buildState, terminalState, navigate, compact)
            HomeSection("Quick access", "Your development tools", Icons.Outlined.Dashboard)
            homeTiles.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    group.forEachIndexed { index, tile ->
                        HomeToolCard(tile, Modifier.weight(1f), secondary = index % 2 == 1, horizontal = columns==1) { navigate(tile.target) }
                    }
                    repeat(columns-group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            HomeRecentlyOpened(projects, recent, onSelectProject, onWorkspaces, onResume)
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun HomePromptField(prompt:String,onPrompt:(String)->Unit,mode:String,modifier:Modifier,minHeight:Dp) {
    BasicTextField(prompt,onPrompt,modifier.heightIn(min=minHeight)
        .homeFrame(radius=12.dp,recessed=true).testTag("home-prompt").padding(horizontal=10.dp,vertical=9.dp),maxLines=5,
        cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
        textStyle=MaterialTheme.typography.bodyLarge.copy(color=MaterialTheme.colorScheme.onSurface),
        decorationBox={ input ->
            Box {
                if(prompt.isEmpty()) Text(when(mode) {
                    "Debug" -> "What went wrong?"
                    "Generate" -> "What should I generate?"
                    else -> "What do you want to build today?"
                },color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyLarge)
                input()
            }
        })
}

@Composable
private fun HomeContinueButton(showLabel:Boolean,onContinue:()->Unit) {
    if(!showLabel) {
        IconButton(onContinue,Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary).testTag("home-continue")) {
            Icon(Icons.Outlined.Send,"Continue with AI",Modifier.size(21.dp),tint=MaterialTheme.colorScheme.onPrimary)
        }
    } else {
        Button(onContinue,Modifier.heightIn(min=48.dp).testTag("home-continue"),
            shape=RoundedCornerShape(14.dp),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)) {
            Text("Continue")
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.Send,"Continue with AI",Modifier.size(18.dp))
        }
    }
}

/** The prompt mode remains a real choice, with an accessible selected state.
 * No hardcoded small font or one-line clipping on narrow, large-text panes. */
@Composable
private fun HomeRequestMode(title:String, icon:ImageVector, selected:Boolean, modifier:Modifier, onSelect:()->Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val tag = "home-request-mode-" + title.lowercase(java.util.Locale.ROOT)
    // Apply accessibility and the touch target to the outer layout.
    // The Surface clips only its actual visual background; its row padding
    // does not shrink the selected radio-button semantics bounds.
    Surface(
        modifier=modifier.heightIn(min=48.dp)
            .selectable(selected=selected,role=Role.RadioButton,onClick=onSelect)
            .testTag(tag),
        shape=shape,
        color=if(selected)colors.primaryContainer else colors.surfaceContainerHigh,
        border=BorderStroke(1.dp,if(selected)colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(horizontal=8.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Start) {
            Icon(icon,null,Modifier.size(16.dp),tint=if(selected)colors.onPrimaryContainer else colors.onSurfaceVariant)
            // The annotated text route exposes the actual paragraph layout;
            // the fast String route can reconstruct a different layout.
            Text(AnnotatedString(title),Modifier.weight(1f).padding(start=6.dp).testTag("$tag-label"),
                style=MaterialTheme.typography.labelMedium,softWrap=true,
                color=if(selected)colors.onPrimaryContainer else colors.onSurface)
        }
    }
}

/** A static cut-glass motif, using the active theme rather than a hardcoded brand color.
 * This provides visual polish without a continuously running animation or expensive blur. */
@Composable
private fun HomeFacetMotif(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val w=size.width
        val h=size.height
        val facet=Path().apply {
            moveTo(w*.12f,h*.88f); lineTo(w*.48f,h*.1f); lineTo(w*.88f,h*.1f)
            lineTo(w*.52f,h*.88f); close()
        }
        drawPath(facet,Brush.linearGradient(listOf(colors.primary.copy(alpha=.20f),colors.secondary.copy(alpha=.04f))))
        drawLine(colors.secondary.copy(alpha=.28f),Offset(w*.09f,h*.82f),Offset(w*.48f,h*.07f),1.dp.toPx())
        drawLine(colors.primary.copy(alpha=.30f),Offset(w*.53f,h*.91f),Offset(w*.91f,h*.12f),1.dp.toPx())
    }
}

@Composable
private fun Modifier.homeFrame(radius: Dp = 18.dp, raised:Boolean = false, featured:Boolean = false,
    recessed:Boolean = false): Modifier {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(radius)
    val base = when {
        recessed -> colors.surfaceContainerLowest
        raised || featured -> colors.surfaceContainerHigh
        else -> colors.surfaceContainerLow
    }
    val fill = if(featured) Brush.verticalGradient(listOf(lerp(base,colors.primary,.06f),base))
        else SolidColor(base)
    val edge=if(featured)lerp(colors.outlineVariant,colors.primary,.32f)else colors.outlineVariant
    return this.clip(shape).background(fill).border(1.dp,edge,shape)
}

@Composable
private fun HomeMasthead(displayName:String, markPosition:(androidx.compose.ui.geometry.Rect)->Unit, compact:Boolean, showSubtitle:Boolean) {
    val colors=MaterialTheme.colorScheme
    // Keep the brand and greeting together on regular phone/tablet panes,
    // freeing the first viewport for the actual workspace and prompt.
    // Narrow or large-text panes still receive the full-width section label.
    Column(Modifier.fillMaxWidth().padding(vertical=2.dp)
        .testTag(if(compact)"home-masthead-compact"else"home-masthead-regular"),
        verticalArrangement=Arrangement.spacedBy(6.dp)) {
        if(compact)BlueprintLabel("WORKBENCH · START")
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                if(!compact)BlueprintLabel("WORKBENCH · START")
                Text("Welcome back" + displayName.takeIf { it.isNotBlank() }?.let { ", " + it }.orEmpty(),
                    style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,maxLines=3,overflow=TextOverflow.Ellipsis)
                // Prioritize the actual project and prompt in short panes.
                if(showSubtitle) Text("Your next idea starts here.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            }
            Box(Modifier.size(if(compact)60.dp else 52.dp).homeFrame(radius=16.dp,featured=true),contentAlignment=Alignment.Center) {
                HomeFacetMotif(Modifier.fillMaxSize())
                AstraMark(Modifier.size(if(compact)36.dp else 32.dp).onGloballyPositioned { markPosition(it.boundsInRoot()) })
            }
        }
    }
}

@Composable
private fun HomeProjectCard(
    active:WorkspaceUi?, projectCount:Int, openFiles:Int, onSelectProject:(WorkspaceUi)->Unit,
    onNewProject:()->Unit, onWorkspaces:()->Unit, onFiles:()->Unit, compact:Boolean,
) {
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().homeFrame(radius=20.dp,featured=true).testTag("home-project-card")
        .padding(if(compact)14.dp else 12.dp), verticalArrangement=Arrangement.spacedBy(if(compact)12.dp else 8.dp)) {
        if(active != null) {
            Row(Modifier.fillMaxWidth().heightIn(min=if(compact)60.dp else 52.dp).clip(RoundedCornerShape(14.dp))
                .clickable(role=Role.Button) { onSelectProject(active) }.testTag("home-active-workspace"),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                HomeIcon(Icons.Outlined.FolderOpen,colors.primary,if(compact)50.dp else 44.dp)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text("Current workspace",style=MaterialTheme.typography.labelMedium,color=colors.secondary)
                    Text(active.name,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(active.subtitle.isNotBlank())Text(active.subtitle,style=MaterialTheme.typography.bodySmall,
                        maxLines=1,overflow=TextOverflow.Ellipsis,color=colors.onSurfaceVariant)
                }
                Icon(Icons.Outlined.ChevronRight,"Open active workspace",tint=colors.onSurfaceVariant)
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min=if(compact)60.dp else 52.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                HomeIcon(Icons.Outlined.FolderOpen,colors.primary,if(compact)50.dp else 44.dp)
                Column(Modifier.weight(1f)) {
                    Text("Your workspace",style=MaterialTheme.typography.titleMedium)
                    Text("Create or open a project to begin.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider(color=colors.outlineVariant)
        if (compact) {
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                HomeCompactMetric(projectCount.toString(),"Workspaces",Icons.Outlined.Layers)
                HomeCompactMetric(openFiles.toString(),"Open files",Icons.Outlined.InsertDriveFile)
                if(active!=null)HomeCompactMetric(active.modifiedCount.toString(),"Unsaved files",Icons.Outlined.AccountTree)
            }
            if(active!=null) HomeProjectFilesButton(active,onWorkspaces,onFiles,Modifier.fillMaxWidth())
            else HomeNewProjectButton(onNewProject,Modifier.fillMaxWidth(),true)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(active!=null) HomeNewProjectButton(onNewProject,Modifier.weight(1f),false)
                else HomeProjectFilesButton(active,onWorkspaces,onFiles,Modifier.weight(1f))
                HomeManageProjectsButton(onWorkspaces)
            }
        } else {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.Top) {
                HomeMetric(projectCount.toString(),"Workspaces",Icons.Outlined.Layers,Modifier.weight(1f))
                HomeMetric(openFiles.toString(),"Open files",Icons.Outlined.InsertDriveFile,Modifier.weight(1f))
                if(active != null) HomeMetric(active.modifiedCount.toString(),"Unsaved files",Icons.Outlined.AccountTree,Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(active!=null) {
                    HomeProjectFilesButton(active,onWorkspaces,onFiles,Modifier.weight(1.15f))
                    HomeNewProjectButton(onNewProject,Modifier.weight(1f),false)
                } else {
                    HomeNewProjectButton(onNewProject,Modifier.weight(1.15f),true)
                    HomeProjectFilesButton(active,onWorkspaces,onFiles,Modifier.weight(1f))
                }
                HomeManageProjectsButton(onWorkspaces)
            }
        }
    }
}

@Composable
private fun HomeNewProjectButton(onClick:()->Unit,modifier:Modifier,primary:Boolean) {
    val actionModifier=modifier.heightIn(min=48.dp).testTag("home-new-project")
    val content:@Composable RowScope.()->Unit = {
        Icon(Icons.Outlined.Add,null,Modifier.size(18.dp))
        Text("New Project",Modifier.padding(start=4.dp),style=MaterialTheme.typography.labelLarge)
    }
    if(primary) Button(onClick,actionModifier,shape=RoundedCornerShape(14.dp),
        contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),content=content)
    else OutlinedButton(onClick,actionModifier,shape=RoundedCornerShape(14.dp),
        contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),content=content)
}

@Composable
private fun HomeProjectFilesButton(active:WorkspaceUi?,onWorkspaces:()->Unit,onFiles:()->Unit,modifier:Modifier) {
    val actionModifier=modifier.heightIn(min=48.dp).testTag("home-project-files")
    if(active!=null) Button(onFiles,actionModifier,shape=RoundedCornerShape(14.dp),
        contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)) {
        Text("Project files",style=MaterialTheme.typography.labelLarge)
    } else OutlinedButton(onWorkspaces,actionModifier,shape=RoundedCornerShape(14.dp),
        contentPadding=PaddingValues(horizontal=6.dp,vertical=8.dp)) {
        Text("Open workspace",style=MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HomeManageProjectsButton(onClick:()->Unit) {
    IconButton(onClick,Modifier.size(48.dp).homeFrame(radius=14.dp,raised=true).testTag("home-manage-projects")) {
        Icon(Icons.Outlined.MoreHoriz,"Manage projects")
    }
}

@Composable
private fun HomeCompactMetric(value:String,label:String,icon:ImageVector) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Icon(icon,null,Modifier.size(15.dp),tint=colors.secondary)
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
        Text(value,style=MaterialTheme.typography.titleMedium,color=colors.onSurface)
    }
}

@Composable
private fun HomeMetric(value:String, label:String, icon:ImageVector, modifier:Modifier) {
    val colors=MaterialTheme.colorScheme
    Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            Icon(icon,null,Modifier.size(15.dp),tint=colors.secondary)
            Text(value,style=MaterialTheme.typography.titleMedium,color=colors.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Text(label,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun HomeAssistantPicker(model:String,providerLabel:String,navigate:(Destination)->Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min=48.dp).homeFrame(radius=16.dp)
            .clickable(role=Role.Button) { navigate(Destination.MODELS) }.testTag("home-model")
            .padding(horizontal=10.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.AutoAwesome,null,Modifier.size(22.dp),tint=colors.primary)
            Column(Modifier.weight(1f)) {
                Text(if(providerLabel.isBlank())"AI model" else "AI model · "+providerLabel,
                    style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                Text(model.ifBlank { "Select a model" },style=MaterialTheme.typography.labelLarge,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ExpandMore,null,Modifier.size(18.dp),tint=colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun HomeConsole(buildState:HomeOperationState,terminalState:HomeOperationState,navigate:(Destination)->Unit,compact:Boolean) {
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        HomeSection("Workspace console","Current session",Icons.Outlined.Terminal)
        if(compact) {
            HomeOperationCard("Build",Icons.Outlined.ViewInAr,buildState,Modifier.fillMaxWidth(),"home-build-status") { navigate(Destination.BUILD) }
            HomeOperationCard("Terminal",Icons.Outlined.Terminal,terminalState,Modifier.fillMaxWidth(),"home-terminal-status") { navigate(Destination.TERMINAL) }
        } else {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                HomeOperationCard("Build",Icons.Outlined.ViewInAr,buildState,Modifier.weight(1f),"home-build-status") { navigate(Destination.BUILD) }
                HomeOperationCard("Terminal",Icons.Outlined.Terminal,terminalState,Modifier.weight(1f),"home-terminal-status") { navigate(Destination.TERMINAL) }
            }
        }
    }
}

@Composable
private fun HomeOperationCard(title:String,icon:ImageVector,state:HomeOperationState,modifier:Modifier,tag:String,onClick:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val moving=state==HomeOperationState.Working
    val accent=if(state==HomeOperationState.Idle) colors.onSurfaceVariant else colors.secondary
    Column(modifier.heightIn(min=80.dp).homeFrame(radius=16.dp,featured=state!=HomeOperationState.Idle).clickable(role=Role.Button,onClick=onClick)
        .testTag(tag).padding(8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            HomeIcon(icon,accent,32.dp)
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Icon(Icons.Outlined.ChevronRight,null,Modifier.size(16.dp),tint=colors.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().homeFrame(radius=8.dp,recessed=true).padding(horizontal=8.dp,vertical=6.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
            Text(state.label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        // A live spinner is appropriate only for an actual ongoing operation, without pretending to know percent.
        if(moving && LocalAstraMotionAllowed.current) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).testTag("${tag}-moving"),color=accent,trackColor=colors.surfaceContainerHighest)
        } else if(moving) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(colors.outlineVariant)) {
                Box(Modifier.width(16.dp).fillMaxHeight().background(accent))
            }
        }
    }
}

@Composable
private fun HomeSection(title:String,detail:String,icon:ImageVector) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Icon(icon,null,Modifier.size(19.dp),tint=colors.secondary)
        Column(Modifier.weight(1f)) {
            Text(title,style=MaterialTheme.typography.titleMedium)
            Text(detail,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun HomeIcon(icon:ImageVector,accent:Color,size:Dp) {
    val colors=MaterialTheme.colorScheme
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp))
        .background(lerp(colors.surfaceContainerHigh,accent,.12f)),contentAlignment=Alignment.Center) {
        Icon(icon,null,Modifier.size(if(size>44.dp)25.dp else 19.dp),tint=accent)
    }
}

@Composable
private fun HomeToolCard(tile:HomeTile,modifier:Modifier,secondary:Boolean,horizontal:Boolean,onClick:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val accent=if(secondary)colors.secondary else colors.primary
    val card=modifier.heightIn(min=76.dp).homeFrame(radius=16.dp)
        .clickable(role=Role.Button,onClick=onClick).testTag("home-"+tile.target.name.lowercase())
        .padding(10.dp)
    if(horizontal) {
        Row(card,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            HomeIcon(tile.icon,accent,34.dp)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(tile.title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                Text(tile.subtitle,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ChevronRight,null,Modifier.size(16.dp),tint=colors.onSurfaceVariant)
        }
    } else Column(card,verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            HomeIcon(tile.icon,accent,34.dp)
            Spacer(Modifier.weight(1f))
            Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp),tint=colors.onSurfaceVariant)
        }
        Text(tile.title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,
            maxLines=2,overflow=TextOverflow.Ellipsis)
        Text(tile.subtitle,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,
            maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun HomeRecentlyOpened(projects:List<WorkspaceUi>, recent:List<String>, onSelectProject:(WorkspaceUi)->Unit,
    onWorkspaces:()->Unit,onResume:(String)->Unit) {
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().homeFrame(radius=20.dp).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            HomeSectionWithWeight("Recent Projects",Icons.Outlined.FolderOpen,Modifier.weight(1f))
            TextButton(onWorkspaces,Modifier.heightIn(min=48.dp)) { Text("View all") }
        }
        if(projects.isEmpty()) {
            Text("Your workspaces will appear here.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        projects.sortedByDescending { it.isActive }.take(3).forEach { project ->
            Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role=Role.Button) { onSelectProject(project) }.padding(vertical=5.dp),
                verticalAlignment=Alignment.CenterVertically) {
                HomeIcon(Icons.Outlined.Code,colors.secondary,36.dp)
                Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                    Text(project.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall)
                    Text(project.subtitle,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }
                if(project.isActive)Text("Active",style=MaterialTheme.typography.labelSmall,color=colors.secondary)
                Icon(Icons.Outlined.ChevronRight,null,Modifier.padding(start=6.dp),tint=colors.onSurfaceVariant)
            }
        }
        if(recent.isNotEmpty()) {
            HorizontalDivider(color=colors.outlineVariant)
            HomeSectionWithWeight("Open files",Icons.Outlined.InsertDriveFile,Modifier.fillMaxWidth().padding(vertical=6.dp))
            recent.take(4).forEach { path ->
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(role=Role.Button) { onResume(path) }.padding(8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.InsertDriveFile,null,Modifier.size(19.dp),tint=colors.primary)
                    Text(path,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp),tint=colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun HomeSectionWithWeight(title:String,icon:ImageVector,modifier:Modifier) {
    Row(modifier,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Icon(icon,null,Modifier.size(20.dp),tint=MaterialTheme.colorScheme.secondary)
        Text(title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}
