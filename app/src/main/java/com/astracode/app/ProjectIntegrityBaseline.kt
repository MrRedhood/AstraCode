package com.astracode.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.astracode.app.storage.WorkspaceSafety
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
    Note("Opt in by naming saved source/config files. Stores encrypted path and text fingerprint only, not file contents. A changed fingerprint may be a legitimate edit; no automatic repair.")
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
                makeIntegrityBaseline(selected) { path -> projectText(storage,path) }.also { records.save(slot,it) }
            }
            report = "Recorded ${baseline.size} important-file fingerprints."
        }
    },enabled = idle && paths.isNotBlank()) { Text("Record reviewed baseline") }
    OutlinedButton(onClick = {
        run.launch(owner,"Check important-file integrity") {
            val compared = withContext(Dispatchers.IO) {
                val saved = records.read(slot)
                require(saved.isNotEmpty()) { "Record a baseline first." }
                compareIntegrityBaseline(saved) { path -> projectText(storage,path) }
            }
            report = "Saved source comparison · " + compared.values.count { it == IntegrityFinding.Unchanged } +
                " unchanged of ${compared.size}.\n" + compared.entries.joinToString("\n") { "${it.key} · ${it.value.name}" }
        }
    },enabled = idle) { Text("Check saved baseline") }
    OutlinedButton(onClick = {
        run.launch(owner,"Remove integrity baseline") {
            check(gate.review("Remove stored fingerprints?", "Only the integrity baseline is removed. Project source files are unchanged.", "Remove"))
            withContext(Dispatchers.IO) { records.save(slot,emptyMap()) }
            report = "Baseline removed."
        }
    },enabled = idle) { Text("Remove baseline") }
    if (report.isNotBlank()) Text(report)
}
