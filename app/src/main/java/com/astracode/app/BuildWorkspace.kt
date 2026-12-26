package com.astracode.app

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.astracode.ui.theme.glass
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import kotlinx.coroutines.*

internal val environments = linkedMapOf(
    "Check environment" to """uname -m
for tool in java javac gradle aapt2 flutter dart python node npm git; do command -v "${'$'}tool" || echo "Missing ${'$'}tool"; done
echo "SDK ${'$'}ANDROID_HOME"
ls "${'$'}ANDROID_HOME/platforms" "${'$'}ANDROID_HOME/build-tools" 2>/dev/null || echo "No SDK installed"
du -sh "${'$'}GRADLE_USER_HOME" 2>/dev/null || true
df -h "${'$'}HOME" """.trim(),
    "Use installed JDK 17 offline" to selectInstalledJdkScript(17),
    "Use installed JDK 21 offline" to selectInstalledJdkScript(21),
    "Select JDK 17" to ("pkg install -y openjdk-17 && (\n"+selectInstalledJdkScript(17)+"\n)"),
    "Select JDK 21" to ("pkg install -y openjdk-21 && (\n"+selectInstalledJdkScript(21)+"\n)"),
    "Gradle" to "pkg install -y gradle && gradle --version",
    "Android SDK 36" to "pkg install -y openjdk-17 curl unzip coreutils aapt2 apksigner libc++ && astra_sdk",
    "Flutter SDK" to "pkg install -y flutter && flutter doctor -v",
    "Node.js and npm" to "pkg install -y nodejs-lts && node --version && npm --version",
    "Python virtual environment" to "pkg install -y python && python -m venv .venv && .venv/bin/python --version",
    "Android tools" to "pkg install -y android-tools && adb version",
    "Git and OpenSSH" to "pkg install -y git openssh && git --version && ssh -V",
    "Check Gradle wrapper" to "sh gradlew --version && sh gradlew --build-cache --max-workers=2 tasks"
)

