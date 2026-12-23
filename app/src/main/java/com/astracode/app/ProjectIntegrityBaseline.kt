package com.astracode.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.channels.Channels
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class IntegrityFinding { Unchanged, Changed, Missing, Unreadable }

internal fun integrityPaths(input: String): List<String> {
    val paths = input.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
    require(paths.size in 1..20) { "Enter one to twenty saved text paths." }
    return paths.map { path ->
        val safe = WorkspaceSafety.validatePath(path)
        require(safe == path && path.length <= 240 && cleaned(path) == path && path.none(Char::isISOControl) &&
            isAiWorkspaceTextFile(path) && !isSigningMaterial(path)) { "Use safe source paths, not credential material." }
        safe
    }.sorted()
}

/** Fingerprints must use uncached bytes: an external same-size edit can share a filesystem timestamp. */
internal fun readIntegrityText(storage: WorkspaceStorage,path: String): String? {
    require(integrityPaths(path).single() == path)
    val root = (storage as? FileManagementSystem)?.rootDirectory?.toFile()?.canonicalFile
        ?: error("Use a private workspace for integrity monitoring.")
    val file = File(root,path)
    require(file.canonicalFile == file.absoluteFile) { "Symbolic links are not monitored." }
    if (!file.exists()) return null
    val length = file.length()
    val at = file.lastModified()
    require(file.isFile && length in 0L..524_288L)
    val bytes = ByteArray(length.toInt())
    Files.newByteChannel(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use { channel ->
        Channels.newInputStream(channel).use { input ->
            var read = 0
            while (read < bytes.size) {
                val n = input.read(bytes,read,bytes.size-read)
                require(n > 0)
                read += n
            }
            require(input.read() == -1)
        }
    }
    require(file.length() == length && file.lastModified() == at)
    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    require(!text.startsWith('\uFEFF') && cleaned(text) == text) { "Protected source." }
    return text
}

internal fun makeIntegrityBaseline(paths: List<String>,read: (String)->String?): Map<String,String> =
    paths.associateWith { path ->
        val source = requireNotNull(read(path)) { "Every selected source file must exist." }
        require(source.length <= 524_288 && cleaned(source) == source) { "Only bounded non-sensitive text files can be recorded." }
        contentId(source.toByteArray(Charsets.UTF_8))
    }

internal fun compareIntegrityBaseline(baseline: Map<String,String>,read: (String)->String?): Map<String,IntegrityFinding> {
    require(baseline.size in 1..20 && integrityPaths(baseline.keys.joinToString("\n")).toSet() == baseline.keys)
    return baseline.toSortedMap().mapValues { (path,hash) ->
        val current = runCatching { read(path) }
        if (current.isFailure) IntegrityFinding.Unreadable
        else {
            val source = current.getOrNull()
            when {
                source == null -> IntegrityFinding.Missing
                source.length > 524_288 || cleaned(source) != source -> IntegrityFinding.Unreadable
                contentId(source.toByteArray(Charsets.UTF_8)) == hash -> IntegrityFinding.Unchanged
                else -> IntegrityFinding.Changed
            }
        }
    }
}

@Composable
internal fun ProjectIntegrityBaseline(run: DevelopmentRun, owner: CoroutineScope) {
    var open by remember(run.workspace) { mutableStateOf(false) }
    var paths by remember(run.workspace) { mutableStateOf("") }
    var report by remember(run.workspace) { mutableStateOf("") }
    val slot = "important-file-baseline"
    OutlinedButton(onClick = { open = !open }) { Text("Important-file integrity baseline") }
    if (!open) return
    val idle = run.loaded && !run.active
    Note("Opt in by naming saved private-workspace source/config files. Stores encrypted path and text fingerprint only, not file contents. A changed fingerprint may be a legitimate edit; no automatic repair.")
    OutlinedTextField(paths,{ paths = it.take(4_820) },label = { Text("Important relative file paths, one per line") },
        enabled = idle,modifier = Modifier.fillMaxWidth(),maxLines = 5)
    OutlinedButton(onClick = {
        val input = paths
        run.launch(owner,"Capture integrity baseline") {
            val selected = integrityPaths(input)
            val previous = withContext(Dispatchers.IO) { records.read(slot) }
            check(gate.review("Record important-file fingerprints?", (if (previous.isEmpty()) "Create" else "Replace") +
                " a local encrypted baseline for:\n" + selected.joinToString("\n") +
                "\nThis does not edit source files or send data.", "Record baseline"))
            require(!dirty()) { "Save open source drafts before capturing the baseline." }
            val baseline = withContext(Dispatchers.IO) {
                makeIntegrityBaseline(selected) { path -> readIntegrityText(storage,path) }.also { records.save(slot,it) }
            }
            configureBench(mapOf("integrityWatchTime" to "0","integrityWatchResult" to ""))
            report = "Recorded ${baseline.size} important-file fingerprints."
        }
    },enabled = idle && paths.isNotBlank()) { Text("Record reviewed baseline") }
    OutlinedButton(onClick = {
        run.launch(owner,"Check important-file integrity") {
            val compared = withContext(Dispatchers.IO) {
                val saved = records.read(slot)
                require(saved.isNotEmpty()) { "Record a baseline first." }
                compareIntegrityBaseline(saved) { path -> readIntegrityText(storage,path) }
            }
            report = "Saved source comparison · " + compared.values.count { it == IntegrityFinding.Unchanged } +
                " unchanged of ${compared.size}.\n" + compared.entries.joinToString("\n") { "${it.key} · ${it.value.name}" }
        }
    },enabled = idle) { Text("Check saved baseline") }
    OutlinedButton(onClick = {
        run.launch(owner,"Remove integrity baseline") {
            check(gate.review("Remove stored fingerprints?", "Only the integrity baseline is removed. Project source files are unchanged.", "Remove"))
            withContext(Dispatchers.IO) { records.save(slot,emptyMap()) }
            configureBench(mapOf("integrityWatch" to "off","integrityWatchTime" to "0","integrityWatchResult" to ""))
            report = "Baseline removed."
        }
    },enabled = idle) { Text("Remove baseline") }
    val watching = run.benchSettings["integrityWatch"] == "on"
    OutlinedButton(onClick = {
        run.launch(owner,"Configure integrity watch") {
            if (!watching) require(withContext(Dispatchers.IO) { records.read(slot).isNotEmpty() }) { "Record a baseline first." }
            configureBench(mapOf("integrityWatch" to if (watching) "off" else "on",
                "integrityWatchTime" to "0","integrityWatchResult" to ""))
        }
    },enabled = idle) { Text(if (watching) "Disable open-project integrity watch" else "Enable open-project integrity watch") }
    Note("Optional watch checks saved files every minute while this project is open and idle. No background service, commands, repairs or network.")
    run.benchSettings["integrityWatchResult"]?.takeIf(String::isNotBlank)?.let { Text("Latest watch result:\n" + it) }
    run.benchSettings["integrityWatchTime"]?.toLongOrNull()?.takeIf { it > 0 }?.let {
        Note("Last checked " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)))
    }
    if (report.isNotBlank()) Text(report)
}

