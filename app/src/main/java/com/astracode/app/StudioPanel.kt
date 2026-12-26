package com.astracode.app

import com.astracode.connectors.AstraOfflineNetwork

import com.astracode.ui.theme.*

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.AiWorker
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.connectors.providerEndpointIdentity
import com.astracode.filesystem.WorkspaceStorage
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal enum class StudioPage(val title: String) {
    BUILD("Build"), WORKBENCH("Workbench"), AUTO("Develop"), SOURCE("Source tools"), INSPECT("Analyze"), VISUAL("Visual"), TOOLS("Toolchains"), AGENTS("Agents"), EXTENSIONS("Extensions"), PREVIEW("Preview"), GIT("Source control")
}

// Legacy enum identifiers remain stable for saved data and shared-engine tests,
// but production windows accept only retained, context-specific pages.
internal val coreStudioPages=setOf(StudioPage.BUILD,StudioPage.SOURCE,StudioPage.TOOLS,
    StudioPage.AGENTS,StudioPage.EXTENSIONS,StudioPage.PREVIEW,StudioPage.GIT)
internal fun coreStudioPage(page:StudioPage,settings:AstraExperiencePrefs):StudioPage=
    if(page in coreStudioPages && experienceStudioAllowed(page,settings))page else StudioPage.BUILD

