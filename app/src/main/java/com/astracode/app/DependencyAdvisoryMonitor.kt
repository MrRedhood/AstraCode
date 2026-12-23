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
    val idle=run.loaded && !run.active && !run.pending
    LaunchedEffect(run.workspace,run.loaded) {
        if(!run.loaded) return@LaunchedEffect
        try {
            watch=withContext(Dispatchers.IO) { AdvisoryWatch.decode(run.records.read("dependency-advisory-watch")) }
            loadError=false
        } catch(cancelled: CancellationException) { throw cancelled }
        catch(_: Exception) { loadError=true; watch=null }
    }
    LaunchedEffect(run.workspace,watch?.approved,watch?.paused,idle) {
        if(!idle) return@LaunchedEffect
        while(isActive) {
            val current=watch ?: break
            if(current.paused) break
            val now=System.currentTimeMillis()
            if(current.due(now)) {
                checking=true
                try {
                    val updated=try {
                        val coordinates=withContext(Dispatchers.IO) { advisoryCoordinates(dependencies(projectSources(run.storage))) }
                        checkAdvisoryScope(current,coordinates,now) { uses ->
                            runInterruptible(Dispatchers.IO) { advisoryReport(uses) }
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
    Note("Opt in to a daily OSV check of the exact fixed direct Maven package versions you approve. Runs only while this project is open in Develop and idle; reopening resumes due checks. Internet is required for OSV, no AI key. No source, paths, dynamic/catalog/transitive dependencies or credentials are sent. If the eligible package list changes, requests pause until you renew approval.")
    if(loadError) Note("Saved watch could not be read or written; automatic requests are stopped.")
    if(saved!=null) {
        Note(saved.status+" · "+saved.approved.size+" approved coordinates")
        if(saved.lastAttempt>0) Note("Last attempted · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.lastAttempt)))
        if(saved.lastSuccess>0) Note("Last completed response · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved.lastSuccess)))
        if(saved.report.isNotBlank()) SelectionContainer {
            Text(saved.report,Modifier.fillMaxWidth().heightIn(max=200.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
        }
    }
    OutlinedButton({
        run.launch(owner,"Authorize dependency advisory watch") {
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
    },enabled=idle && !checking) { Text(if(saved==null) "Review and enable advisory watch" else "Renew approved coordinates") }
    if(saved!=null || loadError) OutlinedButton({
        run.launch(owner,"Disable advisory watch") {
            withContext(Dispatchers.IO) { records.save("dependency-advisory-watch",emptyMap()) }
            watch=null;loadError=false
        }
    },enabled=idle && !checking) { Text("Disable and erase saved watch") }
    if(checking) Note("Checking approved coordinates…")
}
