package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray

@Composable
internal fun Bench.agentPage() {
    val library = run.shelf.library
    val context = run.app
    var tab by remember { mutableStateOf("Workflow") }
    choices(listOf("Workflow","Marketplace","Skill discovery","Interventions","Debate","Benchmarks","Memory","Timeline","Rankings","Custom tools","Plugin packages","Plugin marketplace","MCP","Local MCP server","CI monitor","Webhooks","ACP","Peer agents","Collab draft","Budget","Isolated worktrees","Dynamic team","Negotiation"),tab) { tab=it }
    when (tab) {
        "Marketplace" -> {
            SectionHeading("Agent marketplace")
            Note("Install curated recipes or share a JSON file. Imported recipes ask before running their tools until trusted in Agents. Skills must be installed separately.")
            var incoming by remember { mutableStateOf<AgentRecipe?>(null) }
            var outgoing by remember { mutableStateOf("") }
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                if (uri!=null) action("Export agent") {
                    withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { it.write(outgoing.toByteArray()) } }
                    "Agent exported"
                }
            }
            val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri!=null) action("Read agent") {
                    incoming = withContext(Dispatchers.IO) {
                        val raw = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
                            val bytes = CharArray(12001)
                            var n=0
                            while (n<bytes.size) {
                                val got=it.read(bytes,n,bytes.size-n)
                                if (got<=0) break
                                n+=got
                            }
                            String(bytes,0,n)
                        }
                        importedAgent(raw)
                    }
                    "Review agent before installing"
                }
            }
            input("catalogUrl","Public HTTPS agent JSON URL")
            task("Preview shared agent",get("catalogUrl").isNotBlank()) {
                val uri = java.net.URI(get("catalogUrl"))
                require(uri.scheme=="https" && uri.userInfo==null && uri.port in setOf(-1,443) && uri.rawQuery==null &&
                    uri.host!=null && uri.fragment==null) { "Use a public HTTPS link without tokens" }
                val (code,raw) = requestJson(uri.toASCIIString())
                require(code==200) { "HTTP $code" }
                incoming=importedAgent(raw)
                "Review the actions and permissions below"
            }
            button("Import agent file") { load.launch(arrayOf("application/json","text/plain","application/octet-stream")) }
            val custom = library.agents.filterNot { it in specialists }
            if (custom.isNotEmpty()) {
                choices(custom.map { it.name },get("share")) { set("share",it) }
                custom.firstOrNull { it.name==get("share") }?.let { recipe ->
                    button("Export ${recipe.name}") { outgoing=recipe.packageText(); save.launch("agent.json") }
                }
            }
            incoming?.let { agent ->
                SelectionContainer { Text(agent.packageText(),style=MaterialTheme.typography.bodySmall) }
                task("Install ${agent.name}") {
                    library.save(agent.name,agent.purpose+"\n"+agent.recipe).also { incoming=null }
                }
            }
            agentCatalog.forEach { agent ->
                SectionHeading(agent.name)
                Note(agent.purpose+"\n"+agent.recipe)
                val exists=library.agents.any { it.name==agent.name }
                task(if (exists) "Installed" else "Install",!exists) { library.save(agent.name,agent.purpose+"\n"+agent.recipe) }
            }
        }
        "Workflow" -> {
            SectionHeading("Agent workflow")
            val names=library.agents.map { it.name }
            var nodes by remember { mutableStateOf(emptyList<FlowNode>()) }
            var trigger by remember(run.workspace){mutableStateOf(WorkflowTriggerDraft())}
            var waitMessage by remember(run.workspace){mutableStateOf("")}
            var after by remember { mutableStateOf(setOf<Int>()) }
            var flowFeedback by remember { mutableStateOf("") }
            var simulateFailure by remember(nodes) { mutableStateOf<Int?>(null) }
            var simulation by remember(nodes) { mutableStateOf("") }
            fun editGraph(change: () -> List<FlowNode>) {
                runCatching { validateWorkflow(change()) }.onSuccess {
                    nodes = it
                    after = if (it.isEmpty()) emptySet() else setOf(it.size)
                    flowFeedback = ""
                }.onFailure { flowFeedback = it.message ?: "Could not edit workflow" }
            }
            Note("Templates load a draft. Running still requires the existing tools and approvals.")
            var strategies by remember(run.workspace) { mutableStateOf<Map<String,String>>(emptyMap()) }
            var candidate by remember(run.workspace) { mutableStateOf<VerifiedStrategy?>(null) }
            LaunchedEffect(run.workspace,run.active) {
                if(!run.active) {
                    try {
                        strategies=withContext(Dispatchers.IO) { run.records.read(STRATEGY_LIBRARY_SLOT) }
                        candidate=withContext(Dispatchers.IO) { run.records.read(STRATEGY_CANDIDATE_SLOT)["candidate"]?.let { VerifiedStrategy.decode(it) } }
                    } catch(cancelled:CancellationException) { throw cancelled }
                    catch(_:Exception) { strategies=emptyMap();candidate=null;flowFeedback="Verified strategy records unavailable." }
                }
            }
            var showStrategies by remember { mutableStateOf(false) }
            button("Verified AI strategy library") { showStrategies=!showStrategies }
            if(showStrategies) {
                Note("A reusable strategy is a historical workflow whose real tool steps all matched explicit expected output phrases and completed. A match does not prove behavior. Exact agent and selected-skill revisions are checked before reuse; loading creates a draft with fresh approval for every step, never executes automatically.")
                candidate?.let { item ->
                    Note("Last opt-in candidate · ${item.verifiedSteps} accepted steps · source ${item.sourceDigest.take(12)} · "+
                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.verifiedAt)))
                }
                input("strategyName","Unique strategy name",48)
                task("Save last verified candidate",candidate!=null && get("strategyName").isNotBlank()) {
                    val current=withContext(Dispatchers.IO) { records.read(STRATEGY_CANDIDATE_SLOT)["candidate"]?.let { VerifiedStrategy.decode(it) } }
                        ?: error("No verified candidate.")
                    current.draft(shelf.library.agents,strategySkillsFingerprint(shelf.skills.map { it.id to it.skill.orEmpty() }))
                    withContext(Dispatchers.IO) { records.save(STRATEGY_LIBRARY_SLOT,
                        saveNamedStrategy(records.read(STRATEGY_LIBRARY_SLOT),get("strategyName"),current)) }
                    "Saved encrypted historical strategy. Workflow arguments are retained; no raw tool output."
                }
                if(strategies.isNotEmpty()) choices(strategies.keys.sorted(),get("strategyChoice")) { set("strategyChoice",it) }
                task("Load verified strategy as draft",get("strategyChoice") in strategies) {
                    val name=get("strategyChoice")
                    val saved=withContext(Dispatchers.IO) { records.read(STRATEGY_LIBRARY_SLOT)[name]?.let { VerifiedStrategy.decode(it) } }
                        ?: error("Strategy no longer exists.")
                    val draft=saved.draft(shelf.library.agents,strategySkillsFingerprint(shelf.skills.map { it.id to it.skill.orEmpty() }))
                    nodes=draft; after=emptySet()
                    "Loaded historical strategy with fresh approval for every step. Re-run to verify against current sources."
                }
                task("Remove selected strategy",get("strategyChoice") in strategies) {
                    val name=get("strategyChoice")
                    check(gate.review("Remove saved verified strategy?","Remove $name from the private strategy library; project files and agent recipes stay.","Remove"))
                    withContext(Dispatchers.IO) { records.save(STRATEGY_LIBRARY_SLOT,records.read(STRATEGY_LIBRARY_SLOT)-name) }
                    "Strategy removed."
                }
                task("Erase last verified candidate",candidate!=null) {
                    withContext(Dispatchers.IO) { records.save(STRATEGY_CANDIDATE_SLOT,emptyMap()) }
                    "Candidate erased."
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                starterWorkflows.forEach { (label, template) ->
                    button("Load $label") { nodes = template; after = setOf(template.size); flowFeedback = "" }
                }
            }
            val saved = cfg.keys.filter { it.startsWith("flow.") }.map { it.removePrefix("flow.") }.sorted()
            if (saved.isNotEmpty()) choices(saved,get("flowName")) { name ->
                set("flowName",name)
                nodes=parseFlow(cfg.getValue("flow."+name))
                trigger=runCatching{WorkflowTriggerDraft.decode(cfg["flowtrigger."+name])}.getOrDefault(WorkflowTriggerDraft())
                after=emptySet()
            }
            input("flowName","Workflow name",48)
            SectionHeading("Trigger node")
            choices(LocalWorkflowTrigger.entries.map{it.label},trigger.kind.label){label->trigger=trigger.copy(kind=LocalWorkflowTrigger.entries.first{it.label==label})}
            if(trigger.kind in setOf(LocalWorkflowTrigger.TIMER,LocalWorkflowTrigger.SOURCE_CHANGE)){
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    listOf(5,15,30,60,120,300).forEach{seconds->FilterChip(trigger.seconds==seconds,{trigger=trigger.copy(seconds=seconds)},{Text(seconds.toString()+"s")},enabled=idle)}
                }
                Note(if(trigger.kind==LocalWorkflowTrigger.TIMER)"One foreground timer, then review before execution." else "Wait one foreground window for eligible saved source fingerprint to change, then review. No raw external source or trigger data is sent to the model.")
            }
            if(trigger.kind==LocalWorkflowTrigger.WEBHOOK)Note("Save this graph, then use the Webhooks tab to configure an exact authenticated repository/branch event. Webhook payload is not an agent instruction.")
            WorkflowGraphDesigner(nodes, idle,trigger.kind.label) { changed -> editGraph { changed } }
            nodes.forEachIndexed { i,n ->
                Text("${i+1} · ${n.agent}"+(if (n.confirm) " · approval" else "")+(if (n.review) " · AI review" else ""))
                val prerequisites = n.after.sorted().joinToString { id -> "$id · " + nodes[id-1].agent }.ifEmpty { "Start" }
                Note(if(n.apiSequence)"Saved API sequence · revision "+n.argument.take(12)+" · After: $prerequisites"
                    else if (n.argument.isBlank()) "After: $prerequisites" else "Input: ${n.argument} · After: $prerequisites")
                if (n.expectedOutput.isNotBlank()) Note("Expects exact text: " + n.expectedOutput)
                if(n.verifyCommand.isNotBlank()) Note("Independent verification command: "+n.verifyCommand)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    button("Move step ${i+1} up", i > 0) { editGraph { moveWorkflowStep(nodes, i, i-1) } }
                    button("Move step ${i+1} down", i < nodes.lastIndex) { editGraph { moveWorkflowStep(nodes, i, i+1) } }
                    button("Remove step ${i+1}") { editGraph { removeWorkflowStep(nodes, i) } }
                }
            }
            if (flowFeedback.isNotBlank()) Note(flowFeedback)
            if (nodes.isNotEmpty()) {
                Note("Select prerequisites for the next step. Reordering retains dependencies; steps cannot move ahead of a prerequisite.")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    nodes.indices.forEach { i ->
                        val index=i+1
                        FilterChip(index in after,{after=if(index in after) after-index else after+index},{ Text("Step $index") },enabled=idle)
                    }
                }
            }
            val apiPlan=remember(cfg) { runCatching { savedApiWorkflowPlan(cfg) }.getOrNull() }
            apiPlan?.let { sequence ->
                Note("Add the saved Services API sequence as a workflow step · ${sequence.requests.size} requests. Each actual URL and payload requires fresh approval. Workflow runs without credentials and never sends raw API responses to models.")
                button("Add saved API sequence step",nodes.size<16) { editGraph { nodes+sequence.node(after) } }
            }
            choices(names,get("agent")) { set("agent",it) }
            library.agents.firstOrNull { it.name==get("agent") }?.let { Note(it.purpose+"\n"+it.recipe) }
            input("arg","Agent argument",1024)
            input("expected","Expected output phrase · optional",160)
            input("verifyCommand","Independent trusted test command · optional",800,lines=2)
            Note("A configured verifier runs only after the step succeeds and after a fresh local review; exit 0 required. Raw verification output stays private.")
            Note("A step must succeed and match any expected phrase before dependent steps run.")
            flag("confirm","Require approval for this step")
            flag("review","Ask the API model to review results and prerequisites")
            button("Add step",nodes.size<16 && get("agent") in names) {
                val count = nodes.size
                editGraph { nodes + FlowNode(get("agent"),get("arg"),after,get("confirm")=="on",get("review")=="on",get("expected").trim(),get("verifyCommand").trim()) }
                if (nodes.size > count) { set("arg",""); set("expected","");set("verifyCommand","") }
            }
            task("Save workflow",nodes.isNotEmpty() && get("flowName").isNotBlank()) {
                require(saved.size<24 || get("flowName") in saved)
                configureBench(mapOf("flow."+get("flowName") to flowText(nodes),"flowtrigger."+get("flowName") to trigger.encode()))
                "Workflow saved"
            }
            if (nodes.isNotEmpty()) {
                Note("Dry run: inspect permissions and dependencies without executing. Optionally model one failed step.")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(simulateFailure == null,{ simulateFailure = null; simulation = "" },{ Text("No assumed failure") })
                    nodes.indices.forEach { i ->
                        FilterChip(simulateFailure == i+1,{ simulateFailure = i+1; simulation = "" },{ Text("Fail step ${i+1}") })
                    }
                }
                button("Simulate workflow") {
                    simulation = runCatching {
                        simulateWorkflow(nodes,library.agents,library.agents.filter { library.automatic(it) }.map { it.name }.toSet(),
                            run.enabled(),run.permissions,run.shelf.skills,run.prefs.getBoolean("chat-plan-${run.workspace}",false),
                            run.route.cli == null && run.route.web == null,simulateFailure,apiPlan).report()
                    }.getOrElse { "Workflow simulation unavailable." }
                }
                if (simulation.isNotBlank()) Text(simulation)
            }
            if(nodes.none { it.apiSequence })flag("rememberStrategy","Remember successful verified workflow candidate (encrypted arguments)")
            else Note("Workflows with external side effects are not saved as automatically reusable AI strategies.")
            task("Run workflow",nodes.isNotEmpty() && trigger.kind==LocalWorkflowTrigger.MANUAL) { executeFlow(nodes,get("rememberStrategy")=="on") }
            if(trigger.kind in setOf(LocalWorkflowTrigger.TIMER,LocalWorkflowTrigger.SOURCE_CHANGE)){
                task("Review and arm one trigger",nodes.isNotEmpty()){
                    val selected=trigger
                    val exact=validateWorkflow(nodes).toList()
                    fun versions():Map<String,String> = exact.filterNot{it.apiSequence}.map{it.agent}.distinct().associateWith{name->
                        val recipe=requireNotNull(shelf.library.agents.singleOrNull{it.name==name}){"Agent missing"}
                        contentId(recipe.packageText().toByteArray())
                    }
                    fun skills()=strategySkillsFingerprint(shelf.skills.map{it.id to it.skill.orEmpty()})
                    val identity=ArmedWorkflowIdentity(contentId(flowText(exact).toByteArray()),versions(),skills())
                    require(ChatTool.READ in enabled() || selected.kind==LocalWorkflowTrigger.TIMER)
                    check(gate.review("Arm one workflow trigger?",selected.kind.label+" · "+selected.seconds+" seconds\nGraph SHA "+identity.graph+
                        "\nOne foreground trigger only, no automatic execution. Exact recipe/skills checked; fresh review and step approvals after trigger.","Arm trigger"))
                    val original=if(selected.kind==LocalWorkflowTrigger.SOURCE_CHANGE)withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}else null
                    val start=System.nanoTime()
                    var fired=false
                    try{
                        waitMessage="Armed · "+selected.kind.label
                        while(!fired){
                            delay(if(original!=null)2000 else 500)
                            val current=if(original!=null){
                                require(ChatTool.READ in enabled())
                                withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
                            }else null
                            val elapsed=(System.nanoTime()-start)/1_000_000L
                            fired=workflowTriggerObserved(selected,elapsed,original,current)
                            if(!fired && elapsed>=selected.seconds*1000L)break
                        }
                    }finally{waitMessage=""}
                    if(!fired)return@task "Trigger expired; no workflow executed."
                    require(identity.matches(exact,versions(),skills())){"Workflow agent/skill changed; no execution."}
                    check(gate.review("Run workflow after trigger?",selected.kind.label+" fired.\nExact steps:\n"+exact.joinToString("\n"){it.agent+" · "+it.argument}+
                        "\nEvery step requires fresh approval; no source event body is shared.","Review steps"))
                    executeFlow(triggeredWorkflowNodes(exact),false)
                }
                if(waitMessage.isNotBlank()){Note(waitMessage);TextButton(run::cancel){Text("Cancel trigger")}}
            }
            task("Show last independent agent evaluation") {
                val saved=withContext(Dispatchers.IO) { records.read(WORKFLOW_EVALUATION_SLOT) }
                require(saved.isNotEmpty()) { "No workflow evaluation evidence." }
                val rows=readEvaluationRows(saved.getValue("rows"))
                buildString {
                    appendLine("Recorded completed step evidence · interrupted steps may have no result")
                    rows.forEach { row ->
                        appendLine("${row.number} · ${row.agent} · ${row.result.name}")
                        appendLine("  Actual tool: ${row.tool.name} · literal: ${row.literal.name} · verifier: ${row.verifier.name} · model review: ${row.review.name}")
                        row.verifierDigest?.let { appendLine("  Reviewed verifier SHA-256 "+it.take(16)) }
                    }
                    appendLine("Verifier means observed command exit, not test count; literal match and AI review are distinct from behavioral proof.")
                }
            }
        }
        "Skill discovery" -> {
            SectionHeading("Find skills for an agent task")
            Note("Ranks installed skills locally by matching task words. Selected skills are already eligible for agent context; unselected skills remain unavailable until selected in Skills.")
            input("discoverSkills","Describe the agent task",1200,lines=3)
            val task = get("discoverSkills")
            if (task.isNotBlank()) {
                val candidates = remember(task,run.shelf.installed) { rankTaskSkills(task,run.shelf.installed).filter { it.score > 0 }.take(10) }
                val selected = run.shelf.skills.map { it.id }.toSet()
                if (candidates.isEmpty()) Note("No meaningful installed skill match.")
                candidates.forEach { item ->
                    Note(item.extension.name + " · " + if (item.extension.id in selected) "Selected in this workspace" else "Not selected in this workspace")
                    Note("Matches: " + item.matchingWords.sorted().take(8).joinToString())
                }
            }
            Note("Agent context uses the same ranking for selected skills only. Discovery makes no model calls, installs or permission changes.")
        }
        "MCP" -> mcpPage()
        "Local MCP server" -> localMcpServerPage()
        "CI monitor" -> ciMonitorPage()
        "Webhooks" -> webhookEnginePage()
        "ACP" -> acpPage()
        "Negotiation" -> negotiationPage()
        "Dynamic team" -> dynamicTeamPage()
        "Isolated worktrees" -> isolatedAgentsPage()
        "Budget" -> agentBudgetPage()
        "Peer agents" -> peerAgentsPage()
        "Collab draft" -> { collaborationPage();multiCollaborationPage() }
        "Plugin marketplace" -> pluginMarketplacePage()
        "Plugin packages" -> pluginPackagePage()
        "Custom tools" -> customToolPage()
        "Rankings" -> {
            SectionHeading("Observed agent acceptance ranking")
            Note("Only real local workflow steps with an explicit expected output phrase, at least one executed tool result and no quarantined/declined result are counted. A literal acceptance match is not behavioral proof. Different tasks and agent revisions are not equivalent; this ranks observed outcome rate, not model intelligence. Time includes any per-tool approval wait.")
            task("Load observed ranking") {
                val rows=withContext(Dispatchers.IO) { rankAgentRows(decodeAgentRankings(records.read("workflow-agent-rankings"))) }
                if(rows.isEmpty()) "No eligible recorded workflow evaluations yet. Set an acceptance phrase when creating a step."
                else buildString {
                    var rank=0
                    rows.forEach { row ->
                        val position=if(row.attempts>=3) "#${++rank}" else "Insufficient sample"
                        appendLine("$position · ${row.name} · recipe ${row.revision.take(10)}")
                        appendLine("  ${row.passed}/${row.attempts} accepted · ${row.rate}% · average elapsed ${row.averageMs} ms")
                    }
                    appendLine("Up to 100 recipe revisions; a row starts a new accumulated window after 10,000 samples.")
                }
            }
            task("Clear saved agent rankings") {
                withContext(Dispatchers.IO) { records.save("workflow-agent-rankings",emptyMap()) }
                "Cleared ranking history. Agent recipes and project files are unchanged."
            }
        }
        "Interventions" -> {
            SectionHeading("Human intervention queue")
            Note("Active Chat and Development reviews are tracked locally. Interrupted reviews never imply approval: resume the original task to obtain a fresh review. Only titles and timestamps are retained, not review bodies. Up to 40 active or recent interrupted requests.")
            var items by remember(run.workspace) { mutableStateOf(emptyList<Intervention>()) }
            var queueError by remember(run.workspace) { mutableStateOf(false) }
            LaunchedEffect(run.workspace) {
                while (currentCoroutineContext().isActive) {
                    try { items = run.interventions.list(); queueError = false }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_:Exception) { queueError = true }
                    delay(5000)
                }
            }
            if (queueError) Note("Queue could not be read.")
            else if (items.isEmpty()) Note("No unresolved recorded decisions.")
            items.forEach { item ->
                Note(item.origin + " · " + item.title + " · " + if (item.interrupted) "Interrupted" else "Awaiting original review")
                if (item.interrupted) button("Dismiss interrupted review " + item.id.take(6)) {
                    owner.launch {
                        try { run.interventions.dismiss(item.id); items = run.interventions.list(); queueError = false }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { queueError = true }
                    }
                }
            }
        }
        "Debate" -> {
            SectionHeading("Model debate")
            Note("Two configured workers propose and critique designs. Your selected API model judges them. The temporary roles end with this run.")
            input("decision","Decision and constraints",2400,lines=5)
            task("Compare proposals",get("decision").isNotBlank()) { debate(get("decision")) }
        }
        "Benchmarks" -> {
            SectionHeading("Model capability check")
            Note("A synthetic, single-response check for the current API model and configured team. Scores tool formatting, file creation requests, a small debugging exercise and instruction following. Costs depend on your providers.")
            task("Compare configured models") {
                benchmark().also { configureBench(mapOf("benchmark" to it)) }
            }
            cfg["benchmark"]?.let { Text(it) }
        }
        "Memory" -> {
            Note("Keep verified repairs and small source diffs here and send relevant excerpts with future mission prompts. Review before enabling on sensitive projects.")
            LaunchedEffect(Unit) { set("learn",cfg["learn"].orEmpty()) }
            flag("learn","Learn from verified repairs")
            task("Save memory preference") { configureBench(mapOf("learn" to get("learn"))); "Saved" }
            task("Forget repairs",run.repairLessons.isNotEmpty()) { repairLessons=emptyList(); persist(); "Repair memory cleared" }
            run.repairLessons.forEach { Note(it) }
        }
        "Timeline" -> {
            WorkspaceAgentDashboard(run)
            TimelinePlayer(run.timeline)
            input("find","Filter actions, results and file paths")
            val hits=run.timeline.asReversed().filter { it.contains(get("find"),true) }
            Note("${hits.size} matches · last 500 events retained")
            var limit by remember { mutableIntStateOf(30) }
            hits.take(limit).forEach { Note(it); HorizontalDivider() }
            if (limit<hits.size) button("Show more") { limit+=30 }
            task("Clear history") {
                if (gate.review("Clear project timeline?","This removes saved timeline entries for this project.","Clear")) {
                    timeline=emptyList()
                    persist()
                    "Cleared timeline"
                } else "Kept history"
            }
        }
    }
}