@Composable
internal fun BuildWorkspace(run: DevelopmentRun, owner: CoroutineScope, tools: Boolean) {
    val context = LocalContext.current
    val hub = remember { WorkspaceHub(context) }
    val key = "workflow_" + run.workspace
    val prefs = run.prefs
    var repo by remember { mutableStateOf(prefs.getString(key,"").orEmpty()) }
    var workflow by remember { mutableStateOf(prefs.getString(key+"_file","build.yml").orEmpty()) }
    var ref by remember { mutableStateOf(prefs.getString(key+"_ref","main").orEmpty()) }
    var last by remember { mutableLongStateOf(prefs.getLong(key+"_id",0)) }
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var activeSetup by remember(run.workspace){ mutableStateOf<String?>(null) }
    var setupStarted by remember(run.workspace){mutableLongStateOf(0)}
    LaunchedEffect(run.active){if(!run.active)activeSetup=null}
    val label = if (tools) "Local environments" else "GitHub Actions fallback"
    OutlinedButton({ expanded = !expanded },Modifier.fillMaxWidth().heightIn(min=48.dp)
        .semantics { stateDescription=if(expanded)"Expanded" else "Collapsed" },
        shape=MaterialTheme.shapes.large) {
        Icon(if(tools)Icons.Outlined.Terminal else Icons.Outlined.Cloud,null,Modifier.size(20.dp))
        Text(label,Modifier.weight(1f).padding(horizontal=10.dp),style=MaterialTheme.typography.titleSmall)
        Icon(if(expanded)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
    }
    if (!expanded) return
    val idle = !run.active && run.loaded
    if (tools) {
        Column(Modifier.fillMaxWidth().glass(radius=18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("Device runtime",style=MaterialTheme.typography.titleMedium)
            Text("Android "+Build.VERSION.RELEASE,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
            Text(Build.SUPPORTED_ABIS.joinToString(),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Note("Installations use the in-app package repository. Some SDKs and native binaries depend on your CPU and available packages.")
        }
        Note("Gradle reuses the private cache. Python projects can use .venv/bin/python. SDK archive downloads resume on retry.")
        NativeBinaryScanner(run,owner)
        var inventory by remember(run.workspace) { mutableStateOf("") }
        OutlinedButton(onClick = {
            run.launch(owner,"Inspect local runtime inventory") {
                val result = command(runtimeInventoryScript())
                require(result.ok) { "Runtime inventory did not complete." }
                inventory = runtimeInventoryReport(result.text)
            }
        },enabled=idle) { Text("Inspect managed runtime inventory") }
        if (inventory.isNotBlank()) Note(inventory)
        Note("Offline JDK selection changes the shared local runtime preference, not project source. Install actions may need internet.")
        Note("The commands below are compatibility setup scripts and may include installations. For resumable managed package downloads, use Install packages in Toolchains. For pinned SDK archive downloads and restore on either release APK, use the Android SDK 36 manager above.")
        if(AstraOfflineNetwork.enabled)Note("AstraOffline is on. Installed runtime probes and JDK selections work; reconnect explicitly for downloads or wrapper setup.")
        if(ToolTransfers.state?.recoveryRequired==true)Note("Inspect the interrupted native installation in Toolchains before starting another package setup.")
        // Keep the old script entry for authorized mission compatibility, but do not
        // route manual SDK setup through a separate unmanaged shell download.
        environments.keys.filterNot{it=="Android SDK 36"}.forEach { name ->
            val localOnly=name=="Check environment"||name.startsWith("Use installed JDK")
            val enabled=idle&&(name=="Check environment"||run.latest?.invoke()?.developer==true)&&
                (localOnly||!AstraOfflineNetwork.enabled)&&
                (environments[name]?.startsWith("pkg install")!=true||ToolTransfers.canStartApt())
            Surface(onClick={confirm=name},enabled=enabled,shape=MaterialTheme.shapes.medium,
                color=MaterialTheme.colorScheme.surfaceContainerLow,
                modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(10.dp),
                    horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                    ToolIcon(name)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                        Text(name,style=MaterialTheme.typography.titleSmall)
                        Text(if(localOnly)"Installed tools only" else "Review setup command",
                            style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if(run.active)activeSetup?.let{OpaqueToolProgress("Running "+it,"This setup script does not expose aggregate download totals. An installation cannot be paused safely; managed Toolchains downloads provide pause and resume.",setupStarted)}

    } else {
        Note("Runs a dispatchable workflow on a GitHub ref. Local edits stay on this device. Push changes before building them remotely. The connected token needs Actions write access.")
        OutlinedTextField(repo,{ repo = it.trim(); last = 0 },Modifier.fillMaxWidth(),label = { Text("owner/repository") },singleLine = true,enabled = idle)
        OutlinedTextField(workflow,{ workflow = it.trim() },Modifier.fillMaxWidth(),label = { Text("Workflow file") },singleLine = true,enabled = idle)
        OutlinedTextField(ref,{ ref = it.trim() },Modifier.fillMaxWidth(),label = { Text("Branch or tag") },singleLine = true,enabled = idle)
        Button({ confirm = "Start remote build" },Modifier.fillMaxWidth().heightIn(min=48.dp),enabled = idle && ProjectClone.githubUrl(repo) != null) { Text("Start remote build") }
        if (last > 0) {
            val link = ProjectClone.githubUrl(repo)?.removeSuffix(".git") + "/actions/runs/$last"
            TextButton({ context.openBrowser(link) }) { Text("Run $last · logs and artifacts") }
            TextButton({
                run.launch(owner,"Check run") { event(withContext(Dispatchers.IO) { hub.runStatus(repo,last) }) }
            },enabled = idle) { Text("Refresh result") }
        }
    }
    if (run.active && !(tools&&activeSetup?.let{environments[it]?.startsWith("pkg install")==true}==true))
        TextButton(run::cancel) { Text(if (tools) "Stop" else "Stop monitoring") }
    if(run.active&&tools&&activeSetup?.let{environments[it]?.startsWith("pkg install")==true}==true)
        Note("Let the active package-manager transaction finish; pausing or cancelling it is not safe here.")
    Column(Modifier.fillMaxWidth().glass(radius=16).padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text("Latest result",style=MaterialTheme.typography.titleSmall)
        Text(run.status,style=MaterialTheme.typography.bodyMedium)
        run.events.lastOrNull()?.let { Note(it) }
    }
    confirm?.let { choice ->
        val script = environments[choice]
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(choice) },
            text = {
                Column {
                    if (choice == "Android SDK 36") {
                        Note("Only install if you accept Google’s Android SDK license. Downloads the platform and Linux build tools. Native utilities may require Android packages.")
                        TextButton({ context.openBrowser("https://developer.android.com/studio#downloads") }) { Text("Review SDK license") }
                    }
                    if (choice.startsWith("Use installed JDK")) Note("Changes the shared JDK selection for local projects. Only an already installed matching compiler is used; no download.")
                    Text(script ?: "$repo · $workflow · $ref\nThis may consume Actions minutes. Stopping monitoring does not cancel the GitHub run.")
                }
            },confirmButton = {
                TextButton({
                    confirm = null
                    val localOnly=choice=="Check environment"||choice.startsWith("Use installed JDK")
                    val packageSetup=script?.startsWith("pkg install")==true
                    if(tools&&script!=null&&(run.active||(!localOnly&&AstraOfflineNetwork.enabled)||
                            (choice!="Check environment"&&run.latest?.invoke()?.developer!=true)||(packageSetup&&!ToolTransfers.canStartApt()))){
                        run.status="Setup not started. Check AstraOffline, runtime capability and active tool downloads, then review again."
                        return@TextButton
                    }
                    if(tools&&script!=null){activeSetup=choice;setupStarted=android.os.SystemClock.elapsedRealtime()}
                    run.launch(owner,choice) {
                        if (script != null) {
                            val result = if(choice=="Check environment"||choice.startsWith("Use installed JDK"))command(script) else commandOnline(script)
                            check(result.ok) { "Check the command output or use the offline Toolchains manager" }
                        } else {
                            last = withContext(Dispatchers.IO) { hub.dispatch(repo,workflow,ref) }
                            prefs.edit().putString(key,repo).putString(key+"_file",workflow).putString(key+"_ref",ref)
                                .putLong(key+"_id",last).apply()
                            while (true) {
                                delay(12000)
                                val state = withContext(Dispatchers.IO) { hub.runStatus(repo,last) }
                                status = "GitHub · $state"
                                if (state !in setOf("queued","waiting","pending","requested","in_progress")) {
                                    event("GitHub run $last · $state")
                                    check(state == "success") { "GitHub returned $state" }
                                    break
                                }
                            }
                        }
                    }
                }) { Text(if (choice == "Android SDK 36") "Accept and install" else "Run") }
            },dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}
