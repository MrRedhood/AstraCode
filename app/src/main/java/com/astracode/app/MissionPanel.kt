package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.io.File
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MissionPanel(run: DevelopmentRun, owner: CoroutineScope, access: ChatAccess) {
    val state = run.mission
    val spec = run.missionSpec
    val context = LocalContext.current
    val idle = run.loaded && !run.active && !run.pending
    val pending = state != null && state.phase != MissionPhase.DONE
    var expanded by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    var visualBaseline by remember(run.workspace){mutableStateOf<DeviceVisualSample?>(null)}
    LaunchedEffect(run.workspace,spec.device,idle){if(spec.device && idle)try{visualBaseline=run.readDeviceVisualBaseline()}catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}catch(_:Exception){visualBaseline=null}}
    @Composable fun option(text: String,value: Boolean,change: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(value,change,enabled = idle)
            Text(text,style = MaterialTheme.typography.bodyMedium)
        }
    }
    SectionHeading("Mission")
    var allocation by remember(run.workspace){mutableStateOf<AgentResourceAllocation?>(null)}
    LaunchedEffect(run.workspace,run.parallel,run.active){
        allocation=withContext(Dispatchers.IO){runCatching{adaptiveAgentAllocation(run.parallel.coerceIn(1,4),observeAgentResources(run.app))}.getOrNull()}
    }
    allocation?.let{Note("Resource scheduler · up to "+it.concurrent+" of "+run.parallel+" configured concurrent workers · "+it.reason+". Reassessed per dependency wave; Android OS resources are not exclusively reserved.")}
    if (state != null) {
        val verified = missionCompletionVerified(state)
        val label = missionPanelLabel(state,run.missionRunning)
        Surface(shape = MaterialTheme.shapes.medium,color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(14.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$label · ${state.spec.target.title}",style = MaterialTheme.typography.titleMedium)
                Text(state.request.take(300),maxLines = 4)
                LinearProgressIndicator(progress = { state.phase.ordinal.toFloat()/MissionPhase.DONE.ordinal },modifier = Modifier.fillMaxWidth())
                Note("Pass ${state.pass+1} · ${state.calls} model calls · ${state.commands} commands · ≈${state.tokens} text tokens")
                if(run.missionRunning)Text("Current stage: "+state.phase.title)
                MissionAssignmentGraphPanel(state,run.missionRunning)
                if (verified && run.missionVerifiedAt != null) VerifiedOperationBadge("Mission checks completed")
                Column(Modifier.testTag("mission-verified-checks")) {
                    Text("Verification evidence",style = MaterialTheme.typography.labelLarge)
                    val coverage = state.verificationCoverage()
                    Note("Evidence coverage · " + coverage.label)
                    if (coverage.missing.isNotEmpty()) Note("Not verified: " + coverage.missing.joinToString(", "))
                    Note("Coverage reflects recorded checks, not certainty about every code change.")
                    state.verificationLabels().forEach { Note(it) }
                    if(state.spec.allowFailover)Note("Provider fallback attempts reserved · ${state.failovers}/$MAX_MISSION_FALLBACKS")
                    if(state.spec.consensusReview) {
                        SectionHeading("Independent reviewer opinions")
                        if(state.consensusReviews.isEmpty()) Note("No paired reviewer results yet.")
                        state.consensusReviews.forEach { row -> Note("${row.label} · ${row.verdict.name}\n${row.evidence}") }
                        Note("Agreement is not proof of behavior. Review routes are distinct from recorded implementation routes.")
                    }
                    if (state.requirements.isNotEmpty()) {
                        SectionHeading("Acceptance requirements")
                        val independentlyPassed = state.requirements.count { it.result == RequirementResult.PASSED }
                        Note("$independentlyPassed of ${state.requirements.size} independently supported · saved result at verification time")
                        state.requirements.forEach { row ->
                            Note("${row.result.name.replace('_',' ')} · ${row.criterion}\n${row.detail}")
                        }
                    } else if (state.spec.criteria.isNotBlank()) Note("No independent per-requirement results recorded.")
                    MissionReviewChecklistPanel(state)
                }
                SelectionContainer {
                    Text(state.evidence.takeLast(if (expanded) 48 else 2).joinToString("\n\n"),style = MaterialTheme.typography.bodySmall)
                }
                if (state.evidence.size > 2) TextButton({ expanded = !expanded }) { Text(if (expanded) "Collapse" else "Show evidence") }
                if (verified && state.spec.android) {
                    Note("Preview or export the verified debug output here. Release signing is separate.")
                    state.artifacts.forEach { (path,sha) -> key(path,sha) {
                        ArtifactExport(run,owner,path,sha,idle)
                    } }
                }
                if (pending && !run.active) {
                    Note(if(state.usageJournalRequired)
                        "Resume uses the saved goal, target, tool settings and durable remaining request and command budgets. Unknown interrupted output is counted conservatively; not provider billing. Review interrupted commands first."
                    else "This older interrupted mission lacks a durable request budget journal. Review current files, discard its queue, and start a fresh mission; files already written remain.")
                    Row {
                        Button({ run.launch(owner,"Mission") { startMission(true) } },enabled = idle&&state.usageJournalRequired,
                            modifier = Modifier.testTag("mission-resume")) { Text("Resume") }
                        TextButton({ forget = true },enabled = idle) { Text("Discard session") }
                    }
                }
            }
        }
    }
    if (forget) AlertDialog(onDismissRequest = { forget = false },title = { Text("Discard mission?") },
        text = { Text("This clears the saved queue and staged proposals. Files already written stay in your project.") },
        confirmButton = { TextButton({
            forget = false
            run.launch(owner,"Clear mission") {
                val savedId=mission?.authorProvenanceId.orEmpty()
                withContext(Dispatchers.IO) {
                    records.save("mission",emptyMap())
                    if(validMissionAuthorProvenanceId(savedId)){
                        runCatching{records.save(missionUsageSlot(savedId),emptyMap())}
                        runCatching{records.save(missionAuthorProvenanceSlot(savedId),emptyMap())}
                    }
                }
                mission = null
            }
        }) { Text("Discard") } },dismissButton = { TextButton({ forget = false }) { Text("Keep") } })
    AutonomousModePanel(run,owner)
    if (pending || run.active) return
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GoalTarget.entries.forEach { target -> FilterChip(spec.target == target,{
            run.missionSpec = spec.copy(target = target,device = false,setup = false,journey = "",suggestChecks = false,remoteWorker="",visualBaselineSha="",visualChannelTolerance=12,visualChangedBps=200)
        },{ Text(target.title) },enabled = idle) }
    }
    if (spec.android) {
        OutlinedTextField(spec.module,{ run.missionSpec = spec.copy(module = it.take(64)) },
            label = { Text("Android module") },singleLine = true,enabled = idle)
        Note("An empty project gets a Kotlin starter. Checks require a fresh debug APK and passing JVM tests. Bundle also builds a debug AAB.")
        val candidates=remember(run.benchSettings){configuredMissionWorkers(run.benchSettings)}
        Note("Execution destination: "+if(spec.remoteBuild)BuildWorkerDestination.decode(org.json.JSONObject(spec.remoteWorker)).label else "Local Android toolchain")
        TextButton({run.missionSpec=spec.copy(remoteWorker="",setup=false)},enabled=idle&&spec.remoteBuild){Text("Use local build")}
        candidates.forEach{worker->FilterChip(spec.remoteWorker==worker.encode().toString(),{
            run.missionSpec=spec.copy(remoteWorker=worker.encode().toString(),setup=false)
        },{Text("Remote "+worker.label)},enabled=idle)}
        if(candidates.isEmpty())Note("Configure trusted SSH/container workers in Workbench → Builds to enable remote mission builds. Remote SDK/JDK/Python are preprovisioned.")
        if(spec.remoteBuild)Note("Actual worker build and tests run in a disposable reviewed snapshot. Returned APK/AAB and passing XML reports are verified locally, optional device checks still use an authorized ADB device. No automatic redispatch on uncertainty.")

    } else if (spec.target == GoalTarget.CUSTOM) Note("Uses the build and test commands below. Only run trusted scripts.")
    VoiceMissionDraftControl(enabled = idle && !pending && access.privateProject,hasDraft = run.goal.isNotBlank()) {
        run.goal = it
    }
    OutlinedTextField(spec.criteria,{ run.missionSpec = spec.copy(criteria = it.take(2000)) },modifier = Modifier.fillMaxWidth(),
        label = { Text("Acceptance criteria · optional") },maxLines = 5,enabled = idle)
    Note("One criterion per line, up to 40. Natural language requires a separate assessment for each item with a cited observed reference; model opinion is not independent proof. Deterministic checks block completion until supported: @build, @test-exit, @tests 3 (counted Android reports), @file app/src/…, @contains app/src/… | literal marker, @device-launch, @journey Expect exact label (explicit reviewed device journey), @visual (explicit pinned sampled visual baseline). File/marker checks do not prove behavior.")
    option("Capability and cost-aware API routing",spec.capabilityRouter) { run.missionSpec=spec.copy(capabilityRouter=it) }
    if(spec.capabilityRouter)Note("Before executing this mission, approve the configured API destinations and their model catalog checks. Uses verified streaming/context metadata, task output bounds and specialist role, then available reported prices. Unknown prices remain unknown. If no confirmed compatible route fits, pauses. Confirm missing capability metadata in Chat model settings.")
    option("Bounded alternate API provider on outage",spec.allowFailover) { run.missionSpec=spec.copy(allowFailover=it) }
    if(spec.allowFailover) {
        val available=run.configuredFallbackWorkers(run.route.id)
        Note("Configure worker roles Fallback or Failover on separate API providers. Fresh mission approval lists each destination. At most two alternate requests for HTTP 502/503/504; never quota, rate-limit, policy or credential errors. Available: ${available.size}.")
    }
    option("Require two independent API reviewers",spec.consensusReview) { run.missionSpec=spec.copy(consensusReview=it) }
    if(spec.consensusReview) {
        val available=run.eligibleConsensusReviewers(setOf(reviewerRouteKey(run.route.id,run.route.model)))
        Note("Reserve two of 24 model requests for distinct configured reviewer routes; both get a separately reviewed bounded diff/check excerpt with possible charges. Available: ${available.size}/2. Agreement never replaces tests.")
    }
    option("Adaptive reasoning budget",spec.adaptiveBudget) { run.missionSpec=spec.copy(adaptiveBudget=it) }
    if(spec.adaptiveBudget) {
        val proposed=initialReasoningAllowance(run.goal,spec,run.tokenLimit)
        Note("Initial ${proposed.tier.name.lowercase()} envelope: ${proposed.requestLimit} model requests / ~${proposed.tokenLimit} text tokens. Expands only as observed usage requires, up to existing 24-request and configured token limits. This is not hidden provider reasoning or a price promise.")
    }
    if (access.developer && spec.target != GoalTarget.CUSTOM && !spec.remoteBuild) {
        option(if (spec.android) "Install missing tools and accept the Android SDK license" else "Install missing tools",spec.setup) {
            run.missionSpec = spec.copy(setup = it)
        }
        if (spec.android) TextButton({ context.openBrowser("https://developer.android.com/studio#downloads") }) { Text("Review SDK license") }
    } else if (!access.developer) Note("Use the direct build for automatic package setup.")
    if (spec.android) {
        option("Test on one authorized ADB device",spec.device) { run.missionSpec = spec.copy(device = it,suggestChecks = false,visualBaselineSha=if(it)spec.visualBaselineSha else "",visualChannelTolerance=if(it)spec.visualChannelTolerance else 12,visualChangedBps=if(it)spec.visualChangedBps else 200) }
        if (spec.device) {
            Note("AstraCode asks before installing or tapping. Use a test account and allow enough commands for each step.")
            option("Ask the reviewer to propose screen checks",spec.suggestChecks) {
                run.missionSpec = spec.copy(suggestChecks = it,journey = "")
            }
            if (!spec.suggestChecks) Note("Leave blank for a launch check or add one step per line and end with Expect.")
            if (!spec.suggestChecks) OutlinedTextField(spec.journey,{ run.missionSpec = spec.copy(journey = it.take(1000)) },
                label = { Text("Screen checks") },placeholder = { Text("Tap Settings\nExpect Preferences") },minLines = 2,enabled = idle)
            val pinned=visualBaseline
            if(pinned!=null || spec.visualBaselineSha.isNotBlank()){
                option("Require pinned visual regression check",spec.visualBaselineSha.isNotBlank()) { enabled->
                    run.missionSpec=if(enabled&&pinned!=null)spec.copy(visualBaselineSha=pinned.sha)else spec.copy(visualBaselineSha="",visualChannelTolerance=12,visualChangedBps=200)
                }
                if(spec.visualBaselineSha.isNotBlank()){
                    if(pinned==null || pinned.sha!=spec.visualBaselineSha)Note("Selected baseline is no longer current. Disable and re-enable after pinning the reviewed screen.")
                    else Note("Pinned "+pinned.pkg+" · "+pinned.serial+" · "+pinned.width+"×"+pinned.height+" · SHA "+pinned.sha.take(16)+". Compare fresh final test screen after this mission; baseline remains unchanged.")
                    Text("Visual channel tolerance: "+spec.visualChannelTolerance+"/255")
                    Slider(spec.visualChannelTolerance.toFloat(),{run.missionSpec=spec.copy(visualChannelTolerance=it.toInt())},valueRange=0f..100f,steps=99,enabled=idle)
                    Text("Maximum changed visual sample points: "+spec.visualChangedBps/100.0+"%")
                    Slider((spec.visualChangedBps/100f),{run.missionSpec=spec.copy(visualChangedBps=it.toInt()*100)},valueRange=0f..100f,steps=99,enabled=idle)
                }
            }else Note("Pin a reviewed baseline in Workbench → Devices → Visual regression to require a real sampled screenshot comparison for this mission.")
        }
    }
    if (run.permissions.level == AccessLevel.FULL) option("Resume safe stages when reopening this trusted project",spec.resume) {
        run.missionSpec = spec.copy(resume = it)
    }
    Note("Each run uses the limits below. Model calls may cost money. Source excerpts and diagnostics go to ${run.route.label}.")
    Button({ run.launch(owner,"Mission") { startMission() } },Modifier.fillMaxWidth().testTag("mission-start"),
        enabled = idle && run.goal.isNotBlank() && access.privateProject) { Text("Start mission") }
    if (!access.privateProject) Note("Open a private project to run a mission.")
}

