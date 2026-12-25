package com.astracode.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.DeveloperExtension
import com.astracode.connectors.DeveloperExtensions
import com.astracode.connectors.Snippet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class ExtensionShelf(context: Context, workspace: String) {
    val workspaceId=workspace
    private val root = File(context.filesDir, "extensions")
    private val preferences = context.getSharedPreferences("extension_flags", Context.MODE_PRIVATE)
    var installed by mutableStateOf(DeveloperExtensions.bundled)
        private set
    var enabled by mutableStateOf(preferences.getStringSet("enabled", setOf("kotlin", "web")).orEmpty().toSet())
        private set
    var error by mutableStateOf<String?>(null)
    private val localKey = "project_skills_" + workspace
    private var local by mutableStateOf(preferences.getStringSet(localKey, null)?.toSet())
    val customized get() = local != null
    fun selected(item: DeveloperExtension): Boolean =
        item.id in (if (item.skill != null) local ?: enabled else enabled)

    fun setProjectSkills(ids: Set<String>?) {
        require(ids == null || (ids.all { id -> installed.any { it.id == id && it.skill != null } }))
        local = ids?.toSet()
        preferences.edit().putStringSet(localKey, local).apply()
        error = null
    }

    val active get() = installed.filter { selected(it) }
    val skills get() = active.filter { it.skill != null }

    fun withSkills(task: String): String = skillContext(task, skills)

    fun toggle(item: DeveloperExtension, value: Boolean) {
        if (customized && item.skill != null) {
            val ids = skills.map { it.id }.toSet()
            setProjectSkills(if (value) ids + item.id else ids - item.id)
            return
        }
        enabled = if (value) enabled + item.id else enabled - item.id
        preferences.edit().putStringSet("enabled", enabled).apply()
        error = null
    }

    private val hub = com.astracode.connectors.WorkspaceHub(context)
    val library = AgentLibrary(context,workspace)
    val customTools = CustomToolRegistry(ProjectRecords(context,workspace))
    val mcp=McpWorkspaceRuntime()
    private val writing = kotlinx.coroutines.sync.Mutex()

    fun catalog(filter: String): String {
        val query = filter.trim().takeUnless { it == "all" }.orEmpty()
        val agents = library.agents.map { it.name + " · " + it.purpose }.filter { it.contains(query, true) }
        val skills = this.skills.filter { it.name.contains(query,true) || it.id.contains(query,true) }
        return "Agents\n" + agents.joinToString("\n") + "\nSkills\n" +
            skills.joinToString("\n") { it.name + " · " + it.id }
    }

    fun readSkill(name: String): String {
        val entry = resolveSelectedSkill(skills,name)
        return requireNotNull(entry) { "Select this skill in the current workspace; use CATALOG for its exact name or ID" }.skill!!
    }

    private fun saveDocument(bytes: ByteArray, fallback: String): Boolean {
        val label = fallback.replace(Regex("[^a-zA-Z0-9_.-]"), "_").take(90).ifBlank { "Skill" }
        val ext = DeveloperExtensions.parse("$label.md",bytes.inputStream())
        require(ext.name.none { it.isISOControl() } && ext.name.none { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
        root.mkdirs()
        val files = root.listFiles().orEmpty()
        if (files.any { it.name.startsWith(ext.digest + "-") }) return false
        require(files.count { it.extension == "md" } < 200) { "Remove a saved skill first" }
        val staged = File.createTempFile("skill-", ".tmp", root)
        try {
            staged.writeBytes(bytes)
            check(staged.renameTo(File(root,ext.digest + "-" + label + ".md"))) { "Cannot save skill" }
        } finally { staged.delete() }
        return true
    }

    suspend fun addSkills(name: String, value: String, github: Boolean): String = writing.withLock {
        try {
            withContext(Dispatchers.IO) {
                val task = kotlinx.coroutines.currentCoroutineContext()
                if (github) hub.installSkills(name,value) { doc ->
                    task.ensureActive()
                    saveDocument(doc.content,doc.path.substringBeforeLast('/',"Skill").substringAfterLast('/'))
                } else {
                    val title = name.trim()
                    require(title.length in 1..96 && title.none { it.isISOControl() || it == '"' || it == '\'' })
                    require(value.isNotBlank() && value.length <= 8192) { "Enter up to 8,192 characters" }
                    require(!com.astracode.connectors.AiSecretRedactor.redact("$title\n$value").wasRedacted) {
                        "Remove credentials before saving"
                    }
                    val content = "---\nname: $title\n---\n" + value.trim()
                    if (saveDocument(content.toByteArray(),title)) "Saved $title in Skills" else "Already installed"
                }
            }
        } finally { withContext(kotlinx.coroutines.NonCancellable) { reload() } }
    }

    suspend fun reload() {
        val result = withContext(Dispatchers.IO) {
            root.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}-.+")) }
                .sortedBy { it.name }.let { files ->
                    files.filter { it.extension == "md" }.take(200) + files.filter { it.extension != "md" }.take(20)
                }.map { file ->
                    runCatching {
                        val ext = file.inputStream().use { DeveloperExtensions.parse(file.name.substringAfter('-'), it) }
                        check(ext.digest == file.name.substringBefore('-'))
                        ext
                    }
                }
        }
        installed = DeveloperExtensions.bundled + result.mapNotNull { it.getOrNull() }
        if (result.any { it.isFailure }) error = "Ignored a damaged extension."
    }

    suspend fun inspect(context: Context, uri: Uri): Pair<DeveloperExtension, File> = withContext(Dispatchers.IO) {
        val filename = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: error("Missing file name")
        val safeName = filename.takeLast(150).replace(Regex("[^a-zA-Z0-9_.-]"), "_")
        val temp = File.createTempFile("import-", ".tmp", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    var size = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        require(size <= 5 * 1024 * 1024) { "Choose a package under 5 MiB" }
                        out.write(buffer, 0, n)
                    }
                }
            }
            val extension = temp.inputStream().use { DeveloperExtensions.parse(safeName, it) }
            val staged = File(temp.parentFile, temp.name + "-" + safeName)
            check(temp.renameTo(staged))
            extension to staged
        } finally {
            temp.delete()
        }
    }

    suspend fun install(ext: DeveloperExtension, staged: File) {
        require(installed.none { it.id == ext.id }) { "Already installed" }

        withContext(Dispatchers.IO) {
            root.mkdirs()
            val markdown = staged.extension == "md"
            require(root.listFiles().orEmpty().count { (it.extension == "md") == markdown } <
                (if (markdown) 200 else 20)) { "Remove an extension first" }
            val dest = File(root, ext.digest + "-" + staged.name.substringAfter(".tmp-"))
            check(staged.renameTo(dest)) { "Cannot save the extension" }
        }
        reload()
        check(installed.any { it.digest == ext.digest }) { "Extension failed verification after install" }
    }

    suspend fun installGenerated(draft: SnippetPluginDraft, cache: File) = writing.withLock {
        val staged = withContext(Dispatchers.IO) {
            val temporary = File.createTempFile("snippet-", ".tmp", cache)
            val target = File(cache, temporary.name + "-" + draft.filename)
            try {
                temporary.writeText(draft.artifact())
                val extension = temporary.inputStream().use { DeveloperExtensions.parse(draft.filename, it) }
                check(extension.skill == null && extension.snippets.size == 1)
                check(temporary.renameTo(target)) { "Could not stage the snippet" }
                extension to target
            } finally {
                temporary.delete()
            }
        }
        try { install(staged.first, staged.second) }
        finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { staged.second.delete() } }
    }

    suspend fun remove(item: DeveloperExtension) {
        require(item !in DeveloperExtensions.bundled)
        withContext(Dispatchers.IO) {
            root.listFiles().orEmpty().filter { it.name.startsWith(item.digest + "-") }
                .forEach { check(it.delete()) { "Cannot remove the extension" } }
        }
        // Reinstalling the same archive must never re-enable it in a different project.
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith("project_skills_") }.forEach { key ->
            val ids = preferences.getStringSet(key, null).orEmpty()
            if (item.id in ids) editor.putStringSet(key, ids - item.id)
        }
        enabled = enabled - item.id
        local = local?.minus(item.id)
        editor.putStringSet("enabled", enabled).apply()
        reload()
    }
}

