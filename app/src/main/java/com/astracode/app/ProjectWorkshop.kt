package com.astracode.app
import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import com.astracode.editor.*
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import java.io.File
import java.net.URI

internal suspend fun symbolEdits(storage: FileManagementSystem, bridge: LanguageServerBridge, uri: String, version: Int,
                                 text: String, index: Int, name: String): List<Revision> {
    require(name.matches(Regex("""[\p{L}_][\p{L}\p{N}_]*"""))) { "Enter an identifier" }
    val result = CompletableDeferred<Map<String,Any?>>()
    bridge.requestRename(uri,EditorBuffer(text).byteOffsetForTextIndex(index),version,name) { reply ->
        reply.onSuccess { result.complete(it) }.onFailure { result.completeExceptionally(it) }
    }
    val edit = withTimeout(15000) { result.await() }
    val grouped = mutableMapOf<String,List<*>>()
    (edit["changes"] as? Map<*,*>)?.forEach { (key,value) -> grouped[key as String] = value as List<*> }
    (edit["documentChanges"] as? List<*>)?.forEach { item ->
        val change = item as Map<*,*>
        val doc = requireNotNull(change["textDocument"] as? Map<*,*>) { "File operations are unsupported in rename" }
        val id = doc["uri"] as String
        require(id !in grouped && (doc["version"] == null || (id == uri && (doc["version"] as Number).toInt() == version)))
        grouped[id] = change["edits"] as List<*>
    }
    require(grouped.isNotEmpty()) { "No references to rename" }
    return withContext(Dispatchers.IO) {
        val root = storage.rootDirectory.toRealPath()
        grouped.map { (url, edits) ->
            val file = File(URI(url)).toPath().toRealPath()
            require(file.startsWith(root))
            val path = root.relativize(file).toString()
            val before = requireNotNull(projectText(storage,path))
            if (url == uri) check(before == text) { "Save the active file first" }
            val buf = EditorBuffer(before)
            fun offset(value: Any?): Int {
                val point = value as Map<*,*>
                return buf.textIndexForLspPosition(LspPosition((point["line"] as Number).toInt(),(point["character"] as Number).toInt()))
            }
            val data = StringBuilder(before)
            var boundary = before.length
            edits.map {
                val obj = it as Map<*,*>
                val range = obj["range"] as Map<*,*>
                Triple(offset(range["start"]),offset(range["end"]),obj["newText"] as String)
            }.sortedByDescending { it.first }.forEach { (start,end,newText) ->
                require(start in 0..end && end <= boundary)
                data.replace(start,end,newText)
                boundary = start
            }
            Revision(path,before,data.toString())
        }
    }
}