@Composable
internal fun Bench.devicesPage() {
    var devices by remember { mutableStateOf(emptyList<String>()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var labels by remember { mutableStateOf(emptyList<String>()) }
    var files by remember { mutableStateOf(emptyList<String>()) }
    var tab by remember { mutableStateOf("Recorder") }
    val pkg=get("pkg")
    val serial=get("serial")
    val target = if (serial.isBlank() || pkg.isBlank()) "" else profileTargetIdentity(serial,pkg)
    var samples by remember(target) { mutableStateOf(emptyList<Map<String,String>>()) }
    var baseline by remember(target) { mutableStateOf<ProfileBaseline?>(null) }
    LaunchedEffect(target) {
        if (target.isNotBlank()) baseline = withContext(Dispatchers.IO) {
            runCatching { ProfileBaseline.restore(run.records.read(ProfileBaselineSlot),target) }.getOrNull()
        }
    }
    val ready=serial in devices && pkg.isNotBlank()
    LaunchedEffect(Unit) { set("pkg",cfg["pkg"].orEmpty());set("journey",cfg["journey"].orEmpty()) }
    LaunchedEffect(serial,pkg) { labels=emptyList();files=emptyList();report="" }
    Note("Pair test devices in Analyze. Use installed debug apps and test accounts.")
    task("Discover ADB devices") {
        val result=command("adb devices")
        require(result.ok) { "Install Android tools and pair a device" }
        devices=pairedDevices(result.text)
        selected=emptySet()
        set("serial",devices.firstOrNull().orEmpty())
        "${devices.size} authorized devices"
    }
    choices(devices,serial) { set("serial",it) }
    input("pkg","Installed application ID")
    choices(listOf("Recorder","Test matrix","Performance","Debugger","Accessibility","Visual regression","Files","Remote emulator"),tab) { tab=it;report="" }
    when(tab) {
        "Remote emulator" -> remoteEmulatorPage(serial,pkg,ready)
        "Visual regression" -> deviceVisualPanel(serial,pkg,ready)
        "Recorder" -> {
            Note("Open the app on the selected device. Refresh, choose a unique visible label and tap or assert it. A tap performs the action and records it. End with Expect.")
            task("Refresh labels",ready) {
                labels=deviceStep(serial,pkg,"")
                set("label","")
                "${labels.size} unique labels"
            }
            choices(labels,get("label")) { set("label",it) }
            for (verb in listOf("Tap","Expect")) task("Record $verb",ready && get("label") in labels && get("journey").lines().size<10) {
                val step=verb+" "+get("label")
                if (verb=="Tap") check(gate.review("Tap on $serial?","$pkg\n$step\nThis can change app data.","Tap"))
                deviceStep(serial,pkg,step)
                set("journey",(get("journey")+"\n"+step).trim())
                if (verb=="Tap") labels=emptyList()
                "Recorded · $step"
            }
        }
        "Test matrix" -> {
            Note("Select up to eight devices. Replay starts the installed app and checks each step in sequence. Increase the Develop command limit for longer test runs.")
            devices.forEach { id ->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(id in selected,{ selected=if(it) selected+id else selected-id },enabled=idle)
                    Text(id)
                }
            }
        }
        "Performance" -> {
            livePerformancePanel(serial,pkg,ready)
            flag("restart","Restart this app to measure launch time")
            task("Sample device",ready) {
                if (get("restart")=="on") check(gate.review("Restart $pkg?","Unsaved state on $serial may be lost.","Restart"))
                val result=command(profileCommand(serial,pkg,get("restart")=="on"))
                require(result.ok) { "Launch the app and check device permissions" }
                val sample=metrics(result.text)
                require(sample.isNotEmpty()) { "No supported metrics returned" }
                samples=(samples+sample).takeLast(10)
                "Collected sample ${samples.size}"
            }
            if (samples.isNotEmpty()) {
                SectionHeading("Latest sample")
                samples.last().forEach { (name,value) ->
                    Row { Text(name,Modifier.weight(1f)); Text(value) }
                    if (name=="CPU") value.removeSuffix("%").toFloatOrNull()?.let { n ->
                        LinearProgressIndicator(progress={ (n/100).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
                    }
                }
                val current = samples.last()
                val reference = baseline?.values ?: samples.getOrNull(samples.lastIndex-1)
                if (reference != null) {
                    SectionHeading(if (baseline == null) "Change from previous sample" else "Change from pinned baseline")
                    val deltas = profileDeltas(reference,current)
                    if (deltas.isEmpty()) Note("No comparable reported measurements for this sample.")
                    deltas.forEach { (name,delta) -> Row { Text(name,Modifier.weight(1f)); Text(delta) } }
                }
                task("Pin this sample as baseline",target.isNotBlank() && profileDeltas(current,current).isNotEmpty()) {
                    val pinned = ProfileBaseline(target,current,System.currentTimeMillis())
                    withContext(Dispatchers.IO) { records.save(ProfileBaselineSlot,pinned.record()) }
                    baseline = pinned
                    "Saved a private baseline for this device and app. Nothing was sent."
                }
                if (baseline != null) task("Forget baseline") {
                    withContext(Dispatchers.IO) {
                        if (ProfileBaseline.restore(records.read(ProfileBaselineSlot),target) != null)
                            records.save(ProfileBaselineSlot,emptyMap())
                    }
                    baseline = null
                    "Baseline removed"
                }
                Note("CPU can exceed 100% across cores. pp means percentage points. Crash counts cover recent log entries. Comparisons are observations, not diagnoses.")
                task("Analyze samples with AI") {
                    val stats = samples.joinToString("\n")
                    check(gate.review("Send metrics to ${route.label}?",stats,"Analyze"))
                    ask("Analyze these measured Android performance samples. Separate evidence from hypotheses and suggest specific profiling tests. Do not assume missing metrics.\n"+stats)
                }
            }
        }
        "Debugger" -> visualDebuggerPanel(serial,pkg,ready)
        "Accessibility" -> {
            Note("Open the selected app on the authorized test device. Inspect actual hierarchy labels, small tap targets, density and font scale, locally and read-only. No screen text is retained.")
            task("Audit visible app accessibility",ready) { inspectAccessibility(serial,pkg) }
        }
        "Files" -> {
            Note("Browse the debuggable app’s private files directory using run-as. Text previews are temporary. Use test data only.")
            input("dir","Subfolder · blank for files/")
            task("List files",ready) {
                val result=command(appFileCommand(serial,pkg,get("dir"),false),privateOutput=true)
                check(result.ok) { "Check that the app is debuggable and the folder exists" }
                files=result.text.lines().drop(1).map { it.substringAfterLast(' ').trim() }
                    .filter { it.matches(Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}/?")) }.take(60)
                "${files.size} entries"
            }
            button("Up",get("dir").isNotEmpty()) { set("dir",get("dir").substringBeforeLast('/',"")); files=emptyList() }
            files.forEach { name ->
                val path=(get("dir").trim('/')+"/"+name).trim('/')
                if (name.endsWith("/")) button(name) { set("dir",path); files=emptyList() }
                else task("Read $name") {
                    val result=command(appFileCommand(serial,pkg,path,true),privateOutput=true)
                    require(result.ok && '\u0000' !in result.text) { "Choose a readable text file" }
                    result.text.take(12000)
                }
            }
        }
    }
    if (tab=="Recorder" || tab=="Test matrix") {
        input("journey","Recorded steps",1100,lines=10)
        task("Save and use in Android missions",get("journey").isNotBlank()) {
            val spec=MissionSpec(device=true,journey=get("journey"))
            spec.validate()
            checkedPackage(pkg)
            configureBench(mapOf("journey" to spec.journey,"pkg" to pkg))
            missionSpec=missionSpec.copy(target=if (missionSpec.android) missionSpec.target else GoalTarget.APK,
                suggestChecks=false,device=true,journey=spec.journey)
            "Saved steps · device installation still requires review"
        }
        if (tab=="Test matrix") task("Replay on selected devices",selected.size in 1..8) {
            runMatrix(selected.toList(),pkg,get("journey"))
        }
    }
}