@Composable
internal fun ExtensionsPanel(shelf: ExtensionShelf) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var staged by remember { mutableStateOf<Pair<DeveloperExtension, File>?>(null) }
    var detail by remember { mutableStateOf<DeveloperExtension?>(null) }
    var generator by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { shelf.inspect(context, uri) }.onSuccess { staged = it }
                .onFailure { shelf.error = it.message ?: "Could not read package" }
        }
    }
    DisposableEffect(staged) {
        val temp = staged?.second
        onDispose { temp?.delete() }
    }
    OutlinedButton({ picker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth().testTag("import-extension")) {
        Text("Import extension or skill")
    }
    OutlinedButton({ generator = true }, Modifier.fillMaxWidth().testTag("snippet-plugin-generator")) { Text("Generate snippet plugin") }
    if (generator) SnippetPluginGenerator(shelf) { generator = false }
    Note("VSIX snippets, .code-snippets, SKILL.md or a skill ZIP. Imported code never runs automatically.")
    shelf.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    var search by remember { mutableStateOf("") }
    for (skill in listOf(false, true)) {
        SectionHeading(when {
            !skill -> "Editor snippets"
            shelf.customized -> "Project skills"
            else -> "Shared skills"
        })
        if (skill) {
            SkillActions(shelf)
            Row {
                TextButton({ shelf.setProjectSkills(shelf.installed.filter { it.skill != null }.map { it.id }.toSet()) }) { Text("Select all") }
                TextButton({ shelf.setProjectSkills(emptySet()) }) { Text("Clear all") }
            }
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find a skill") })
            Note("Skills accompany chat and agent requests across providers.")
            TextButton({ shelf.setProjectSkills(if (shelf.customized) null else shelf.skills.map { it.id }.toSet()) }) {
                Text(if (shelf.customized) "Use shared skills" else "Customize for this project")
            }
        }
        shelf.installed.filter { (it.skill != null) == skill && (!skill || it.name.contains(search,true)) }.forEach { item ->
            ActionRow(item.name, if (skill) "View instructions" else "${item.snippets.size} snippets", { detail = item }) {
                Switch(checked = shelf.selected(item), onCheckedChange = { shelf.toggle(item, it) })
            }
        }
    }
    val item = staged?.first ?: detail
    if (item != null) {
        val pending = staged
        val close = { detail = null; staged = null }
        AlertDialog(
            onDismissRequest = close, title = { Text(item.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Note("Version ${item.version}")
                    if (pending != null) Note("After installation, enable this extension with its switch.")
                    if (item.digest.length == 64) Note("SHA-256 · ${item.digest}")
                    item.skill?.let { Text(it) }
                    item.snippets.take(20).forEach { snippet ->
                        Text(snippet.prefix + " · " + snippet.title)
                        Text(snippet.body.take(500), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (pending != null) TextButton({
                    scope.launch {
                        runCatching { shelf.install(item, pending.second) }.onFailure { shelf.error = it.message }
                        close()
                    }
                }) { Text("Install") }
                else if (item !in DeveloperExtensions.bundled) TextButton({
                    scope.launch { runCatching { shelf.remove(item) }.onFailure { shelf.error = it.message }; close() }
                }) { Text("Uninstall") }
            },
            dismissButton = { TextButton(close) { Text("Close") } },
        )
    }
}

@Composable
internal fun SnippetPicker(snippets: List<Snippet>, onInsert: (Snippet) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Insert snippet") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search snippets") }, singleLine = true)
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (snippets.isEmpty()) Note("Enable a snippet pack for this language in Extensions.")
                    snippets.filter { it.title.contains(query, true) || it.prefix.contains(query, true) }.take(60)
                        .forEach { ActionRow(it.title, it.prefix, { onInsert(it) }) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
    )
}
