package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** Foreground-only due checks survive reopening via encrypted state; scope never silently expands. */
@Composable
internal fun DependencyAdvisoryMonitor(run: DevelopmentRun, owner: CoroutineScope, visible: Boolean) {
    var watch by remember(run.workspace) { mutableStateOf<AdvisoryWatch?>(null) }
    var checking by remember(run.workspace) { mutableStateOf(false) }
    var loadError by remember(run.workspace) { mutableStateOf(false) }
    var resolvedModule by remember(run.workspace){mutableStateOf("app")}
    var resolvedConfiguration by remember(run.workspace){mutableStateOf("releaseRuntimeClasspath")}
    val idle=run.loaded && !run.active && !run.pending
    LaunchedEffect(run.workspace,run.loaded) {
        if(!run.loaded) return@LaunchedEffect
        try {
            watch=withContext(Dispatchers.IO) { AdvisoryWatch.decode(run.records.read("dependency-advisory-watch")) }
            watch?.resolution?.let{resolvedModule=it.module;resolvedConfiguration=it.configuration}
            loadError=false
        } catch(cancelled: CancellationException) { throw cancelled }
        catch(_: Exception) { loadError=true; watch=null }
    }
    LaunchedEffect(run.workspace,watch?.approved,watch?.resolution,watch?.paused,idle) {
        if(!idle) return@LaunchedEffect
        while(isActive) {
            if(com.astracode.connectors.AstraOfflineNetwork.enabled){delay(60_000);continue}
            val current=watch ?: break
            if(current.paused) break
            val now=System.currentTimeMillis()
            if(current.due(now)) {
                checking=true
                try {
                    val updated=try {
                        if(ChatTool.WEB !in run.enabled() || ChatTool.READ !in run.enabled())current.copy(paused=true,status="Tool permission revoked. Renew approval; nothing sent.")
                        else if(current.resolution!=null){
                            val currentSource=withContext(Dispatchers.IO){sourceFingerprint(projectSources(run.storage))}
                            checkResolvedAdvisoryScope(current,currentSource,now){uses->runInterruptible(Dispatchers.IO){advisoryReport(uses,true)}}
                        }else{
                            val coordinates=withContext(Dispatchers.IO) { advisoryCoordinates(dependencies(projectSources(run.storage))) }
                            checkAdvisoryScope(current,coordinates,now) { uses ->runInterruptible(Dispatchers.IO) { advisoryReport(uses) }}
                        }
                    } catch(cancelled: CancellationException) { throw cancelled }
                    catch(_: Exception) { current.copy(lastAttempt=now,status="Check failed; no fresh advisory result") }
                    ensureActive()
                    withContext(Dispatchers.IO) { run.records.save("dependency-advisory-watch",updated.encode()) }
                    watch=updated
                } catch(cancelled: CancellationException) { throw cancelled }
                catch(_: Exception) { loadError=true; watch=null }
                finally { checking=false }
            }
            delay(60_000)
        }
    }
    val saved=watch
    if(!visible) {
        if(saved?.paused==true || saved?.status=="Advisory results changed; review" || loadError)
            Note("Dependency advisory watch · "+(if(loadError) "Saved state unavailable" else saved?.status.orEmpty()))
        return
    }
    SectionHeading("Dependency advisory watch")
    Note("Opt in to daily OSV checks of exact approved fixed Maven versions, either declared direct dependencies or one actually observed offline resolved Gradle configuration (including supported transitive versions). Runs only while Develop is open and idle; Internet for OSV, no AI key. Only package/version coordinates, no source, paths or credentials. Scope/permission changes pause. Resolved mode watches the previously observed set; source changes require re-resolution, cache/runtime changes need manual refresh. No automatic Gradle execution.")
    if(loadError) Note("Saved watch could not be read or written; automatic requests are stopped.")
    if(saved!=null) {
        Note(saved.status+" · "+saved.approved.size+" approved coordinates")
        saved.resolution?.let{Note("Pinned observed Gradle "+it.module+" / "+it.configuration+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.observedAt))+" · report SHA "+it.reportSha.take(16)+" · not a new dependency resolution.")}
        if(saved.lastAttempt>0) Note("Last attempted · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.lastAttempt)))
        if(saved.lastSuccess>0) Note("Last completed response · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.lastSuccess)))
        if(saved.report.isNotBlank()) SelectionContainer {
            Text(saved.report,Modifier.fillMaxWidth().heightIn(max=200.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
        }
    }
    OutlinedButton({
        run.launch(owner,"Authorize dependency advisory watch") {
            require(ChatTool.READ in enabled() && ChatTool.WEB in enabled())
            val selected=withContext(Dispatchers.IO) { advisoryCoordinates(dependencies(projectSources(storage))) }
            require(selected.isNotEmpty()) { "No eligible fixed direct Maven versions to monitor." }
            val data=selected.joinToString("\n") { it.artifact+":"+it.version }
            require(data.length<=24000)
            check(gate.review("Authorize daily OSV checks?",
                "The following exact package/version values will be sent to api.osv.dev at most once daily while Develop is open. No new coordinates without renewed approval. Disable at any time here.\n\n"+data,
                "Enable watch"))
            val next=AdvisoryWatch(selected)
            withContext(Dispatchers.IO) { records.save("dependency-advisory-watch",next.encode()) }
            watch=next;loadError=false
        }
    },enabled=idle && !checking) { Text(if(saved==null) "Review and enable direct advisory watch" else "Replace with approved direct coordinates") }
    OutlinedTextField(resolvedModule,{resolvedModule=it.take(60)},label={Text("Gradle module for resolved watch")},singleLine=true,enabled=idle&&!checking)
    OutlinedTextField(resolvedConfiguration,{resolvedConfiguration=it.take(80)},label={Text("Resolved configuration")},singleLine=true,enabled=idle&&!checking)
    OutlinedButton({
        val selectedModule=resolvedModule;val selectedConfig=resolvedConfiguration
        run.launch(owner,"Resolve and authorize dependency advisory watch"){
            require(ChatTool.READ in enabled() && ChatTool.WEB in enabled() && ChatTool.TERMINAL in enabled())
            check(!dirty() && !pending)
            val root=projectRoot()
            val before=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
            val script=envScript(benchSettings)+resolvedSbomCommand(selectedModule,selectedConfig,java.io.File(root,"gradlew").isFile)
            check(gate.review("Run selected offline Gradle dependency report?",script+"\nTrusted build code may execute. Only this local report runs now; no OSV request until separate exact coordinate approval.","Resolve inventory"))
            val output=command(script,privateOutput=true);check(output.ok)
            val inventory=withContext(Dispatchers.Default){parseResolvedGradleInventory(output.text,selectedModule,selectedConfig)}
            require(withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}==before){"Project changed while resolving; repeat report."}
            val coordinates=resolvedAdvisoryCoordinates(inventory)
            val exact=coordinates.joinToString("\n"){it.artifact+":"+it.version}
            require(exact.length<=24000){"Resolved coordinate review exceeds its bound. Select a smaller configuration."}
            val pin=ResolvedAdvisoryPin(selectedModule,selectedConfig,before,contentId(output.text.toByteArray()),System.currentTimeMillis())
            check(gate.review("Authorize resolved dependency advisory watch?","Observed "+selectedModule+" / "+selectedConfig+" · report SHA "+pin.reportSha+"\n"+coordinates.size+" eligible distinct fixed coordinates, "+(inventory.components.size-coordinates.size)+" other/unsupported entries excluded.\nExact once-daily OSV request scope:\n"+exact+"\nOnly approved package/version values; no automatic Gradle rerun or expansion. Source changes pause this watch.","Replace approved watch"))
            require(withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}==before){"Source changed during review; watch not updated."}
            val next=AdvisoryWatch(coordinates,resolution=pin)
            withContext(Dispatchers.IO){records.save("dependency-advisory-watch",next.encode())}
            watch=next;loadError=false
        }
    },enabled=idle&&!checking&&resolvedModule.matches(Regex("[A-Za-z0-9_-]{1,60}"))&&resolvedConfiguration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}"))){Text("Resolve and review transitive advisory watch")}
    if(saved!=null || loadError) OutlinedButton({
        run.launch(owner,"Disable advisory watch") {
            withContext(Dispatchers.IO) { records.save("dependency-advisory-watch",emptyMap()) }
            watch=null;loadError=false
        }
    },enabled=idle && !checking) { Text("Disable and erase saved watch") }
    if(checking) Note("Checking approved coordinates…")
}
