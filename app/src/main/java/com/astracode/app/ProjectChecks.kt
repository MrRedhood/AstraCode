package com.astracode.app

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationStore
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.io.File

internal data class LibraryUse(val file: String, val artifact: String, val version: String)
internal val coordinate = Regex("""([a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+):([a-zA-Z0-9_.+-]+)""")
internal fun dependencies(files: Map<String,String>): List<LibraryUse> = files.flatMap { (path, text) ->
    if (!path.endsWith(".gradle") && !path.endsWith(".gradle.kts")) emptyList()
    else text.lineSequence().filterNot { it.trimStart().startsWith("//") }.flatMap { line ->
        coordinate.findAll(line).filter { match ->
            line.getOrNull(match.range.first-1) in listOf('"','\'') &&
                line.getOrNull(match.range.last+1) == line.getOrNull(match.range.first-1)
        }.map { LibraryUse(path,it.groupValues[1],it.groupValues[2]) }
    }.distinct().toList()
}

internal fun dependencyGraph(files: Map<String,String>): String = buildString {
    val modules = Regex("""project\s*\(\s*["'](:[a-zA-Z0-9_:-]+)["']""")
    val libraries = dependencies(files).groupBy { it.file }
    files.filterKeys { it.endsWith(".gradle") || it.endsWith(".gradle.kts") }.forEach { (path,text) ->
        appendLine(path)
        modules.findAll(text).take(100).forEach { appendLine("   → " + it.groupValues[1]) }
        libraries[path].orEmpty().forEach { appendLine("   → " + it.artifact + " · " + it.version) }
    }
    if (isEmpty()) append("No Gradle scripts found")
}

private fun advisoryReport(uses: List<LibraryUse>): String {
    val entries = uses.distinctBy { it.artifact to it.version }.filterNot { '+' in it.version }
    require(entries.isNotEmpty()) { "No literal Maven versions found" }
    val selected = entries.take(100)
    val queries = JSONArray()
    selected.forEach { library ->
        queries.put(JSONObject().put("package",JSONObject().put("ecosystem","Maven").put("name",library.artifact))
            .put("version",library.version))
    }
    val body = JSONObject().put("queries",queries).toString().toRequestBody("application/json".toMediaType())
    val request = Request.Builder().url("https://api.osv.dev/v1/querybatch").post(body).build()
    val client = OkHttpClient.Builder().followRedirects(false).callTimeout(30,TimeUnit.SECONDS).build()
    return client.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "OSV error " + response.code }
        val source = requireNotNull(response.body).source()
        check(!source.request(2_097_153)) { "OSV response too large" }
        val rows = JSONObject(source.readUtf8()).getJSONArray("results")
        check(rows.length() == selected.size)
        buildString {
            appendLine("OSV · ${selected.size} of ${entries.size} literal versions checked. Transitive dependencies and catalogs excluded.")
            var matches = 0
            selected.forEachIndexed { index,item ->
                val result = rows.getJSONObject(index)
                val problems = result.optJSONArray("vulns") ?: JSONArray()
                if (problems.length() > 0) {
                    matches++
                    appendLine(item.artifact + ":" + item.version + " · " +
                        (0 until problems.length()).joinToString { problems.getJSONObject(it).getString("id") })
                }
                if (result.has("next_page_token")) appendLine("More advisories available for " + item.artifact)
            }
            if (matches == 0) appendLine("No advisories returned for these versions.")
        }
    }
}

// Only Gradle's content-addressed task outputs are disposable. Never touch modules,
// wrapper distributions, metadata, locks or paths redirected via a symlink.
internal fun staleBuildEntries(home: File, now: Long): List<File> {
    val cache = File(home.canonicalFile, ".gradle/caches/build-cache-1")
    if (!cache.isDirectory || cache.canonicalFile != cache.absoluteFile) return emptyList()
    val key = Regex("[a-f0-9]{32,64}")
    val cutoff = now - TimeUnit.DAYS.toMillis(30)
    return cache.listFiles().orEmpty().filter {
        key.matches(it.name) && it.isFile && it.canonicalFile == it.absoluteFile && it.lastModified() in 1L..cutoff
    }
}

private fun resources(context: Context): String {
    val info = ActivityManager.MemoryInfo()
    requireNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(info)
    val battery = requireNotNull(context.getSystemService(BatteryManager::class.java))
    val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    return "RAM available ${info.availMem / 1048576} of ${info.totalMem / 1048576} MiB · storage free " +
        "${context.filesDir.usableSpace / 1048576} MiB · ${Runtime.getRuntime().availableProcessors()} CPU cores" +
        (if (percent in 0..100) " · battery $percent%" else "")
}