@Composable
private fun ArtifactExport(run: DevelopmentRun, owner: CoroutineScope, path: String, sha: String, idle: Boolean) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    var preview by remember { mutableStateOf<File?>(null) }
    DisposableEffect(preview) {
        val old = preview
        onDispose { old?.delete() }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) run.launch(owner,"Export " + path.substringAfterLast('/')) {
            check(mission?.artifacts?.get(path) == sha) { "Mission changed. Select the output again." }
            withContext(Dispatchers.IO) {
                val staged = stageVerifiedArtifact(projectRoot(), path, sha, context.cacheDir)
                try {
                    requireNotNull(resolver.openOutputStream(uri,"wt")).use { output ->
                        staged.inputStream().use { input ->
                            check(digestStream(input,output) == sha) { "File changed during export. Discard this copy." }
                        }
                    }
                } finally {
                    staged.delete()
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ save.launch(path.substringAfterLast('/')) }, enabled = idle) {
            Text("Save " + path.substringAfterLast('/'))
        }
        if (path.endsWith(".apk")) OutlinedButton(onClick = {
            run.launch(owner, "Prepare verified preview") {
                check(mission?.artifacts?.get(path) == sha) { "Mission changed. Select the output again." }
                preview = withContext(Dispatchers.IO) {
                    stageVerifiedArtifact(projectRoot(), path, sha, context.cacheDir)
                }
            }
        }, enabled = idle) { Text("Preview verified APK") }
    }
    preview?.let { source ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("Verify and run built app") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BuiltAppPreview(run.storage, source, expanded = true, onlyArtifact = true)
                }
            },
            confirmButton = { TextButton({ preview = null }) { Text("Close") } })
    }
}

internal fun missionPanelLabel(state: MissionState, live: Boolean): String = when {
    missionCompletionVerified(state) -> "Verified"
    state.phase == MissionPhase.DONE -> "Completed · review evidence"
    live -> state.phase.title
    else -> "Paused · " + state.phase.title
}