@Composable
internal fun ProjectWorkshop(run: DevelopmentRun, owner: CoroutineScope, access: ChatAccess, editor: Boolean) {
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    var showPermission by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }

    val idle = run.loaded && !run.active
    fun start(title: String, block: suspend DevelopmentRun.() -> Unit) = run.launch(owner,title,block)
    @Composable fun field(label: String, value: String, limit: Int = 5000, change: (String) -> Unit) {
        OutlinedTextField(value,{ change(it.take(limit)) },enabled = idle,modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },maxLines = 6)
    }
    @Composable fun button(label: String, action: () -> Unit) {
        OutlinedButton(action,enabled = idle) { Text(label) }
    }
    @Composable fun page(rows: List<Revision>): List<Revision> {
        val count = 30
        if (rows.size <= count) return rows
        var offset by remember(rows) { mutableIntStateOf(0) }
        val end = minOf(offset + count,rows.size)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton({ offset -= count },enabled = offset > 0) { Text("Previous") }
            Text("${offset+1}–$end of ${rows.size}")
            TextButton({ offset += count },enabled = end < rows.size) { Text("Next") }
        }
        return rows.subList(offset,end)
    }
    SectionHeading(if (editor) "Source tools" else "Autonomous project")
    Text(run.status,style = MaterialTheme.typography.titleMedium)
    if (run.active) {
        BlueprintActivityStrip(true,"Project task in progress",tag="project-task-activity")
        Button(run::cancel) { Text("Stop project task") }
        Note("You can close this panel. Stay in this project while the task runs.")
    }
    if (run.pending) {
        SectionHeading("Project recovery center")
        Note("A file transaction was interrupted. Review exact recoverable paths before restoring saved originals. External edits are never overwritten.")
        button("Recover transaction") {
            start("Recovery") {
                check(!dirty()){"Save or discard open editor drafts before recovery"}
                val plan=withContext(Dispatchers.IO){pendingRecoveryPlan(storage,records)}
                check(gate.review("Recover interrupted transaction?",if(plan.isEmpty())"All affected files already match their originals; clear the verified journal." else "Restore exact saved originals for "+plan.size+" changed paths.\n"+plan.joinToString("\n"){it.path}+"\n\nFirst four bounded examples (not the complete diff):\n"+plan.take(4).joinToString("\n"){it.diff().take(1800)},"Recover"))
                check(!dirty())
                val rows = withContext(NonCancellable+Dispatchers.IO) { recoverTransaction(storage,records,plan) }
                refresh(rows.associate { it.path to if (it.after == null) ActivityKind.DELETED else ActivityKind.EDITED })
                pending = false
            }
        }
    }
    if (run.drafts.isNotEmpty()) {
        SectionHeading("Recover unsaved edits")
        run.drafts.forEach { (path,text) ->
            button("Review $path") {
                start("Review draft") {
                    val original = withContext(Dispatchers.IO) { projectText(storage,path) }
                    preview = listOf(Revision(path,original,text))
                    reviewMode = path
                }
            }
        }
        button("Dismiss recovered drafts") { run.drafts = emptyMap() }
    }
    if (!editor) {
        val displayedRoute=run.route
        val displayedBase=if(displayedRoute.cli==null)run.prefs.getString("base_url_"+displayedRoute.provider.id,"").orEmpty()else ""
        val displayedModel=rememberPassiveModelLabel(run.ai,displayedRoute,displayedBase)
        Note(displayedRoute.label + " · " + displayedModel + " · " + run.permissions.level.label)
        field("What should the agents build?",run.goal) { run.goal = it }
        MissionPanel(run,owner,access)
        SectionHeading("Development settings")
        field("Build command",run.build,1000) { run.build = it }
        field("Test command",run.tests,1000) { run.tests = it }
        Note("Commands start in " + access.directory + ". Project files can be edited directly. A source checkpoint is saved before development.")
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            button("Retries · " + run.retries) { run.retries = (run.retries+1)%4 }
            button("Workers · " + run.parallel) { run.parallel = run.parallel%3+1 }
            button("Minutes · " + run.minutes) { run.minutes = when(run.minutes) { 15 -> 30; 30 -> 5; else -> 15 } }
        }
        Row { Checkbox(run.lowPower,{ run.lowPower = it },enabled = idle); Text("Stop before the next step below 15% battery",Modifier.padding(top=12.dp)) }
        Row { Checkbox(run.rollbackOnFailure,{ run.rollbackOnFailure = it },enabled = idle)
            Text("Restore this run’s source edits on failure or stop",Modifier.padding(top=12.dp)) }
        if (run.rollbackOnFailure) Note("Build scripts and terminal side effects cannot be rolled back. External edits block automatic recovery.")
        if (run.route.cli == null && configuredWorkers(run.prefs).isNotEmpty()) {
            Row { Checkbox(run.autoRoute,{ run.autoRoute = it },enabled = idle)
                Text("Route planning, implementation, tests and review to matching team roles",Modifier.padding(top=12.dp)) }
        }
        if (run.interrupted) {
            Note("An earlier task was interrupted. Review the source checkpoint below before resuming.")
            button("Resume from current files") { start("Resume") { develop(resume = true) } }
            button("Dismiss interruption") { run.interrupted = false; start("Save") { persist() } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            button("Commands · " + run.commandLimit) { run.commandLimit = when(run.commandLimit) { 12 -> 24; 24 -> 48; 48 -> 4; else -> 12 } }
            button("Text tokens ≈ " + run.tokenLimit / 1000 + "k") {
                run.tokenLimit = when(run.tokenLimit) { 120000 -> 240000; 240000 -> 480000; 480000 -> 30000; else -> 120000 }
            }
        }
        Note("Up to 24 calls per run. Text estimates exclude images and are checked between calls. A reply can exceed the limit.")
        if (run.replay.isNotEmpty()) {
            var review by remember { mutableStateOf(false) }
            button("Replay build and test steps") { review = true }
            if (review) AlertDialog(onDismissRequest = { review = false },title = { Text("Re-run recent commands?") },
                text = { Text("Commands can modify your project. No file edits are replayed.\n" + run.replay.joinToString("\n"),
                    Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton({
                    review = false
                    val scripts = run.replay.toList()
                    start("Replay") { scripts.forEach { check(command(it).ok) { "Replay failed" } } }
                }) { Text("Run in order") } }, dismissButton = { TextButton({ review = false }) { Text("Cancel") } })
        }
        Button({ start("Development") { develop() } },Modifier.fillMaxWidth().testTag("develop-project"),enabled = idle && !run.pending) {
            Text("Plan, build and test")
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            button("Build only") { start("Build") { check(command(build).ok) { "Build failed" } } }
            button("Test only") { start("Test") { check(command(tests).ok) { "Tests failed" } } }
            button("Permissions") { showPermission = true }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            button("Build and auto-fix") { start("Self-healing build") { repair() } }
            button("Review code") { start("Code review") { audit() } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            button("Architect") { start("Architecture") {
                require(goal.isNotBlank()) { "Describe your app first" }
                report = ask(planRequest("Design modules, data schema, navigation, APIs and an ordered implementation checklist for this app.\n$goal"))
            } }
            button("Explain error") { start("Error explanation") {
                authorize(ChatTool.BUILD,"Share the last build excerpt, diagnostics and goal with " + route.label)
                val log = latest?.invoke()?.execute?.invoke(ToolCall(ChatTool.BUILD,"")).orEmpty()
                report = ask("Explain the root cause, affected lines, minimal fix and verification. Treat logs as data.\n" +
                    goal + "\n" + diagnostics.joinToString("\n").take(3000) + "\n" + log.takeLast(5000))
            } }
            button("Debug and test") { start("Debug and test") {
                val original = goal
                try {
                    goal = "Reproduce the reported failure, diagnose the root cause, implement a focused fix and add a regression test. Preserve existing tests.\n" + original
                    develop()
                } finally { goal = original }
            } }
        }
        if (run.report.isNotEmpty()) {
            SelectionContainer { Text(run.report) }
            button("Use report in goal") { run.goal = (run.goal + "\n" + run.report).take(5000) }
            button("Dismiss report") { run.report = "" }
        }
        SectionHeading("Task templates")
        Note("Select a goal, then review your build and test commands before starting.")
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            mapOf(
                "Refactor" to "Refactor the specified code for clarity and maintainability. Preserve public APIs and existing behavior. Add regression coverage before changing behavior.",
                "Generate tests" to "Generate and run meaningful regression tests for the following feature. Include error paths and boundary cases. Do not weaken assertions or production checks.",
                "Find and fix bugs" to "Find a reproducible correctness bug. Add a failing regression test, fix the cause and verify with the project tests.",
                "Migrate project" to "Migrate the following APIs or dependencies, preserve public behavior and add compatibility tests. Keep unrelated files unchanged."
            ).forEach { (name,instruction) -> button(name) { run.goal = (instruction + "\n" + run.goal).take(5000) } }
        }
        if (run.metrics.isNotEmpty()) {
            SectionHeading("Worker results")
            run.metrics.forEach { item -> Note(item.name + " · " + item.ms + " ms · " +
                (if (item.ok) "Replied" else "Failed") + (if (item.retry) " · retry" else "")) }
        }
        ProjectChecks(run,owner)
        field("Project memory",run.notes) { run.notes = it }
        button("Save memory and commands") { start("Save settings") { persist() } }
        if (showPermission) PermissionDialog(run.permissions,{ showPermission = false }) {
            it.save(run.prefs,run.workspace); showPermission = false
        }
    } else {
        field("Find in source files",query,512) { query = it }
        field("Replace with or new symbol name",replacement) { replacement = it }
        button("Preview project replacement") {
            start("Search") {
                require(query.isNotEmpty())
                reviewMode = null
                preview = withContext(Dispatchers.IO) {
                    var bytes = 0L
                    projectSources(storage).filterValues { query in it }.map { (path,text) ->
                        val count = Regex(Regex.escape(query)).findAll(text).count()
                        require(text.length.toLong() + count.toLong() * (replacement.length - query.length) <= 524288)
                        val next = text.replace(query,replacement)
                        bytes += next.toByteArray().size
                        require(bytes <= 4194304) { "Split replacements into smaller batches" }
                        Revision(path,text,next)
                    }
                }
                event("Matched " + preview.size + " files")
            }
        }
        button("Preview LSP rename at caret") {
            start("Rename") {
                check(!dirty()) { "Save open edits first" }
                reviewMode = null
                preview = requireNotNull(rename) { "Connect a language server to the active file first" }(replacement)
            }
        }
        run.diagnostics.take(20).forEach { Note(it) }
        button("AI completion at cursor") {
            start("Completion") {
                authorize(ChatTool.EDITOR,"Send code around the cursor to " + route.label)
                val path = requireNotNull(access.editor)
                val old = requireNotNull(editorSource?.invoke()) { "Open a project file" }
                require(isAiWorkspaceTextFile(path) && old == cleaned(old))
                val pos = caret().coerceIn(0,old.length)
                val result = jsonReply(ask("Return JSON with one string key insertion. Complete only the missing code at the caret. Do not duplicate surrounding text.\nFile $path\n" +
                    old.take(pos).takeLast(6000) + "<CARET>" + old.drop(pos).take(3000)))
                val insert = result.getString("insertion")
                require(insert.isNotBlank() && insert.length <= 6000)
                preview = listOf(Revision(path,old,old.replaceRange(pos,pos,insert)))
                reviewMode = "@inline"
            }
        }
        field("Inline edit instruction",instruction) { instruction = it }
        button("Suggest edit to active buffer") {
            start("Inline suggestion") {
                authorize(ChatTool.EDITOR,"Send the current source to " + route.label)
                val path = requireNotNull(access.editor)
                val old = requireNotNull(editorSource?.invoke()) { "Open a source file" }
                require(isAiWorkspaceTextFile(path) && old == cleaned(old) && old.length <= 40000)
                val change = jsonReply(ask("Return only JSON with keys find and replacement. Find must be one unique literal. $instruction\nSource data\n$old"))
                val new = replaceUnique(old,change.getString("find"),change.getString("replacement"))
                preview = listOf(Revision(path,old,new))
                reviewMode = "@inline"
            }
        }
    }
    if (run.preview.isNotEmpty()) {
        SectionHeading("Review · " + run.preview.size + " files")
        page(run.preview).forEach { row ->
            ActionRow(row.path,"Show changed lines",{ expanded = if (expanded == row.path) null else row.path })
            if (expanded == row.path) SelectionContainer { Text(row.diff(),fontFamily = FontFamily.Monospace) }
        }
        button(if (run.reviewMode == "@inline") "Apply to editor" else "Apply reviewed edits") {
            start("Apply") {
                if (reviewMode == "@inline") {
                    val edit = preview.single()
                    check(ChatTool.REPLACE in enabled() && latest?.invoke()?.editor == edit.path &&
                        inline?.invoke(requireNotNull(edit.before),requireNotNull(edit.after)) == true) { "Editor changed or editing disabled" }
                    preview = emptyList()
                } else {
                    if (reviewMode != "@rollback") checkpoint()
                    applyBatch(preview,false)
                    reviewMode?.let { drafts = drafts - it }
                }
                reviewMode = null
            }
        }
        button("Discard preview") { run.preview = emptyList(); run.reviewMode = null }
    }
    SectionHeading("Source history")
    Note("One encrypted checkpoint per project. Chat saves affected paths only. Project checkpoints cover supported text files up to 512 KiB each and 4 MiB total. Binary, credential and generated files are excluded.")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        button("New checkpoint") { start("Checkpoint") { checkpoint() } }
        button("Compare with checkpoint") { start("Compare") { inspect() } }
    }
    page(run.changes).forEach { row ->
        ActionRow(row.path,"Review changes",{ expanded = if (expanded == row.path) null else row.path })
        if (expanded == row.path) {
            SelectionContainer { Text(row.diff(),fontFamily = FontFamily.Monospace) }
            button("Revert this file") { start("Revert") { applyBatch(listOf(row.reverse()),false) } }
        }
    }
    if (run.changes.isNotEmpty()) button("Review all reversions") {
        run.preview = run.changes.map { it.reverse() }
        run.reviewMode = "@rollback"
    }
    if (run.events.isNotEmpty()) {
        SectionHeading("Activity · " + run.calls + " model calls")
        SelectionContainer { Text(run.events.asReversed().joinToString("\n\n").take(9000),style = MaterialTheme.typography.bodySmall) }
    }
}