@Composable
internal fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun SectionHeading(title: String) {
    Row(Modifier.fillMaxWidth().padding(top=12.dp,bottom=3.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(20.dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(3.dp)))
        Text(title, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun ActionRow(label: String, detail: String, onClick: () -> Unit, end: @Composable () -> Unit = {
    Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}) {
    Surface(onClick = onClick, modifier = Modifier.glass(radius=16), shape = MaterialTheme.shapes.medium, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val kind=label.lowercase()
            val glyph=when {
                "build" in kind || "compile" in kind || "apk" in kind -> Icons.Outlined.Build
                "test" in kind || "verify" in kind || "check" in kind -> Icons.Outlined.CheckCircle
                "file" in kind || "project" in kind || "workspace" in kind -> Icons.Outlined.FolderOpen
                "terminal" in kind || "shell" in kind || "command" in kind -> Icons.Outlined.Terminal
                "agent" in kind || "team" in kind -> Icons.Outlined.Hub
                "security" in kind || "secret" in kind || "credential" in kind -> Icons.Outlined.Lock
                "export" in kind || "archive" in kind || "backup" in kind -> Icons.Outlined.Archive
                else -> Icons.Outlined.Tune
            }
            Surface(Modifier.size(40.dp),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.secondaryContainer) {
                Box(contentAlignment=Alignment.Center){
                    Icon(glyph,null,tint=MaterialTheme.colorScheme.onSecondaryContainer,modifier=Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(label,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                if(detail.isNotBlank()) Note(detail)
            }
            end()
        }
    }
}

/** Pinned above the scrolling task details so build cancellation stays reachable.
 * The companion service does not expose byte totals or safe interruption.
 */
@Composable
internal fun StudioActiveTaskControls(
    status:String, pending:PhoneBuild?, stopping:Boolean, externalStartedAt:Long?,
    modifier:Modifier=Modifier, onStop:()->Unit,
){
    Column(modifier.fillMaxWidth().testTag("studio-active-task"),verticalArrangement=Arrangement.spacedBy(4.dp)){
        BlueprintActivityStrip(true,if(stopping)"Stop requested · waiting for cleanup…" else status.ifBlank{"Task in progress"},
            tag="studio-work-activity")
        externalStartedAt?.let { started ->
            var elapsed by remember(started){mutableLongStateOf((android.os.SystemClock.elapsedRealtime()-started).coerceAtLeast(0L))}
            LaunchedEffect(started){
                while(true){
                    elapsed=(android.os.SystemClock.elapsedRealtime()-started).coerceAtLeast(0L)
                    delay(1000)
                }
            }
            Column(Modifier.fillMaxWidth().glass(radius=12).padding(horizontal=10.dp,vertical=6.dp),
                verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text("Elapsed "+manualBuildElapsedLabel(elapsed),Modifier.testTag("studio-external-elapsed"),
                    style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.secondary)
                Note("External service · download total and safe pause/resume unavailable. Wait for completion.")
            }
        }
        if(pending!=null){
            OutlinedButton(onStop,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("studio-stop-task"),enabled=!stopping){
                Icon(Icons.Filled.Stop,null,Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if(stopping)"Stopping…" else if(pending==PhoneBuild.EDITOR)"Stop copy" else "Stop build")
            }
        }
    }
}

@Composable
internal fun StudioPrimaryBuildActions(
    granted:Boolean, dirty:Boolean, onLocalBuild:(String)->Unit, onReviewPhoneBuild:(PhoneBuild)->Unit,
){
    if(granted){
        SectionHeading("Android")
        Note("Uses a temporary copy in Termux. Install the Python bridge and required tools first.")
        if(dirty)Note("Save open edits first. Builds use files on disk.")
        PhoneBuild.entries.filterNot{it==PhoneBuild.EDITOR}.forEach{ profile ->
            if(profile==PhoneBuild.FLUTTER)SectionHeading("Other projects")
            ActionRow(profile.label,when(profile){
                PhoneBuild.DEBUG->"assembleDebug"
                PhoneBuild.BUNDLE->"bundleDebug"
                PhoneBuild.REACT->"npm ci · android/gradlew assembleDebug"
                else->""
            },{onReviewPhoneBuild(profile)}){Icon(Icons.Filled.PlayArrow,"Run "+profile.label)}
        }
    }else{
        SectionHeading("In-app Gradle")
        ActionRow("Debug APK",":app:assembleDebug",{onLocalBuild(":app:assembleDebug")})
        ActionRow("Release APK",":app:assembleRelease",{onLocalBuild(":app:assembleRelease")})
        Note("Requires a Gradle wrapper and compatible JDK and Android SDK in AstraCode. Release signing uses your project configuration.")
    }
}

/** The companion's package database may not have been checked. Never present
 * an unknown group as missing or turn an "Installed" indicator into a silent
 * install action. The full card opens the existing explicit review.
 */
private fun externalPackageNames(group:PackageGroup)=group.packages.split(' ').filter{it.isNotBlank()}
private fun externalPackageCount(group:PackageGroup,observed:Set<String>?):Int?=
    observed?.let{present->externalPackageNames(group).count{it in present}}

@Composable
internal fun ExternalToolPackageRow(group:PackageGroup,observed:Set<String>?,onReview:()->Unit){
    val expected=externalPackageNames(group).size
    val count=externalPackageCount(group,observed)
    val all=count==expected
    Surface(onClick=onReview,modifier=Modifier.fillMaxWidth().glass(radius=16).testTag("external-package-row-"+group.label),
        shape=MaterialTheme.shapes.medium,color=androidx.compose.ui.graphics.Color.Transparent){
        Row(Modifier.fillMaxWidth().heightIn(min=72.dp).padding(12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            ToolIcon(group.label)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(group.label,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                Note(group.packages)
                Text(when{
                    count==null->"Not checked"
                    all->"Installed at last check"
                    else->"$count / $expected installed at last check"
                },style=MaterialTheme.typography.labelMedium,
                    color=if(all)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier=Modifier.testTag("external-package-status-"+group.label))
                Text(if(all)"Review install / update" else "Review install",
                    style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            }
            Icon(Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ExternalPackageReviewDialog(group:PackageGroup,observed:Set<String>?,confirm:()->Unit,dismiss:()->Unit){
    val alreadyInstalled=externalPackageCount(group,observed)==externalPackageNames(group).size
    AlertDialog(onDismissRequest=dismiss,
        title={Text(if(alreadyInstalled)"Review "+group.label+" install / update?" else "Install "+group.label+"?")},
        text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Termux will download packages and dependencies as needed. "+
                (if(group.packages=="tur-repo")"This adds the community Termux User Repository and refreshes its package metadata." else "Uses your existing repositories."))
            if(alreadyInstalled)Note("All requested packages were installed at the last check. The package manager may keep or update them; this is not a forced reinstall.")
            Note("Package command")
            SelectionContainer{Text("pkg install -y "+group.packages,fontFamily=FontFamily.Monospace)}
            Note("Follow-up command")
            SelectionContainer{Text(group.check,fontFamily=FontFamily.Monospace)}
        }},confirmButton={TextButton(confirm,Modifier.testTag("external-package-confirm")){Text("Install")}},
        dismissButton={TextButton(dismiss,Modifier.testTag("external-package-dismiss")){Text("Cancel")}})
}

@Composable
internal fun StudioPanel(
    initial: StudioPage, run: DevelopmentRun, owner: CoroutineScope, access: ChatAccess, workspaceId: String, storage: WorkspaceStorage, shelf: ExtensionShelf,
    assistant: WorkspaceAiAssistant, preferences: SharedPreferences, dirty: Boolean,
    target: CopyTarget?, onApplyCopy: (CopyChange) -> Boolean,
    diagnostics: List<BuildDiagnostic>, onProblem: (BuildDiagnostic) -> Unit,
    onBuildLog: (String) -> Unit, onOpenPlanner: () -> Unit, onAdvanced: () -> Unit, onLocalBuild: (String) -> Unit, onDismiss: () -> Unit, openShell: () -> Unit,initialGitDiff:AstraLink.GitDiff?=null,openProShell:()->Unit=openShell,
    gitMutationGate:GitProMutationGate?=null,gitMutationBusy:Boolean=false,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val experience=rememberAstraExperience()
    var page by remember(initial) { mutableStateOf(coreStudioPage(initial,experience)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var pending by remember { mutableStateOf<PhoneBuild?>(null) }
    var stopping by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf<PackageGroup?>(null) }
    var externalInstall by remember { mutableStateOf<PackageGroup?>(null) }
    var externalStarted by remember{mutableLongStateOf(0)}
    var packages by remember { mutableStateOf<Set<String>?>(null) }
    var status by remember { mutableStateOf("") }
    var logs by remember { mutableStateOf("") }
    LaunchedEffect(experience.disabled,job,page,gitMutationBusy){
        if(coreStudioPage(page,experience)!=page&&job==null&&!gitMutationBusy){page=StudioPage.BUILD;status="This optional panel is not enabled"}
    }
    val exportKey = "last_editor_copy_$workspaceId"
    var exported by remember(workspaceId) { mutableStateOf(preferences.getString(exportKey, null)) }
    val history = remember(workspaceId) { BuildHistory(context, workspaceId) }
    val artifact = remember(history.records) { history.recentArtifact() }
    var granted by remember { mutableStateOf(PhoneRuntime.installed(context) && PhoneRuntime.granted(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        PhoneRuntime.enableCompanion(context, it)
        granted = it
        packages = null
        if (!it) status = "Enable Termux command permission in Android settings."
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = artifact
        if (uri != null && file != null) {
            status = "Exporting last successful "+file.extension.uppercase()+"…"
            logs = ""
            job = scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out ->
                            file.inputStream().use { check(it.copyTo(out) == file.length()) }
                        }
                    }
                    status = "Exported debug ${file.extension.uppercase()}"
                } catch (e: Exception) { status = e.message ?: "Export failed" }
                finally { job = null }
            }
        }
    }

    Dialog(onDismissRequest = { if (job == null && !gitMutationBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) { Sky(Modifier.fillMaxWidth().height(114.dp)) }
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    IconButton(onDismiss,enabled=job==null&&!gitMutationBusy){Icon(Icons.Filled.ArrowBack,"Back to workspace")}
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                        Text("AstraCode",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(page.title,style=MaterialTheme.typography.titleLarge)
                    }
                    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier=Modifier.size(40.dp)){
                        Box(contentAlignment=Alignment.Center){AstraMark(Modifier.size(24.dp))}
                    }
                }
                if(page in setOf(StudioPage.BUILD,StudioPage.TOOLS,StudioPage.PREVIEW)){
                    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf(StudioPage.BUILD,StudioPage.TOOLS,StudioPage.PREVIEW)
                            .filter{experienceStudioAllowed(it,experience)}.forEach{target->
                                FilterChip(page==target,{page=target;status="";logs=""},{Text(target.title)},
                                    enabled=job==null&&!gitMutationBusy&&!run.active,modifier=Modifier.testTag("studio-${target.name}"))
                            }
                    }
                }
                if(job!=null){
                    StudioActiveTaskControls(status,pending,stopping,externalStarted.takeIf{externalInstall!=null},
                        Modifier.padding(horizontal=10.dp)){
                        if(!stopping){
                            stopping=true
                            job?.cancel()
                        }
                    }
                }else{
                    BlueprintActivityStrip(run.active && page !in setOf(StudioPage.WORKBENCH,StudioPage.AUTO,StudioPage.SOURCE),
                        "Workspace task in progress",Modifier.padding(horizontal=10.dp),tag="studio-work-activity")
                }
                if (!experienceStudioAllowed(page,experience) && !gitMutationBusy) {
                    Note("Optional studio disabled in Experience settings.")
                } else if (page == StudioPage.PREVIEW) {
                    var android by remember { mutableStateOf(false) }
                    Row(Modifier.padding(horizontal = 16.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!android,{ android = false },{ Text("Web") })
                        FilterChip(android,{ android = true },{ Text("Built app") })
                    }
                    if (android) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        BuiltAppPreview(storage,artifact,true)
                    } else WorkspacePreview(storage,run,owner)
                } else key(page) {
                    val pageScroll=rememberScrollState()
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(pageScroll).padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (page !in setOf(StudioPage.BUILD, StudioPage.WORKBENCH, StudioPage.EXTENSIONS, StudioPage.GIT) && job == null) {
                            ActionRow("Built-in Termux terminal", "Interactive shell inside AstraCode", openShell)
                            if (page == StudioPage.TOOLS && PhoneRuntime.installed(context)) {
                                Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                                    Text("Allow separate Termux app for external toolchains", Modifier.weight(1f))
                                    Switch(granted, { enable ->
                                        if (enable) permission.launch(RUN_PERMISSION)
                                        else { PhoneRuntime.enableCompanion(context, false); granted = false; packages = null }
                                    })
                                }
                            }
                        }
                        if(job==null&&status.isNotBlank()) Column(Modifier.fillMaxWidth().glass(radius=16).padding(12.dp),
                            verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text("Last task",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.secondary)
                            Text(status,style=MaterialTheme.typography.bodyMedium)
                        }
                        if (page == StudioPage.BUILD && job == null) BuildProblems(diagnostics, onProblem)
                        if (logs.isNotBlank()) {
                            val scroll = rememberScrollState()
                            LaunchedEffect(logs) { scroll.scrollTo(scroll.maxValue) }
                            Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerLowest) {
                                Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        Icon(Icons.Outlined.Terminal,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.secondary)
                                        Text("Task output",style=MaterialTheme.typography.titleSmall)
                                    }
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                                    SelectionContainer {
                                        Text(logs,Modifier.fillMaxWidth().heightIn(max=270.dp).verticalScroll(scroll),
                                            fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (job == null) when (page) {
                            StudioPage.SOURCE -> ProjectWorkshop(run,owner,access,true)
                            StudioPage.BUILD -> {
                                StudioPrimaryBuildActions(granted,dirty,onLocalBuild){ profile ->
                                    if(granted)pending=profile else page=StudioPage.TOOLS
                                }
                                SectionHeading("Artifacts & release")
                                BuiltAppPreview(storage,artifact)
                                ReleasePanel(run,owner,access)
                                ReleaseDesk(run,owner)
                                val binary=artifact
                                if(binary!=null){
                                    Button({save.launch("app-debug."+binary.extension)},Modifier.fillMaxWidth()){
                                        Text("Export last successful "+binary.extension.uppercase())
                                    }
                                }
                                SectionHeading("Build tools")
                                ActionRow("Built-in Termux terminal","Interactive shell inside AstraCode",openShell)
                                BuildWorkspace(run,owner,false)
                                BuildHistorySection(history)
                                TextButton(onAdvanced) { Text("App runtime & custom Gradle tasks") }
                                CoreLocalBuildTools(run,owner,access,toolchain=false) { page=StudioPage.SOURCE }
                            }
                            StudioPage.TOOLS -> {
                                // One shared transfer card, visible even with SDK or other tool managers collapsed.
                                ManagedToolTransferPanel()
                                CoreLocalBuildTools(run,owner,access,toolchain=true) { page=StudioPage.SOURCE }
                                BuildWorkspace(run,owner,true)
                                BundledTools(!run.active&&job==null)
                                if (granted) {
                                    SectionHeading("Optional external toolchains")
                                    Note("The interactive terminal above works offline. Third-party runtimes and vendor CLIs below require the separate Termux package service.")
                                    if (granted) TextButton({
                                        status = "Checking installed packages…"
                                        packages = null
                                        logs = ""
                                        job = scope.launch {
                                            try {
                                                packages = PhoneRuntime.installedPackages(context)
                                                status = ""
                                            } catch (e: Exception) { status = e.message ?: "Package check failed" }
                                            finally { job = null }
                                        }
                                    }) { Text("Check installed packages") }
                                    SectionHeading("Packages")
                                    Note("Uses your configured package repositories. Android SDK and Flutter need compatible ARM64 packages. For code-server, install the Termux User Repository first.")
                                    Note("Status comes from the last package database check, not a compiler or build test. Check installed packages to refresh.")
                                    PhoneRuntime.packages.forEach { group ->
                                        ExternalToolPackageRow(group,packages){installing=group}
                                    }
                                    ActionRow("Android & Flutter setup", "TermuxVoid package guide", {
                                        runCatching { context.openBrowser("https://github.com/termuxvoid/flutter-termux/blob/main/BUILDING_APPS.md") }
                                            .onFailure { status = it.message.orEmpty() }
                                    })
                                }
                            }
                            StudioPage.AGENTS -> {
                                Button(onOpenPlanner, Modifier.fillMaxWidth()) { Text("Plan a workspace change") }
                                WorkspaceAgentDashboard(run)
                                AgentPanel(workspaceId, preferences, shelf, access)
                                WorkerSettings(preferences, assistant)
                                AgentHistory(workspaceId)
                                if (granted) {
                                    SectionHeading("External CLI accounts")
                                    CliAccounts(preferences)
                                }
                            }
                            StudioPage.EXTENSIONS -> {
                                Exchange(shelf)
                                ExtensionsPanel(shelf)
                                if (granted) {
                                    if (dirty) Note("Save edits before copying the project.")
                                    ExtensionHost(exported, storage, target, onApplyCopy, onCopy = {
                                        if (granted) pending = PhoneBuild.EDITOR else page = StudioPage.TOOLS
                                    })
                                }
                            }
                            StudioPage.GIT -> SourceControl(storage, dirty, initialGitDiff,gitMutationGate,mutationBusy=gitMutationBusy)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
    installing?.let { group ->
        ExternalPackageReviewDialog(group,packages,confirm={
            installing = null
            packages = null
            externalInstall = group
            externalStarted=android.os.SystemClock.elapsedRealtime()
            status = "Installing " + group.label
            logs = ""
            job = scope.launch {
                try {
                    logs = PhoneRuntime.install(context, group)
                    status = group.label + " ready"
                } catch (e: Exception) { status = e.message ?: "Installation failed" }
                finally { externalInstall=null;job = null }
            }
        },dismiss={installing=null})
    }
    pending?.takeIf { job == null }?.let { profile ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Run " + profile.label + "?") },
            text = { Text(if (profile == PhoneBuild.EDITOR) {
                "This saves a separate copy of the project in Termux. Extensions can access files and the network. You can review individual text edits before bringing them back."
            } else "This copies saved project files into Termux. Build scripts can access its files, credentials and network. Only run trusted projects. The temporary copy is removed after the build.") },
            confirmButton = { TextButton({
                stopping=false
                status = "Running " + profile.label
                logs = ""
                job = scope.launch {
                    val record = if (profile == PhoneBuild.EDITOR) null else history.start(profile)
                    var outputFile: File? = null
                    var outcome = "Failed"
                    val recent = StringBuilder()
                    val signals = Channel<Unit>(Channel.CONFLATED)
                    val publisher = launch {
                        collectPhoneBuildLogUpdates(signals,
                            snapshot = { synchronized(recent) { recent.toString() } },
                            publish = { logs = it })
                    }
                    try {
                        var destination: String? = null
                        outputFile = com.astracode.connectors.AstraOfflineNetwork.beginExternal().use {
                            assembleOnPhone(context, storage, profile, { destination = it }) { chunk ->
                            synchronized(recent) {
                                recent.append(chunk)
                                if (recent.length > 32_768) recent.delete(0, recent.length - 24_576)
                            }
                            signals.trySend(Unit)
                            }
                        }
                        destination?.let {
                            val old = exported
                            exported = it
                            if (old != null && old != it) {
                                runCatching { EditorCopyIndex.indexFile(context.cacheDir, old).delete() }
                            }
                            preferences.edit().putString(exportKey, it).apply()
                        }
                        outcome = "Completed"
                        status = profile.label + " completed"
                    } catch (cancelled: CancellationException) {
                        outcome = "Stopped"
                        status = profile.label + " stopped"
                    }
                    catch (e: Exception) { status = AiSecretRedactor.redact(e.message ?: "Build failed").content }
                    finally {
                        // No delayed publisher may overwrite the final or next build's logs.
                        signals.close()
                        publisher.cancel()
                        logs = plainPhoneBuildLog(synchronized(recent) { recent.toString() })
                        if (record != null) {
                            history.finish(record, outcome, outputFile)
                            onBuildLog(logs)
                            notifyBuildFinished(context, profile, outcome)
                        }
                        pending = null
                        stopping=false
                        job = null
                    }
                }
            }) { Text(if (profile == PhoneBuild.EDITOR) "Copy" else "Run build") } },
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } })
    }
}

internal fun configuredWorkers(prefs: SharedPreferences): List<AiWorker> =
    (0 until 4).mapNotNull { index ->
        val provider = AiProvider.entries.firstOrNull { it.id == prefs.getString("worker_provider_$index", null) }
            ?: return@mapNotNull null
        val role = prefs.getString("worker_role_$index", null).orEmpty()
        val model = prefs.getString("worker_model_$index", null).orEmpty()
        val base = prefs.getString("base_url_" + provider.id, null).orEmpty()
        runCatching { AiWorker(role, provider, model, base) }.getOrNull()
    }

@Composable
private fun WorkerSettings(prefs: SharedPreferences, assistant: WorkspaceAiAssistant) {
    val scope=rememberCoroutineScope()
    var team by remember { mutableStateOf(configuredWorkers(prefs)) }
    var checking by remember{mutableStateOf(false)}
    val modelRevision by rememberCredentialDisplayEpoch(assistant)
    var modelSafety by remember(team,modelRevision){mutableStateOf<Map<AiWorker,Boolean>>(emptyMap())}
    LaunchedEffect(team,modelRevision){
        val checkedRevision=modelRevision
        if(checkedRevision.changing)return@LaunchedEffect
        val rows=team
        val result=withContext(Dispatchers.IO){rows.associateWith{assistant.providerModelIdIsSafe(it.provider,it.model,it.baseUrl)}}
        if(assistant.modelSafetyDisplayEpoch()==checkedRevision)modelSafety=result
    }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Int?>(null) }
    val available by rememberConnections(assistant, adding)
    val choices = available.orEmpty()
    var provider by remember(choices) { mutableStateOf(choices.firstOrNull() ?: AiProvider.OPENAI) }
    var model by remember(provider){mutableStateOf("")}
    var modelTouched by remember(provider){mutableStateOf(false)}
    var prefillSafe by remember(provider,adding,modelRevision){mutableStateOf(false)}
    LaunchedEffect(provider,adding,modelRevision){
        val checkedRevision=modelRevision
        if(adding&&!checkedRevision.changing){
            val target=provider
            val saved=prefs.getString("model_"+target.id,"").orEmpty()
            val base=prefs.getString("base_url_"+target.id,"").orEmpty()
            val valid=saved.isBlank()||withContext(Dispatchers.IO){assistant.providerModelIdIsSafe(target,saved,base)}
            if(provider==target&&adding&&!modelTouched&&assistant.modelSafetyDisplayEpoch()==checkedRevision){model=if(valid)saved else "";prefillSafe=valid}
        }
    }
    val visibleModel=if(modelTouched||prefillSafe)model else ""
    var role by remember(team) { mutableStateOf(listOf("Developer", "Test engineer", "Reviewer", "Maintainer", "").get(team.size)) }
    var message by remember { mutableStateOf("") }
    fun update(next: List<AiWorker>) {
        val edit = prefs.edit()
        repeat(4) { index ->
            edit.putString("worker_provider_$index", next.getOrNull(index)?.provider?.id)
            edit.putString("worker_role_$index", next.getOrNull(index)?.role)
            edit.putString("worker_model_$index", next.getOrNull(index)?.model)
            edit.remove("worker_url_$index")
        }
        edit.apply()
        team = next
    }
    SectionHeading("Workspace team")
    Note("In team mode, tasks go to these models in order. Extra tasks use the lead model. Workers receive their assigned files for review.")
    team.forEachIndexed { index, worker ->
        val safe=modelSafety[worker]
        val label=if(safe==true)worker.model else if(safe==null)"Checking model ID…" else "Model ID hidden; remove or reconfigure"
        ActionRow(worker.role, worker.provider.displayName + " · " + label, { if(!checking)removing = index }) {
            IconButton({ removing = index },enabled=!checking) { Icon(Icons.Filled.RemoveCircleOutline, "Remove " + worker.role) }
        }
    }
    removing?.let { index ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove " + team[index].role + "?") },
            confirmButton = { TextButton({ removing = null; update(team.filterIndexed { i, _ -> i != index }) }) { Text("Remove") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
    }
    if (!adding && team.size < 4) OutlinedButton({ adding = true },enabled=!checking) { Text("Add worker") }
    if (adding) {
        if (available == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (choices.isEmpty()) Note("Connect a provider in Chat first.")
        else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { option -> FilterChip(provider == option, { provider = option }, { Text(option.displayName) },enabled=!checking) }
            }
            OutlinedTextField(role, { role = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Role") }, singleLine = true,enabled=!checking)
            OutlinedTextField(visibleModel, { model = it.take(256);modelTouched=true }, Modifier.fillMaxWidth(), label = { Text("Model ID") }, singleLine = true,enabled=!checking)
            if (message.isNotEmpty()) Note(message)
            Button({
                val chosenProvider=provider;val chosenModel=visibleModel.trim();val chosenRole=role.trim()
                val base = prefs.getString("base_url_" + chosenProvider.id, "").orEmpty()
                val prior=team.toList()
                checking=true;message=""
                scope.launch{
                    try{
                        val valid=withContext(Dispatchers.IO){
                            assistant.providerModelIdIsSafe(chosenProvider,chosenModel,base)&&
                                prior.all{assistant.providerModelIdIsSafe(it.provider,it.model,it.baseUrl)}
                        }
                        val sameBase=!chosenProvider.customEndpoint||runCatching{
                            providerEndpointIdentity(chosenProvider,base)==providerEndpointIdentity(chosenProvider,prefs.getString("base_url_"+chosenProvider.id,"").orEmpty())
                        }.getOrDefault(false)
                        if(!valid)message="Enter an exact model ID without API key or endpoint data. Remove any hidden invalid worker before adding another."
                        else if(!sameBase||team!=prior)message="The configured team or endpoint changed. Review it again."
                        else{
                            val worker=runCatching{AiWorker(chosenRole,chosenProvider,chosenModel,base)}.getOrNull()
                            if(worker==null)message="Choose a valid role, model and HTTPS endpoint."
                            else{update(prior+worker);adding=false}
                        }
                    }finally{checking=false}
                }
            }, enabled = visibleModel.isNotBlank() && role.isNotBlank()&&!checking&&!modelRevision.changing) { Text(if(checking)"Checking model…" else "Add to team") }
        }
        TextButton({ adding = false },enabled=!checking) { Text("Cancel") }
    }
}

@Composable
internal fun CliAccounts(prefs: SharedPreferences, selected: LocalAgent? = null, onModel: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    var linux by remember { mutableStateOf(prefs.getBoolean("cli_debian", false)) }
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<AccountAction?>(null) }
    fun launch(agent: LocalAgent, action: AccountAction) {
        runCatching { PhoneRuntime.account(context, agent, action, linux) }
            .onFailure { message = it.message ?: "Could not start CLI" }
    }
    if (!PhoneRuntime.installed(context) || !PhoneRuntime.granted(context)) {
        Note("This vendor CLI needs an external runtime. Choose an API model to stay inside AstraCode.")
        return
    }
    Note("Install the vendor CLI in Termux or Debian first. Account credentials stay with the CLI.")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Use proot-distro Debian", Modifier.weight(1f))
        Switch(linux, { linux = it; prefs.edit().putBoolean("cli_debian", it).apply() })
    }
    if (linux && (selected == null || selected == LocalAgent.ANTIGRAVITY)) AgentInstaller()
    LocalAgent.entries.filter { selected == null || selected == it }.forEach { agent ->
        ActionRow(agent.title, agent.command, { launch(agent, AccountAction.SIGN_IN) }) {
            Text(if (agent == LocalAgent.DSH) "Set up" else "Sign in", color = MaterialTheme.colorScheme.primary)
        }
        if (agent == LocalAgent.ANTIGRAVITY) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ confirm = AccountAction.SWITCH }) { Text("Switch account") }
                TextButton({ launch(agent, AccountAction.STATUS) }) { Text("Status") }
                TextButton({ confirm = AccountAction.SIGN_OUT }) { Text("Sign out") }
            }
            AntigravityInfo(linux, onModel)
            TextButton({
                runCatching { context.openBrowser("https://antigravity.google/docs/install/?tab=cli") }
                    .onFailure { message = it.message.orEmpty() }
            }) { Text("Antigravity setup") }
        }
    }
    if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
    confirm?.let { action ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Sign out of Antigravity?") },
            text = { Text("This signs out the current agy account in this environment." +
                if (action == AccountAction.SWITCH) " You can then sign in with another Google account." else "") },
            confirmButton = { TextButton({ confirm = null; launch(LocalAgent.ANTIGRAVITY, action) }) { Text("Continue") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

@Composable
private fun BundledTools(allowInstall:Boolean) {
    val context = LocalContext.current
    val runtime = remember { runCatching { TermuxShell.get(context) } }
    val shell = runtime.getOrNull()
    if (shell == null) {
        Note(runtime.exceptionOrNull()?.message ?: "Bundled tools unavailable")
        return
    }
    if (shell.developer) DeveloperPackages(shell,allowInstall) else {
        SectionHeading("Online native toolchains unavailable in this installation")
        Note("This APK or Android profile cannot execute newly downloaded native programs. Install the owner-signed AstraCode Direct Release APK in the primary Android profile to use OpenJDK, Gradle, Node.js, Python and other authenticated Termux packages. Bundled commands and supported local SDK archives remain usable here.")
    }
    val catalog = remember(shell) { shell.catalog().filter { it.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._+-]*")) } }
    var selected by remember { mutableStateOf(catalog.filter(shell::installed).toSet()) }
    var search by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SectionHeading("AstraCode tools · " + selected.size + " installed")
    Note("Offline Termux tools from this APK. Changes affect Bash, Quick Run and AI commands. Android utilities may still be available after removal.")
    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Find a command") })
    if (message.isNotEmpty()) Note(message)
    pending?.let { OpaqueToolProgress("Changing "+it,"Using tools already in the signed APK. No download; this local operation cannot be paused.") }
    for (name in catalog.filter { it.contains(search, ignoreCase = true) }) {
        val installed = name in selected
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            ToolIcon(name)
            Text(name,Modifier.weight(1f),fontFamily = FontFamily.Monospace)
            if (name == "bash" || name == "sh") Text("Required")
            else TextButton({
                pending = name
                scope.launch {
                    try {
                        val op = if (installed) "uninstall" else "install"
                        val result = withContext(Dispatchers.IO) {
                            shell.runner(shell.tmp).execute("pkg $op $name")
                        }
                        selected = catalog.filter(shell::installed).toSet()
                        message = if (result.succeeded && (name in selected) != installed)
                            (if (installed) "Removed " else "Installed ") + name
                        else result.standardError.ifBlank { "Could not change $name" }
                    } catch (e: Exception) { message = e.message ?: "Package operation failed" }
                    finally { pending = null }
                }
            }, enabled = pending == null) {
                Text(if (pending == name) "Working…" else if (installed) "Remove" else "Install")
            }
        }
    }
}

@Composable
private fun DeveloperPackages(shell:TermuxShell,allowInstall:Boolean){
    val context=LocalContext.current
    var name by remember{mutableStateOf("openjdk-17")}
    var confirm by remember{mutableStateOf<ToolTransferSpec?>(null)}
    var notice by remember{mutableStateOf("")}
    LaunchedEffect(context){ToolTransfers.initialize(context)}
    SectionHeading("Install packages")
    val offline=AstraOfflineNetwork.enabled
    val ready=allowInstall&&shell.developer&&!offline&&ToolTransfers.canStartApt()
    if(ToolTransfers.state?.recoveryRequired==true)Note("Review the previous native installation using Inspect package state below before another APT install.")
    else if(offline)Note("AstraOffline is on. Disable it explicitly in Settings before downloading new packages; installed tools remain available.")
    else if(!allowInstall)Note("Finish the running project task before installing new tools.")
    else if(!ToolTransfers.canStartApt())Note("Finish, resume or cancel the existing transfer first.")
    if(notice.isNotBlank())Note(notice)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        for(pkg in listOf("openjdk-17","openjdk-21","git","python","make","nodejs-lts","gradle")){
            FilterChip(selected=name==pkg,onClick={name=pkg},label={Text(pkg)})
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        ToolIcon(name)
        OutlinedTextField(name,{name=it.trim().take(66)},Modifier.weight(1f),singleLine=true,label={Text("Package name")})
        Button({confirm=ToolTransferSpec.apt(listOf(name))},
            enabled=ready&&ToolTransferSpec.validPackage(name)){Text("Install")}
    }
    Note("Acquire from the configured authenticated APT repository before installing. Pause and cancel are available during the download stage only. Returning to Chat does not automatically cancel the download.")
    SectionHeading("Toolchains")
    // Android SDK is not a generic native package: the reviewed pinned
    // platform/build-tools archives are installed in the SDK manager above.
    Note("Android SDK 36: use the Android SDK 36 manager above to download and restore the platform and build-tools archives. Android tools below installs compatible native AAPT2 and signing utilities.")
    for(group in PhoneRuntime.packages.filterNot{it.packages=="android-sdk"}){
        Row(Modifier.fillMaxWidth().glass(radius=8).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            ToolIcon(group.label)
            Column(Modifier.weight(1f)){Text(group.label,fontWeight=FontWeight.Medium);Note(group.packages)}
            IconButton({confirm=ToolTransferSpec.apt(group.packages.split(' '))},enabled=ready){
                Icon(Icons.Filled.Download,"Download "+group.label)
            }
        }
    }
    ToolArtworkCredits()
    confirm?.let{spec->
        AlertDialog(onDismissRequest={confirm=null},title={Text("Install "+spec.label+"?")},
            text={Column{
                Note("Download "+spec.packages.joinToString(", ")+" and its dependencies from the configured signed Termux repository. Installer scripts run with AstraCode's access to your files. Large packages can use hundreds of MB.")
                if("tur-repo" in spec.packages)Note("This adds the community Termux User Repository as a package source.")
                Note("First acquire verified archives; then install without downloading more packages. You may pause or cancel the acquisition. Installation cannot be paused safely.")
            }},
            confirmButton={TextButton({
                confirm=null
                notice=if(allowInstall&&shell.developer&&ToolTransfers.start(context,spec))""
                    else "Installation not started. Check AstraOffline, earlier transfers and package-state inspection, then review again."
            }){Text("Install")}},
            dismissButton={TextButton({confirm=null}){Text("Cancel")}})
    }
}
