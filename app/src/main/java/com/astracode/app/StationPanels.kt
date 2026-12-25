package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.astracode.ui.components.Screen
import com.astracode.ui.screens.Destination
import com.astracode.ui.theme.*
import com.astracode.app.ui.drawer.AppearanceSettings

@Composable
internal fun StudioWindow(title: String, subtitle: String, icon: ImageVector, close: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Sky(Modifier.fillMaxWidth().height(125.dp))
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth().glass(radius=16).padding(horizontal=3.dp),verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close,Modifier.size(48.dp).testTag("studio-window-back")) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back") }
                    Brand(Modifier.weight(1f))
                }
                if (WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0) {
                    StudioTitle(title, icon, subtitle, Modifier.padding(start = 6.dp, top = 4.dp, bottom = 13.dp))
                }
                body()
            }
        }
    }
}

@Composable
internal fun MainMenu(name: String, workspace: String, current: Screen, go: (Destination) -> Unit,
    manage: () -> Unit, tools: () -> Unit, close: () -> Unit,experience:(()->Unit)?=null) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(.44f)).testTag("editor-hamburger-drawer")) {
            // Leave a real scrim target on phone-sized windows while using the
            // available width for long workspace names and larger text.
            val drawerWidth=if(maxWidth>=240.dp)minOf(maxWidth-48.dp,360.dp)else maxWidth*.82f
            Row(Modifier.fillMaxSize()){
                Surface(Modifier.width(drawerWidth).fillMaxHeight().testTag("menu-panel"),
                    color=MaterialTheme.colorScheme.surfaceContainerLow,
                    shape=RoundedCornerShape(topEnd=24.dp,bottomEnd=24.dp)){
                    Box(Modifier.fillMaxSize()){
                        Sky(Modifier.fillMaxWidth().height(110.dp))
                        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=12.dp)){
                            Row(Modifier.fillMaxWidth().padding(top=5.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                                Brand(Modifier.weight(1f))
                                IconButton(close,Modifier.size(48.dp).testTag("menu-close")){Icon(Icons.Outlined.Close,"Close drawer")}
                            }
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
                                // Keep the common Settings/Help routes stationary on
                                // normal phones and tall windows. Very short windows
                                // use the same footer inside the scroll body instead
                                // of clipping controls or starving navigation.
                                val fontScale=androidx.compose.ui.platform.LocalDensity.current.fontScale
                                val pinFooter=maxHeight>=(340f+48f*(fontScale-1f).coerceAtLeast(0f)).dp
                                @Composable fun line(label:String,icon:ImageVector,dest:Destination?=null,action:(()->Unit)?=null){
                                    val active=(dest==Destination.HOME&&current==Screen.Editor)||(dest==Destination.PROJECTS&&current==Screen.Files)
                                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                                        .then(if(active)Modifier.glass(true,radius=12)else Modifier)
                                        .testTag(if(action==tools)"menu-developer-tools" else "menu-"+label)
                                        .selectable(selected=active,role=Role.Button,onClick={if(dest!=null)go(dest)else action?.invoke()})
                                        .padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
                                        horizontalArrangement=Arrangement.spacedBy(9.dp)){
                                        Box(Modifier.width(3.dp).height(22.dp)
                                            .background(if(active)MaterialTheme.colorScheme.primary else Color.Transparent))
                                        Icon(icon,null,Modifier.size(21.dp),
                                            tint=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,
                                            fontWeight=if(active)FontWeight.SemiBold else FontWeight.Normal)
                                        if(active)Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                                    }
                                }
                                @Composable fun footer(){
                                    HorizontalDivider(Modifier.padding(vertical=4.dp),color=MaterialTheme.colorScheme.outlineVariant)
                                    line("Settings",Icons.Outlined.Settings,Destination.SETTINGS)
                                    line("Help & Docs",Icons.Outlined.HelpOutline,Destination.GUIDE)
                                }
                                Column(Modifier.fillMaxSize()){
                                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                        .testTag("menu-route-list").padding(bottom=4.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                        // Context only: the explicit Settings row is the
                                        // single unambiguous preferences entry point.
                                        Row(Modifier.fillMaxWidth().padding(vertical=6.dp).glass(radius=13).padding(10.dp),
                                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                                            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer,MaterialTheme.shapes.medium),
                                                contentAlignment=Alignment.Center){
                                                if(name.isBlank())Icon(Icons.Outlined.Person,null,tint=MaterialTheme.colorScheme.onPrimaryContainer)
                                                else Text(name.take(1).uppercase(),fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onPrimaryContainer)
                                            }
                                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                                Text(name.ifBlank{"Local profile"},fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                Text(workspace,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines=2,overflow=TextOverflow.Ellipsis)
                                            }
                                        }
                                        BlueprintLabel("NAVIGATION",Modifier.padding(start=10.dp,top=8.dp,bottom=3.dp))
                                        line("Home",Icons.Outlined.Home,Destination.HOME)
                                        line("Chat",Icons.Outlined.ChatBubbleOutline,Destination.CHAT)
                                        line("Browser",Icons.Outlined.Language,Destination.BROWSER)
                                        BlueprintLabel("DEVELOPMENT",Modifier.padding(start=10.dp,top=8.dp,bottom=3.dp))
                                        line("Files",Icons.Outlined.FolderOpen,Destination.PROJECTS)
                                        line("Build & Run",Icons.Outlined.PlayArrow,Destination.BUILD)
                                        line("Terminal",Icons.Outlined.Terminal,Destination.TERMINAL)
                                        BlueprintLabel("WORKSPACE",Modifier.padding(start=10.dp,top=8.dp,bottom=3.dp))
                                        line("Workspaces",Icons.Outlined.FolderCopy,action=manage)
                                        line("Source control",Icons.Outlined.AccountTree,Destination.GIT)
                                        line("Project commands",Icons.Outlined.Handyman,action=tools)
                                        if(!pinFooter)footer()
                                    }
                                    if(pinFooter)footer()
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.fillMaxHeight().weight(1f).clickable(role=Role.Button,onClick=close)
                    .semantics{contentDescription="Dismiss menu"}.testTag("menu-scrim"))
            }
        }
    }
}

