package com.astracode.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal data class Contribution(val name: String, val body: String, val description: String? = null) {
    val type get() = if (description == null) "skill" else "agent"
    val recipe get() = description?.let { AgentRecipe(name,it,body) }
    val id get() = contentId((type + "\n" + name + "\n" + description.orEmpty() + "\n" + body).toByteArray())
    fun manifest(): JSONObject {
        val actions = recipe?.calls("example").orEmpty()
        val deps = actions.mapNotNull {
            when (it.tool) {
                ChatTool.SKILL -> "skill " + it.input
                ChatTool.INSTALL -> "package manager"
                ChatTool.TERMINAL -> "shell · " + it.input.substringBefore(' ')
                ChatTool.SEARCH,ChatTool.WEB -> "internet"
                else -> null
            }
        }
        return JSONObject().put("name",name).put("kind",type).put("description",description).put("body",body)
            .put("tools",JSONArray(actions.map { it.tool.name }.distinct()))
            .put("permissions",JSONArray(actions.map { it.tool.grant.name }.distinct()))
            .put("dependencies",JSONArray(deps.distinct()))
            .put("modes",JSONArray(if (recipe == null) listOf("instruction") else listOf("script","model")))
            .put("revision",id)
    }
    fun encode() = JSONObject().put("format",1).put("items",JSONArray().put(manifest())).toString(2)
}

internal fun readContributions(raw: String): List<Contribution> {
    require(raw.toByteArray().size <= 262144 && cleaned(raw) == raw) { "Use a credential-free manifest up to 256 KiB" }
    val obj = JSONObject(raw)
    require(obj.getInt("format") == 1) { "Unsupported manifest version" }
    val list = obj.getJSONArray("items")
    require(list.length() in 1..100)
    return List(list.length()) { i ->
        val entry = list.getJSONObject(i)
        val title = (entry.get("name") as String).trim()
        val body = (entry.get("body") as String).trim()
        require(title.length in 1..96 && body.length in 1..8192)
        val kind = entry.getString("kind")
        require(kind in setOf("agent","skill"))
        val description = if (kind == "agent") (entry.get("description") as String).trim() else null
        val item = Contribution(title,body,description)
        require((title+body+description.orEmpty()).none { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' || it == '\u0000' })
        require(title.none(Char::isISOControl) && description?.none(Char::isISOControl) != false)
        require(cleaned(body) == body)
        item.recipe?.calls("example")
        item
    }
}

@Composable
internal fun Exchange(shelf: ExtensionShelf) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var repo by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var remote by remember { mutableStateOf(listOf<Contribution>()) }
    var selected by remember { mutableStateOf<Contribution?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var exported by remember { mutableStateOf("") }
    val library = shelf.library
    val local = remember(library.agents,shelf.installed) {
        library.agents.map { Contribution(it.name,it.recipe,it.purpose) } +
            shelf.installed.mapNotNull { item -> item.skill?.let { Contribution(item.name,it) } }
    }
    fun load(action: suspend () -> String) {
        busy = true
        scope.launch {
            try { status = action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = cleaned(e.message ?: "Cannot load manifest") }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) load {
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { it.write(exported.toByteArray()) }
            }
            "Exported manifest"
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load {
            remote = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val text = StringBuilder()
                    val chars = CharArray(4096)
                    while (true) {
                        val count = reader.read(chars)
                        if (count < 0) break
                        text.append(chars,0,count)
                        require(text.length <= 262144)
                    }
                    readContributions(text.toString())
                }
            }
            "Select an item to review"
        }
    }
    OutlinedButton({ open = !open },Modifier.fillMaxWidth()) { Text("Agent and skill exchange") }
    if (!open) return
    Note("Browse installed items or load astracode.json from a GitHub repository. Each update requires review.")
    OutlinedTextField(repo,{ repo = it; remote = emptyList() },singleLine = true,label = { Text("owner/repository") })
    Row {
        TextButton({
            load {
                remote = withContext(Dispatchers.IO) { readContributions(WorkspaceHub(context).catalogFile(repo)) }
                "Review the selected revision"
            }
        },enabled = !busy && ProjectClone.githubUrl(repo) != null) { Text("Fetch catalog") }
        TextButton({ picker.launch(arrayOf("*/*")) },enabled = !busy) { Text("Import file") }
        if (remote.isNotEmpty()) TextButton({ remote = emptyList() }) { Text("Local") }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Note(status)
    OutlinedTextField(filter,{ filter = it },label = { Text("Search names") },singleLine = true)
    val items = remote.ifEmpty { local }
    var limit by remember(filter,items) { mutableIntStateOf(10) }
    val matches = items.filter { it.name.contains(filter,true) }
    matches.take(limit).forEach { item ->
        val current = local.firstOrNull { it.type == item.type && it.name.equals(item.name,true) }
        val info = when {
            remote.isEmpty() -> "Share or export"
            current == null -> "Review installation"
            current.id == item.id -> "Installed"
            else -> "Review update"
        }
        ActionRow(item.name,item.type + " · " + info,{ selected = item })
    }
    if (matches.size > limit) TextButton({ limit += 15 }) { Text("Show more") }
    selected?.let { item ->
        val prior = local.singleOrNull { it.type == item.type && it.name.equals(item.name,true) }
        val existing = shelf.installed.filter { it.skill != null && it.name.equals(item.name,true) }
        val builtin = if (item.recipe != null) specialists.any { it.name.equals(item.name,true) }
            else existing.any { it in DeveloperExtensions.bundled }
        val allow = !builtin && prior?.id != item.id && remote.isNotEmpty() && (item.recipe != null || existing.size <= 1)
        AlertDialog(onDismissRequest = { selected = null },title = { Text(item.name) },text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Note("Review all steps. A shell can modify files and use the network. Imported instructions may influence model behavior.")
                SelectionContainer { Text(item.encode(),style = MaterialTheme.typography.bodySmall) }
                if (prior != null && allow) Text(Revision(item.name,prior.body,item.body).diff())
                if (remote.isEmpty()) {
                    TextButton({ exported = item.encode(); save.launch("astracode.json") }) { Text("Export JSON") }
                    TextButton({
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,item.encode())
                        context.startActivity(Intent.createChooser(share,"Share " + item.name))
                    }) { Text("Share manifest") }
                }
            }
        },confirmButton = {
            if (allow) TextButton({
                selected = null
                load {
                    if (item.description != null) {
                        library.save(item.name,item.description + "\n" + item.body,prior?.recipe)
                    } else {
                        val result = shelf.addSkills(item.name,item.body,false)
                        existing.singleOrNull()?.let { old ->
                            if (shelf.installed.any { it.name == item.name && it.id != old.id && it.skill == item.body }) shelf.remove(old)
                        }
                        result
                    }
                }
            }) { Text(if (prior == null) "Install" else "Replace reviewed version") }
        },dismissButton = { TextButton({ selected = null }) { Text("Close") } })
    }
}
