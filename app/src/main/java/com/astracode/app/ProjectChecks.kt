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
    var confirm by remember { mutableStateOf<List<LibraryUse>?>(null) }
    var snapshot by remember { mutableIntStateOf(1) }
    @Composable fun action(title: String, block: suspend DevelopmentRun.() -> Unit) {
        OutlinedButton({ run.launch(owner,title,block) },enabled = idle) { Text(title) }
    }
    Note("The health check runs the build and tests configured in Develop. Android projects also run lint and check for a release bundle.")
    action("Run health check") {
        val files = withContext(Dispatchers.IO) { projectSources(storage) }
        val android = files.values.any { "com.android.application" in it }
        val entries = dependencies(files)
        val conflicts = entries.groupBy { it.artifact }.filterValues { all -> all.map { it.version }.distinct().size > 1 }
        report = resources(app) + "\n${files.size} eligible files · ${entries.size} direct dependencies\n" +
            "Mixed versions · " + conflicts.keys.joinToString().ifEmpty { "none detected" } +
            "\nEditor diagnostics · " + diagnostics.size
        val checks = linkedMapOf("Build" to build,"Tests" to tests)
        if (android) checks["Lint"] = "sh gradlew --max-workers=2 lintDebug"
        var failed = false
        for ((label,script) in checks) {
            status = label
            val result = command(script)
            report += "\n$label · " + if (result.ok) "Passed" else "Failed\n" + result.text.takeLast(850)
            if (!result.ok) failed = true
        }
        if (android) {
            val root = (storage as? com.astracode.filesystem.FileManagementSystem)?.rootDirectory?.toFile()
            val exists = withContext(Dispatchers.IO) { root?.let { runCatching { releaseOutput(it,"app","release",true) }.isSuccess } }
            report += if (exists == true) "\nRelease AAB found. Verify its signature before upload." else "\nNo default app release AAB found"
        }
        event(report)
        check(!failed) { "Some checks failed. See the report." }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        action("Dependency graph") { report = withContext(Dispatchers.IO) { dependencyGraph(projectSources(storage)).take(24000) } }
        action("Scan with OSV") { confirm = withContext(Dispatchers.IO) { dependencies(projectSources(storage)) } }
        action("Resources & usage") {
            report = withContext(Dispatchers.IO) { resources(app) + "\n" + AiConversationStore(app).use { it.usageReport(workspace) } }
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
    confirm?.let { values ->
        AlertDialog(onDismissRequest = { confirm = null },title = { Text("Check public advisories?") },
            text = { Text("Share up to 100 Maven package names and versions with api.osv.dev. Names may include private dependencies. No project files are uploaded.") },
            confirmButton = { TextButton({
                confirm = null
                run.launch(owner,"OSV") { report = withContext(Dispatchers.IO) { advisoryReport(values) }.take(24000) }
            }) { Text("Check") } },dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
    Note("Manage literal dependencies. Use the source preview to apply changes and run a build to resolve them.")
    OutlinedTextField(target,{ target = it.take(220) },singleLine = true,label = { Text("Gradle script") },enabled = idle)
    OutlinedTextField(library,{ library = it.trim().take(240) },singleLine = true,label = { Text("group:artifact:version") },enabled = idle)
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