@Composable
internal fun StudioSettings(
    name: String, rename: (String) -> Unit, autoSave: Boolean, setAutoSave: (Boolean) -> Unit,
    route: ChatRoute, workspace: String, open: (Destination) -> Unit, manage: () -> Unit,
    recover: () -> Unit, close: () -> Unit,
    workspaceSettings: AstraWorkspaceSettings? = null, openDesigner: () -> Unit = {},
    designStore:AstraDesignStore?=null, initialCategory:String?=null,
    modelDisplayLabel:String=if(route.model.isBlank())route.modelLabel else "Review model ID",
) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName,0).versionName.orEmpty() }
    val pages = listOf("General" to Icons.Outlined.Settings, "AI & Models" to Icons.Outlined.Layers,
        "Agents" to Icons.Outlined.Hub, "Plugins" to Icons.Outlined.Extension, "Build & Run" to Icons.Outlined.PlayArrow,
        "Workspace" to Icons.Outlined.Folder, "Appearance" to Icons.Outlined.Palette, "Account" to Icons.Outlined.Person) +
        (if (workspaceSettings != null) listOf("Workspace controls" to Icons.Outlined.Settings) else emptyList())+
        listOf("Experience" to Icons.Outlined.Settings)
    val motion=LocalAstraMotionAllowed.current
    val initialIndex=pages.indexOfFirst{it.first==initialCategory}.coerceAtLeast(0)
    val state=rememberLazyListState(initialFirstVisibleItemIndex=initialIndex)
    var requestedCategory by remember{mutableStateOf<Int?>(null)}
    // Manual vertical scrolling owns the active category. An explicit search or
    // category choice holds its target only for that one scroll, then the real list
    // position takes over. Cancelled/older requests cannot clear a newer one.
    val selected=(requestedCategory?:state.firstVisibleItemIndex).coerceIn(0,pages.lastIndex)
    LaunchedEffect(initialCategory){
        if(initialCategory!=null){
            requestedCategory=null
            state.scrollToItem(initialIndex)
        }
    }
    LaunchedEffect(requestedCategory){
        val target=requestedCategory?:return@LaunchedEffect
        try{
            if(motion)state.animateScrollToItem(target)else state.scrollToItem(target)
        }finally{
            if(requestedCategory==target)requestedCategory=null
        }
    }
    StudioWindow("Settings","Customize AstraCode to your workflow",Icons.Outlined.Settings,close) {
        val focus=LocalFocusManager.current
        val keyboard=LocalSoftwareKeyboardController.current
        var categoriesOpen by remember{mutableStateOf(false)}
        Column(Modifier.fillMaxSize()){
        ExperienceSettingsSearch(pages.map{it.first}.toSet()){category->
            val index=pages.indexOfFirst{it.first==category}
            if(index>=0)requestedCategory=index
        }
        // One stationary category selector, synchronized with actual vertical
        // scrolling. On a phone, no category is hidden beyond a horizontal rail.
        SettingsCategorySelector(pages[selected].first,pages[selected].second){
            focus.clearFocus(force=true)
            keyboard?.hide()
            categoriesOpen=true
        }
        if(categoriesOpen){
            SettingsCategoryChooser(pages,selected,{index->
                categoriesOpen=false
                requestedCategory=index
            }){categoriesOpen=false}
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(bottom=10.dp)) {
            LazyColumn(Modifier.weight(1f).testTag("settings-content-list"),state = state,verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(pages.size) { index ->
                    Column(Modifier.fillMaxWidth().glass(radius = 18).testTag("settings-section-"+index).padding(14.dp),
                        verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        val (title,icon) = pages[index]
                        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(38.dp).glass(radius=12),contentAlignment=Alignment.Center){
                                Icon(icon,null,Modifier.size(21.dp),tint=MaterialTheme.colorScheme.primary)
                            }
                            Text(title,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                        }
                        HorizontalDivider(Modifier.padding(vertical = 5.dp),color=MaterialTheme.colorScheme.outlineVariant)
                        when(index) {
                            0 -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AstraMark(Modifier.size(35.dp))
                                    Text("AstraCode",Modifier.weight(1f).padding(start = 6.dp),fontWeight = FontWeight.Bold)
                                    Note("v" + version)
                                }
                                ParserLicenseNotice()
                                OutlinedTextField(name, { rename(it.take(30)) },Modifier.fillMaxWidth(),label = { Text("Display name") },singleLine = true)
                                Row(Modifier.fillMaxWidth().heightIn(min=48.dp).glass(radius=12)
                                    .toggleable(autoSave,role=Role.Switch,onValueChange=setAutoSave).testTag("settings-auto-save")
                                    .padding(horizontal=10.dp),verticalAlignment = Alignment.CenterVertically) {
                                    Text("Auto Save",Modifier.weight(1f))
                                    Switch(autoSave,onCheckedChange=null)
                                }
                            }
                            1 -> ActionRow(route.label,modelDisplayLabel,{ open(Destination.MODELS) })
                            2 -> ActionRow("Manage team","Agents and sign-in",{ open(Destination.AGENTS) })
                            3 -> {
                                ActionRow("Extensions","Snippets and code-server",{ open(Destination.EXTENSIONS) })
                                ActionRow("Skills","Project instructions",{ open(Destination.SKILLS) })
                            }
                            4 -> ActionRow("Toolchains","Packages and runtimes",{ open(Destination.TOOLS) })
                            5 -> {
                                ActionRow(workspace,"Manage workspaces",manage)
                                ActionRow("File recovery","",recover)
                            }
                            6 -> AppearanceSettings()
                            7 -> ActionRow("CLI accounts","Antigravity and more",{ open(Destination.AGENTS) })
                            8 -> if(workspaceSettings!=null) AstraWorkspaceOptionsPanel(workspaceSettings,openDesigner) else AstraExperienceSettingsPanel(null,null)
                            9 -> AstraExperienceSettingsPanel(workspaceSettings,designStore)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SettingsCategorySelector(title:String,icon:ImageVector,open:()->Unit){
    Row(Modifier.fillMaxWidth().padding(top=6.dp,bottom=8.dp).glass(radius=16)
        .heightIn(min=52.dp).clickable(role=Role.Button,onClick=open)
        .semantics{stateDescription=title}.testTag("settings-category-selector")
        .padding(horizontal=12.dp,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.primaryContainer,MaterialTheme.shapes.medium),
            contentAlignment=Alignment.Center){
            Icon(icon,null,Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
            Text("Settings category",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onSurface)
        }
        Icon(Icons.Outlined.ExpandMore,null,tint=MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun SettingsCategoryChooser(pages:List<Pair<String,ImageVector>>,selected:Int,
    choose:(Int)->Unit,close:()->Unit){
    // Start at the active category so the current selection is visible even
    // when the user has scrolled to the last section. Every row is independently
    // reachable through the vertical native list, including at larger text.
    val listState=rememberLazyListState(initialFirstVisibleItemIndex=selected)
    AlertDialog(onDismissRequest=close,title={Text("Choose settings category")},
        text={
            LazyColumn(Modifier.fillMaxWidth().heightIn(max=340.dp).selectableGroup()
                .testTag("settings-category-list"),state=listState,
                verticalArrangement=Arrangement.spacedBy(4.dp)){
                itemsIndexed(pages,key={_,page->page.first}){index,(title,icon)->
                    val active=index==selected
                    Row(Modifier.fillMaxWidth().then(if(active)Modifier.glass(true,radius=12)else Modifier)
                        .heightIn(min=48.dp).selectable(active,role=Role.RadioButton,onClick={choose(index)})
                        .testTag("settings-category-"+index).padding(horizontal=10.dp,vertical=6.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                        Icon(icon,null,Modifier.size(20.dp),tint=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(title,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,
                            fontWeight=if(active)FontWeight.SemiBold else FontWeight.Normal)
                        RadioButton(active,onClick=null)
                    }
                }
            }
        },
        confirmButton={TextButton(close,Modifier.heightIn(min=48.dp).testTag("settings-category-close")){Text("Close")}})
}
