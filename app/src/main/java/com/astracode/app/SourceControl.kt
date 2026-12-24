package com.astracode.app

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*

@Composable
internal fun SourceControl(storage: WorkspaceStorage, dirty: Boolean,initialGitDiff:AstraLink.GitDiff?=null,mutationGate:GitProMutationGate?=null) {
    var page by remember { mutableStateOf("Git") }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Git", "Git Pro", "GitHub", "SSH").forEach { name ->
            FilterChip(page == name, { page = name }, { Text(name) })
        }
    }
    when (page) {
        "Git" -> if (storage is FileManagementSystem) LocalGit(storage, dirty,initialGitDiff)
            else Note("Local Git needs a private project folder.")
        "Git Pro" -> if(storage is FileManagementSystem)GitProPanel(storage.rootDirectory.toFile(),dirty,mutationGate) else Note("Git Pro needs a private project folder.")
        "GitHub" -> GitHubBrowser()
        "SSH" -> SshProfiles()
    }
}

@Composable
private fun LocalGit(storage: FileManagementSystem, dirty: Boolean,initialGitDiff:AstraLink.GitDiff?=null) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("git_identity", Context.MODE_PRIVATE) }
    val git = remember(storage) { WorkspaceGit(storage.rootDirectory.toFile()) }
    val hooks = remember(storage) { GitProHooks(context,storage.rootDirectory.toFile()) }
    var summary by remember { mutableStateOf<GitSummary?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var review by remember { mutableStateOf<String?>(null) }
    var showGraph by remember(storage) { mutableStateOf(false) }
    var commit by remember { mutableStateOf(false) }
    var author by remember { mutableStateOf(prefs.getString("name", "").orEmpty()) }
    var mail by remember { mutableStateOf(prefs.getString("email", "").orEmpty()) }
    var title by remember { mutableStateOf("") }
    var count by remember { mutableIntStateOf(30) }
    val scope = rememberCoroutineScope()
    fun refresh(operation: () -> String = { "" }) {
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    operation() to (if (git.initialized()) git.summary() else null)
                }
                summary = result.second
                message = result.first
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { message = e.message ?: "Git operation failed" }
            finally { busy = false }
        }
    }
    LaunchedEffect(storage) { refresh() }
    if (dirty) Note("Git uses saved files. Save edits before staging.")
    if (message.isNotBlank()) Note(message)
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val state = summary
    var used by remember(storage,initialGitDiff){mutableStateOf(false)}
    LaunchedEffect(state,busy,initialGitDiff){
        val link=initialGitDiff?:return@LaunchedEffect
        if(!busy&&!used&&state!=null){used=true
            if(astraValidLink(link)&&link.path in (if(link.staged)state.staged else state.changed))review=withContext(Dispatchers.IO){git.diff(link.path,link.staged)}
            else message="Selected Git change no longer exists"
        }
    }
    if (!busy && state == null) {
        Button({ refresh { git.initialize(); "Repository created" } }) { Text("Initialize Git") }
    }
    if (state != null) {
        var fetch by remember { mutableStateOf(false) }
        TextButton({ fetch = !fetch }, enabled = !busy) { Text("Fetch from GitHub") }
        if (fetch) {
            Note("Updates origin branches only. SSH uses the terminal’s id_ed25519 key.")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                GitAuth.entries.forEach { method ->
                    TextButton({
                        fetch = false
                        refresh { fetchGitHub(context, storage.rootDirectory.toFile(), method) }
                    }, enabled = !busy) { Text(method.label) }
                }
            }
        }
        OutlinedCard(shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)){Text(state.branch, style = MaterialTheme.typography.titleMedium);Text("Local branch",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    IconButton({ refresh() }, enabled = !busy) { Icon(Icons.Filled.Refresh, "Refresh Git") }
                    Button({ commit = true }, enabled = !busy && state.staged.isNotEmpty() && state.conflicts.isEmpty()) { Text("Commit") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceVariant){Text(state.staged.size.toString()+" staged",Modifier.padding(8.dp),style=MaterialTheme.typography.labelMedium)}
                    Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceVariant){Text(state.changed.size.toString()+" changes",Modifier.padding(8.dp),style=MaterialTheme.typography.labelMedium)}
                    if(state.conflicts.isNotEmpty())Text(state.conflicts.size.toString()+" conflicts",color=MaterialTheme.colorScheme.error)
                }
            }
        }
        if (state.conflicts.isNotEmpty()) Text("Conflicts · " + state.conflicts.take(20).joinToString(), color = MaterialTheme.colorScheme.error)
        if (state.staged.isEmpty() && state.changed.isEmpty() && state.conflicts.isEmpty()) Note("Working tree clean")
        listOf(true, false).forEach { staged ->
            val files = if (staged) state.staged else state.changed
            if (files.isNotEmpty()) SectionHeading((if (staged) "Staged" else "Changes") + " · " + files.size)
            files.take(count).forEach { path ->
                ActionRow(path, "", {
                    if (!busy) scope.launch {
                        busy = true
                        runCatching { withContext(Dispatchers.IO) { AstraLink.GitDiff(path,staged).let{link->require(astraValidLink(link));git.diff(link.path,link.staged)} } }
                            .onSuccess { review = it }.onFailure { message = it.message.orEmpty() }
                        busy = false
                    }
                }) {
                    IconButton({
                        refresh { if (staged) git.unstage(path) else git.stage(path); "" }
                    }, enabled = !busy) {
                        Icon(if (staged) Icons.Filled.Remove else Icons.Filled.Add, if (staged) "Unstage $path" else "Stage $path")
                    }
                }
            }
            if (files.size > count) TextButton({ count += 30 }) { Text("Show more") }
        }
        if (state.history.isNotEmpty()) SectionHeading("History")
        TextButton(onClick = { showGraph = true },enabled = !busy) { Text("Commit graph") }
        state.history.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        if (commit) AlertDialog(onDismissRequest = { commit = false }, title = { Text("Commit ${state.staged.size} files") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Note(state.staged.joinToString("\n").take(2000))
                    OutlinedTextField(author, { author = it }, label = { Text("Author") }, singleLine = true)
                    OutlinedTextField(mail, { mail = it }, label = { Text("Email") }, singleLine = true)
                    OutlinedTextField(title, { title = it.take(4000) }, label = { Text("Commit message") })
                }
            },
            confirmButton = { TextButton({
                commit = false
                val values = Triple(author, mail, title)
                refresh {
                    hooks.beforeCommit(git,state)
                    val id = git.commit(state, values.first, values.second, values.third)
                    // A receipt persistence failure cannot turn a verified commit into a retryable commit failure.
                    val receiptStored=runCatching{hooks.afterCommit(id)}.getOrDefault(false)
                    prefs.edit().putString("name", values.first).putString("email", values.second).apply()
                    "Committed " + id.take(8)+if(receiptStored)"" else " · optional receipt could not be saved"
                }
                title = ""
            }, enabled = title.isNotBlank() && author.isNotBlank() && '@' in mail) { Text("Commit locally") } },
            dismissButton = { TextButton({ commit = false }) { Text("Cancel") } })
    }
    if (showGraph) CommitGraphDialog(git) { showGraph = false }
    review?.let {
        AlertDialog(onDismissRequest = { review = null }, title = { Text("Changes") },
            text = {
                val patch = it
                var split by remember { mutableStateOf(false) }
                Column {
                    if ("@@" in patch) TextButton({ split = !split }) { Text(if (split) "Unified" else "Side by side") }
                    SelectionContainer {
                        Column(Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                            if (split) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                val lines = remember(patch) { splitDiff(patch) }
                                Text(lines.first,fontFamily = FontFamily.Monospace,style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error)
                                Text(lines.second,fontFamily = FontFamily.Monospace,style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                            } else Text(patch.ifBlank { "No changes" },fontFamily = FontFamily.Monospace,style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ review = null }) { Text("Close") } })
    }
}

@Composable
private fun GitHubBrowser() {
    val context = LocalContext.current
    val hub = remember { WorkspaceHub(context) }
    val prefs = remember { context.getSharedPreferences("github_settings", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var repo by remember { mutableStateOf(prefs.getString("repository", "").orEmpty()) }
    var section by remember { mutableStateOf(HubSection.PULLS) }
    var token by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<HubItem>()) }
    var page by remember { mutableIntStateOf(1) }
    var auth by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { connected = withContext(Dispatchers.IO) { runCatching { hub.connected() }.getOrDefault(false) } }
    fun load(target: HubSection, number: Int) {
        val name = repo.trim()
        section = target
        message = ""
        busy = true
        results = emptyList()
        scope.launch {
            try {
                results = withContext(Dispatchers.IO) { hub.list(name, target, number) }
                page = number
                if (target != HubSection.REPOS) prefs.edit().putString("repository", name).apply()
                if (results.isEmpty()) message = "No results on this page"
            } catch (e: Exception) { message = e.message ?: "Cannot load repository" }
            finally { busy = false }
        }
    }
    TextButton({ auth = !auth }, enabled = !busy) { Text(if (connected) "Manage GitHub account" else "Connect GitHub") }
    if (auth) {
        if (!connected) OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Fine-grained access token") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Note("Only grant read access to the repositories and features you need.")
        Button({
            val secret = token
            token = ""
            busy = true
            scope.launch {
                try {
                    val remove = connected
                    message = withContext(Dispatchers.IO) { if (remove) { hub.disconnect(); "Disconnected" } else "Connected as " + hub.connect(secret) }
                    connected = !remove
                    auth = false
                    results = emptyList()
                    if (connected) load(HubSection.REPOS, 1)
                } catch (e: Exception) { message = e.message.orEmpty() }
                finally { if (!connected || auth) busy = false }
            }
        }, enabled = !busy && (connected || token.isNotBlank())) { Text(if (connected) "Disconnect" else "Connect") }
    }
    OutlinedTextField(repo, { repo = it; results = emptyList(); page = 1 }, Modifier.fillMaxWidth(),
        label = { Text("owner/repository") }, singleLine = true, enabled = !busy)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HubSection.entries.filter { connected || it != HubSection.REPOS }.forEach { option ->
            FilterChip(section == option, { load(option, 1) }, { Text(option.title) }, enabled = !busy)
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotBlank()) Note(message)
    results.forEach { item ->
        ActionRow(item.title, item.detail, {
            if (section == HubSection.REPOS) { repo = item.title; load(HubSection.PULLS, 1) }
            else runCatching { context.openBrowser(item.link) }
                .onFailure { message = "Could not open GitHub" }
        })
    }
    if (results.isNotEmpty() || page > 1) Row {
        TextButton({ load(section, page - 1) }, enabled = !busy && page > 1) { Text("Previous") }
        TextButton({ load(section, page + 1) }, enabled = !busy && results.isNotEmpty() && page < 100) { Text("Next") }
    }
}

@Composable
private fun SshProfiles() {
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("ssh_profiles", Context.MODE_PRIVATE) }
    var profiles by remember { mutableStateOf(settings.getStringSet("profiles", emptySet()).orEmpty().toSet()) }
    var user by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var message by remember { mutableStateOf("") }
    Note("OpenSSH runs in Termux. Check the host fingerprint there. Passwords and keys stay in Termux.")
    fun update(items: Set<String>) {
        profiles = items
        settings.edit().putStringSet("profiles", items).apply()
    }
    fun connect(target: String, transfer: Boolean) {
        runCatching { PhoneRuntime.ssh(context, target, transfer) }.onFailure { message = it.message.orEmpty() }
    }
    profiles.sorted().forEach { target ->
        ActionRow(target, "Open SSH", { connect(target, false) }) {
            TextButton({ connect(target, true) }) { Text("SFTP") }
            IconButton({ update(profiles - target) }) { Icon(Icons.Filled.Close, "Forget host") }
        }
    }
    SectionHeading("New host")
    OutlinedTextField(host, { host = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Hostname") }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(user, { user = it.trim() }, Modifier.weight(2f), label = { Text("User") }, singleLine = true)
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f), label = { Text("Port") }, singleLine = true)
    }
    if (message.isNotBlank()) Note(message)
    Button({
        val destination = "$user@$host:$port"
        if (PhoneRuntime.validTarget(destination)) {
            update(profiles + destination)
            message = ""
        } else message = "Check the user, hostname and port"
    }) { Text("Save profile") }
}

internal fun splitDiff(patch: String): Pair<String,String> {
    val left = mutableListOf("Before")
    val right = mutableListOf("After")
    fun balance() {
        while (left.size < right.size) left += ""
        while (right.size < left.size) right += ""
    }
    for (line in patch.lineSequence().dropWhile { !it.startsWith("@@") }) {
        when {
            line.startsWith("-") -> left += line
            line.startsWith("+") -> right += line
            else -> { balance(); left += line; right += line }
        }
    }
    balance()
    return left.joinToString("\n") to right.joinToString("\n")
}