@Composable
internal fun ProjectChecks(run: DevelopmentRun, owner: CoroutineScope) {
    val idle = run.loaded && !run.active
    var opened by remember { mutableStateOf(false) }
    OutlinedButton({ opened = !opened },Modifier.fillMaxWidth()) { Text("Project health & dependencies") }
    if (!opened) return
    var report by remember { mutableStateOf("") }
    var library by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("app/build.gradle.kts") }
    var migrationCompile by remember { mutableStateOf("") }
    var migrationTarget by remember { mutableStateOf("") }
    var showSdkMigration by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<List<LibraryUse>?>(null) }
    var snapshot by remember { mutableIntStateOf(1) }
    var healthHistory by remember(run.workspace) { mutableStateOf<List<HealthSample>>(emptyList()) }
    LaunchedEffect(run.workspace) {
        healthHistory = withContext(Dispatchers.IO) { runCatching { readHealth(run.records.read("health-runs")["entries"]) }.getOrDefault(emptyList()) }
    }
    @Composable fun action(title: String, block: suspend DevelopmentRun.() -> Unit) {
        OutlinedButton({ run.launch(owner,title,block) },enabled = idle) { Text(title) }
    }
    ProjectBackupControls(run,owner)
    LicensePolicyPanel(run,owner)
    ProjectFlagPanel(run,owner)
    EnvironmentProfilePanel(run,owner)
    StaticSecurityPanel(run,owner)
    Note("Run trusted build/test commands from Develop. Android projects also run lint and check for a release bundle. Nothing runs on a schedule.")
    if (healthHistory.isNotEmpty()) {
        SectionHeading("Recent verification")
        val evidence = healthHistory.first()
        Note("Latest run · ${evidence.results.count { it.value }} of ${evidence.results.size} passed · project ${evidence.projectFingerprint.take(8)}")
        healthChanges(healthHistory)?.let { (regressions, recovered) ->
            if (regressions.isNotEmpty()) Note("New failures · " + regressions.joinToString())
            if (recovered.isNotEmpty()) Note("Recovered · " + recovered.joinToString())
            if (regressions.isEmpty() && recovered.isEmpty()) Note("Same outcome as the previous run of these checks.")
        }
        healthHistory.take(5).forEach { sample ->
            val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(sample.at))
            Note("$time · " + sample.results.entries.joinToString(" · ") { (kind, ok) ->
                kind.name + if (ok) " passed" else " failed"
            })
        }
    }
    action("Run health check") {
        val files = withContext(Dispatchers.IO) { projectSources(storage) }
        val android = files.values.any { "com.android.application" in it }
        val entries = dependencies(files)
        val conflicts = entries.groupBy { it.artifact }.filterValues { all -> all.map { it.version }.distinct().size > 1 }
        report = resources(app) + "\n${files.size} eligible files · ${entries.size} direct dependencies\n" +
            "Mixed versions · " + conflicts.keys.joinToString().ifEmpty { "none detected" } +
            "\nEditor diagnostics · " + diagnostics.size
        val checks = linkedMapOf(HealthCheckKind.Build to build, HealthCheckKind.Tests to tests)
        if (android) checks[HealthCheckKind.Lint] = "sh gradlew --max-workers=2 lintDebug"
        val results = linkedMapOf<HealthCheckKind,Boolean>()
        for ((label,script) in checks) {
            status = label.name
            val result = command(script)
            results[label] = result.ok
            report += "\n${label.name} · " + if (result.ok) "Passed" else "Failed\n" + result.text.takeLast(850)
        }
        healthHistory = withContext(Dispatchers.IO) {
            val source = sourceFingerprint(files)
            val contract = contentId(checks.entries.joinToString("\n") { (label, script) ->
                label.name + "\u0000" + script
            }.toByteArray())
            val sample = HealthSample(System.currentTimeMillis(), source, contract, files.size, entries.size, conflicts.size, results)
            val next = newerHealth(readHealth(records.read("health-runs")["entries"]), sample)
            records.save("health-runs", mapOf("entries" to encodeHealth(next)))
            next
        }
        if (android) {
            val root = (storage as? com.astracode.filesystem.FileManagementSystem)?.rootDirectory?.toFile()
            val exists = withContext(Dispatchers.IO) { root?.let { runCatching { releaseOutput(it,"app","release",true) }.isSuccess } }
            report += if (exists == true) "\nRelease AAB found. Verify its signature before upload." else "\nNo default app release AAB found"
        }
        event(report)
        check(results.values.all { it }) { "Some checks failed. See the report." }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        action("Refresh architecture memory") {
            val snapshot = withContext(Dispatchers.IO) {
                val paths = requireNotNull(chatSnapshot(storage)) { "The project scan did not finish. Existing memory was kept." }.keys
                val scripts = paths.filter { it.substringAfterLast('/') in setOf("build.gradle","build.gradle.kts") }
                    .filter { path -> path.length <= 175 && path.split('/').all { it.matches(Regex("[A-Za-z0-9_.-]{1,50}")) &&
                        !it.startsWith('.') && it !in setOf("build","node_modules","target","vendor") } && !isSigningMaterial(path) && cleaned(path) == path }
                    .sorted().take(20).mapNotNull { path ->
                        runCatching { projectText(storage,path) }.getOrNull()?.takeIf { it.length <= 65_536 }?.let { path to it }
                    }.toMap()
                indexProjectArchitecture(paths,System.currentTimeMillis(),scripts).also {
                    ProjectArchitectureMemory(app,workspace).save(it)
                }
            }
            report = "Saved a local architecture snapshot. No files or facts were sent.\n" + snapshot.facts.joinToString("\n")
        }
        action("Dependency graph") { report = withContext(Dispatchers.IO) { dependencyGraph(projectSources(storage)).take(24000) } }
        action("Scan with OSV") { confirm = withContext(Dispatchers.IO) { dependencies(projectSources(storage)) } }
        action("Resources & usage") {
            report = withContext(Dispatchers.IO) { resources(app) + "\n" + AiConversationStore(app).use { it.usageReport(workspace) } + "\n" + developmentUsage.report() }
        }
        action("Gradle cache size") { report = command("du -sh \"\$GRADLE_USER_HOME/caches\"").text }
        action("Clean old build outputs") {
            val home = withContext(Dispatchers.IO) { TermuxShell.get(app).home }
            val now = System.currentTimeMillis()
            val (old, bytes) = withContext(Dispatchers.IO) {
                val files = staleBuildEntries(home, now)
                files.toSet() to files.sumOf { it.length() }
            }
            report = "${old.size} cached task outputs older than 30 days · ${bytes / 1048576} MiB"
            if (old.isNotEmpty() && gate.review("Clear old Gradle cache entries?",
                    "$report. This affects all local projects. Stop other builds first. Downloaded dependencies will stay.", "Clear")) {
                val removed = withContext(Dispatchers.IO) {
                    staleBuildEntries(home, now).count { it in old && it.delete() }
                }
                report = "Removed $removed of ${old.size} old task outputs"
            }
        }
    }
    ProjectIntegrityBaseline(run,owner)
    RegressionBisector(run,owner)
    action("Scan local credential patterns") {
        val local = storage as? com.astracode.filesystem.FileManagementSystem ?: error("Choose a private workspace for local credential inspection.")
        val scan = withContext(Dispatchers.IO) {
            val files = requireNotNull(chatSnapshot(storage)) { "Workspace enumeration incomplete; no clean result claimed." }
            scanWorkspaceSecrets(local,files)
        }
        report = scan.report()
    }
    action("Preview declared dependency SBOM") {
        check(!dirty() && !pending) { "Save open drafts and finish the pending review first." }
        val path = "astra-sbom.cdx.json"
        val inventory = withContext(Dispatchers.IO) {
            require(!storage.exists(path)) { "An SBOM already exists. Preserve or rename it before creating a new inventory." }
            declaredGradleSbom(projectSources(storage))
        }
        require(inventory.count > 0) { "No supported fixed literal Gradle dependencies found." }
        reviewMode = null
        preview = listOf(Revision(path,null,inventory.json))
        report = "Declared CycloneDX SBOM · ${inventory.count} direct coordinates in ${inventory.inspectedScripts} inspected scripts, ${inventory.skippedScripts} skipped. Incomplete by design; no resolved/transitive verification. Review the proposed new file before saving. Nothing sent online."
    }
    confirm?.let { values ->
        AlertDialog(onDismissRequest = { confirm = null },title = { Text("Check public advisories?") },
            text = { Text("Share up to 100 Maven package names and versions with api.osv.dev. Names may include private dependencies. No project files are uploaded.") },
            confirmButton = { TextButton({
                confirm = null
                run.launch(owner,"OSV") { report = withContext(Dispatchers.IO) { advisoryReport(values) }.take(24000) }
            }) { Text("Check") } },dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
    Note("Manage literal dependencies. To align mixed versions, enter group:artifact and a fixed version. Review changes and re-run checks; catalogs and transitive conflicts need separate review.")
    OutlinedTextField(target,{ target = it.take(220) },singleLine = true,label = { Text("Gradle script") },enabled = idle)
    OutlinedTextField(library,{ library = it.trim().take(240) },singleLine = true,label = { Text("group:artifact[:version]") },enabled = idle)
    OutlinedTextField(replacement,{ replacement = it.trim().take(90) },singleLine = true,label = { Text("New version · leave empty to add") },enabled = idle)
    action("Preview dependency change") {
        require(target.endsWith(".gradle.kts") || target.endsWith(".gradle"))
        val match = requireNotNull(coordinate.matchEntire(library)) { "Enter a literal Maven coordinate" }
        val old = withContext(Dispatchers.IO) { requireNotNull(projectText(storage,target)) }
        val next = if (replacement.isEmpty()) {
            require(dependencies(mapOf(target to old)).none { it.artifact == match.groupValues[1] }) { "Already declared. Enter a new version." }
            old.trimEnd() + "\n\ndependencies {\n    implementation(\"$library\")\n}\n"
        } else {
            require(replacement.matches(Regex("[a-zA-Z0-9_.+-]+")))
            replaceUnique(old,library,match.groupValues[1] + ":" + replacement)
        }
        reviewMode = null
        preview = listOf(Revision(target,old,next))
        report = "Review the proposed change below"
    }
    action("Preview mixed-version alignment") {
        val artifact = library
        val selectedVersion = replacement
        val files = withContext(Dispatchers.IO) { projectSources(storage) }
        val proposed = withContext(Dispatchers.Default) { alignGradleLiteralVersions(files, artifact, selectedVersion) }
        reviewMode = null
        preview = proposed
        report = "Review ${proposed.size} Gradle script changes. This aligns direct literal declarations only; it does not run Gradle."
    }
    TextButton(onClick = { showSdkMigration = !showSdkMigration },enabled = idle) {
        Text(if (showSdkMigration) "Hide Android SDK migration" else "Android SDK migration")
    }
    if (showSdkMigration) {
    Note("Inspect the selected Gradle script’s direct compile/min/target literals before raising SDK levels. No installation or compatibility claim is made.")
    OutlinedTextField(migrationCompile,{ migrationCompile = it.filter(Char::isDigit).take(3) },singleLine = true,
        label = { Text("New compile SDK") },enabled = idle)
    OutlinedTextField(migrationTarget,{ migrationTarget = it.filter(Char::isDigit).take(3) },singleLine = true,
        label = { Text("New target SDK") },enabled = idle)
    action("Preview Android SDK migration") {
        val compile = migrationCompile.toIntOrNull() ?: error("Enter the new compile SDK.")
        val desired = migrationTarget.toIntOrNull() ?: error("Enter the new target SDK.")
        val old = withContext(Dispatchers.IO) { requireNotNull(projectText(storage,target)) }
        val proposed = withContext(Dispatchers.Default) { previewAndroidSdkMigration(target,old,compile,desired) }
        reviewMode = null
        preview = listOf(proposed)
        report = "Review SDK migration. Existing min SDK is preserved. Rebuild and test behavior; toolchain and plugin upgrades are separate."
    }
    }
    Note("Three encrypted source snapshots. Excludes generated, binary and sensitive files. Maximum 4 MiB per slot.")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ snapshot = snapshot%3+1 },enabled = idle) { Text("Slot $snapshot") }
        action("Save snapshot") {
            check(!dirty() && !pending)
            withContext(Dispatchers.IO) {
                val slot = "source-$snapshot"
                if (records.read(slot).isNotEmpty()) check(withContext(Dispatchers.Main) { gate.review("Replace snapshot?", "Replace slot $snapshot with the current source files.", "Replace") })
                records.save(slot,projectSources(storage) + ("@time" to System.currentTimeMillis().toString()))
            }
            report = "Saved source snapshot $snapshot"
        }
        action("Review restore") {
            check(!dirty() && !pending)
            reviewMode = null
            preview = withContext(Dispatchers.IO) {
                val slot = records.read("source-$snapshot")
                require("@time" in slot) { "Empty snapshot slot" }
                sourceChanges(projectSources(storage),slot - "@time")
            }
            report = "Restore would change ${preview.size} files. Review additions and deletions below."
        }
    }
    if (report.isNotEmpty()) SelectionContainer { Note(report) }
}