internal fun integrityWatchDue(enabled: Boolean,idle: Boolean,last: Long,now: Long): Boolean =
    enabled && idle && (last <= 0 || now < last || now-last >= 60_000L)

internal suspend fun DevelopmentRun.checkIntegrityWatch(now: Long) {
    if (!integrityWatchDue(benchSettings["integrityWatch"] == "on",!active && !pending && loaded && !dirty(),
            benchSettings["integrityWatchTime"]?.toLongOrNull() ?: 0L,now)) return
    val result = withContext(Dispatchers.IO) {
        val baseline = records.read("important-file-baseline")
        if (baseline.isEmpty()) "No recorded baseline."
        else {
            val findings = compareIntegrityBaseline(baseline) { path -> readIntegrityText(storage,path) }
            val changed = findings.filterValues { it != IntegrityFinding.Unchanged }
            if (changed.isEmpty()) "All ${findings.size} recorded fingerprints unchanged."
            else changed.entries.joinToString("\n") { "${it.key} · ${it.value.name}" }.take(6000)
        }
    }
    if (active || pending || dirty() || benchSettings["integrityWatch"] != "on") return
    val previous = benchSettings["integrityWatchResult"].orEmpty()
    configureBench(mapOf("integrityWatchTime" to now.toString(),"integrityWatchResult" to result))
    if (result != previous) event("Integrity watch · " + result.take(1200))
}
