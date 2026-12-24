package com.astracode.app

import com.astracode.ui.theme.*

import android.content.SharedPreferences
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.connectors.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ChatRoute(val provider: AiProvider, val model: String, val cli: LocalAgent? = null) {
    val id get() = cli?.let { "cli-" + it.name } ?: provider.id
    val label get() = cli?.title ?: provider.displayName
    val modelLabel get() = model.ifBlank { if (cli != null) "Default" else "Choose model" }

    fun persist(prefs: SharedPreferences, thread: String?) {
        val edit = prefs.edit().putString("chat_route", id).putString("model_$id", model)
        if (cli == null) edit.putString("provider", provider.id)
        if (thread != null) {
            edit.putString("chat_route_$thread", id).putString("chat_model_$thread", model)
        }
        edit.apply()
    }

    companion object {
        fun cli(id: String?) = LocalAgent.entries.firstOrNull { "cli-" + it.name == id }

        fun read(prefs: SharedPreferences, thread: String? = null): ChatRoute {
            val saved = if (thread == null) null else prefs.getString("chat_route_$thread", null)
            val id = saved ?: prefs.getString("chat_route", null) ?: prefs.getString("provider", "openai")
            val model = if (saved == null) null else prefs.getString("chat_model_$thread", null)
            // Migrate old web/local route identifiers to the corresponding API provider.
            val migrated = when (id) {
                "web-qwen", "qwen-local" -> AiProvider.QWEN
                "web-deepseek", "deepseek-local" -> AiProvider.DEEPSEEK
                else -> null
            }
            if (migrated != null) {
                return ChatRoute(migrated, prefs.getString("model_${migrated.id}", "").orEmpty())
            }
            val local = cli(id)
            return ChatRoute(AiProvider.fromId(if (local != null) prefs.getString("provider", "openai") else id),
                model ?: prefs.getString("model_$id", "").orEmpty(), local)
        }
    }
}

@Composable
internal fun ChatModels(
    current: ChatRoute,
    prefs: SharedPreferences,
    assistant: WorkspaceAiAssistant,
    startConnection: Boolean,
    onSelect: (ChatRoute) -> Unit,
    onDismiss: () -> Unit,
    startProviders: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(current.provider) }
    var cli by remember { mutableStateOf(current.cli) }
    var providers by remember { mutableStateOf(startProviders) }
    var connecting by remember { mutableStateOf(startConnection) }
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember(provider, cli) { mutableStateOf("") }
    var manual by remember(provider, cli) { mutableStateOf(false) }
    var catalog by remember(provider, cli, refresh) { mutableStateOf(emptyList<AiModelCapabilities>()) }
    var loading by remember(provider, cli, refresh) { mutableStateOf(false) }
    var failure by remember(provider, cli, connecting, refresh) { mutableStateOf("") }
    val connected by rememberConnections(assistant, refresh)
    val local = cli
    val id = local?.let { "cli-" + it.name } ?: provider.id
    var custom by remember(id) { mutableStateOf(if (current.id == id) current.model else prefs.getString("model_$id", "").orEmpty()) }
    val approved = connected?.contains(provider) == true
    val base = prefs.getString("base_url_" + provider.id, "").orEmpty()
    var starred by remember(id) { mutableStateOf(prefs.getStringSet("starred_$id", emptySet()).orEmpty().toSet()) }
    val filtered = remember(catalog, query, starred, current) {
        catalog.asSequence().filter { it.displayName.contains(query, true) || it.modelId.contains(query, true) }
            .sortedBy { if (current.id == id && current.model == it.modelId) 0 else if (it.modelId in starred) 1 else 2 }
            .toList()
    }
    LaunchedEffect(id, approved, connecting, refresh, providers) {
        if (!approved || local != null || connecting || providers) return@LaunchedEffect
        loading = true
        val destination = provider
        try {
            assistant.beginOperation()
            catalog = withContext(Dispatchers.IO) { assistant.fetchModelCatalog(destination, base, refresh > 0) }
            if (catalog.isEmpty()) failure = "No models listed. Enter a model ID."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "Cannot load models"
        } finally { loading = false }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    Dialog(onDismissRequest = { if (providers) providers = false else onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) { Sky(Modifier.fillMaxWidth().height(128.dp)) }
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (providers) {
                    ProviderPicker(prefs, provider, local, connected.orEmpty(), onBack = { providers = false }) { chosen, tool ->
                        keyboard?.hide()
                        provider = chosen
                        cli = tool
                        providers = false
                        connecting = false
                    }
                    return@Column
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BlueprintLabel("MODEL CONTROL")
                        Text(if (connecting) "Provider connection" else "AI model",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "Close model selector") }
                }
                Surface({ keyboard?.hide(); providers = true }, Modifier.fillMaxWidth().glass(radius=18).testTag("ai-provider-$id"),
                    shape = MaterialTheme.shapes.medium, color = androidx.compose.ui.graphics.Color.Transparent) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(44.dp).glass(radius=14),contentAlignment=Alignment.Center) {
                            Icon(if(local!=null)Icons.Filled.Terminal else Icons.Filled.Hub,null,tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(local?.title ?: provider.displayName, style=MaterialTheme.typography.titleMedium)
                            Text(when {
                                local!=null -> "Command line"
                                connected==null -> "Checking connection"
                                approved -> "API key saved"
                                else -> "API key needed"
                            },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.ExpandMore, "Choose provider")
                    }
                }
                if (local != null) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!PhoneRuntime.granted(androidx.compose.ui.platform.LocalContext.current)) {
                            Note("This CLI requires an external runtime. Choose an API provider for in-app chat.")
                            TextButton({ providers = true }) { Text("Choose provider") }
                            return@Column
                        }
                        if (local == LocalAgent.DSH) Note("Uses the model configured in DeepSeek Harness.")
                        else OutlinedTextField(custom, { custom = it.take(128) }, Modifier.fillMaxWidth(),
                            label = { Text("Model ID") }, placeholder = { Text("CLI default") }, singleLine = true)
                        Button({ onSelect(ChatRoute(provider, custom.trim(), local)) }, Modifier.fillMaxWidth()) {
                            Text("Use " + local.title)
                        }
                        Note("Sends this chat’s recent messages to the local CLI. Its provider and tools use your CLI settings.")
                        CliAccounts(prefs, local) { onSelect(ChatRoute(provider, it, local)) }
                    }
                } else if (connecting) {
                    key(provider) {
                        var key by remember { mutableStateOf("") }
                        var url by remember { mutableStateOf(base) }
                        var saving by remember { mutableStateOf(false) }
                        fun save(remove: Boolean) {
                            val target = provider
                            val secret = key.trim()
                            val endpoint = url.trim().trimEnd('/')
                            saving = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        if (remove) assistant.removeApiKey(target)
                                        else {
                                            if (target.customEndpoint) {
                                                val parsed = java.net.URI(endpoint)
                                                require(parsed.scheme == "https" && !parsed.host.isNullOrBlank() &&
                                                    parsed.userInfo == null && parsed.query == null && parsed.fragment == null) {
                                                    "Enter an HTTPS base URL without credentials, query or fragment"
                                                }
                                                require(endpoint == base || secret.isNotEmpty()) { "Re-enter the key for a new endpoint" }
                                            }
                                            if (secret.isNotBlank()) assistant.saveApiKey(target, secret)
                                            if (target.customEndpoint) prefs.edit().putString("base_url_" + target.id, endpoint).apply()
                                        }
                                    }
                                    key = ""
                                    refresh++
                                    connecting = false
                                } catch (e: Exception) { failure = e.message ?: "Could not update connection" }
                                finally { saving = false }
                            }
                        }
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (provider in setOf(AiProvider.OPENAI,AiProvider.GOOGLE_GEMINI)) {
                                var summaries by remember(provider) { mutableStateOf(assistant.summariesEnabled(provider)) }
                                Row(Modifier.fillMaxWidth().glass(radius=14).padding(12.dp),verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Reasoning summaries",style = MaterialTheme.typography.titleSmall)
                                        Note("Requires a compatible model and account.")
                                    }
                                    Switch(summaries,{
                                        assistant.enableSummaries(provider,it)
                                        summaries = it
                                    },Modifier.testTag("chat-summaries"))
                                }
                            }
                            if (provider == AiProvider.QWEN) Note("Use your Alibaba Cloud Model Studio workspace HTTPS endpoint ending in /compatible-mode/v1.")
                            if (provider.customEndpoint) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(),
                                label = { Text("HTTPS base URL") }, singleLine = true)
                            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().testTag("connect-key"), singleLine = true,
                                label = { Text(if (approved) "Replace API key" else provider.keyLabel) },
                                visualTransformation = PasswordVisualTransformation())
                            if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
                            Row {
                                Button({ save(false) }, enabled = !saving && key.isNotBlank()) { Text("Save") }
                                TextButton(onDismiss, enabled = !saving) { Text("Cancel") }
                                if (approved) TextButton({ save(true) }, enabled = !saving) { Text("Remove key") }
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ connecting = true }, Modifier.weight(1f)) { Text(if (approved) "Manage key" else "Connect provider") }
                        TextButton({ manual = !manual }, Modifier.testTag("ai-manual-model-toggle")) { Text("Custom ID") }
                        IconButton({ refresh++ }, enabled = approved && !loading) { Icon(Icons.Filled.Refresh, "Refresh models") }
                    }
                    if (manual) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(custom, { custom = it.take(256) }, Modifier.weight(1f).testTag("ai-manual-model-input"),
                                label = { Text("Model ID") }, singleLine = true)
                            Button({ onSelect(ChatRoute(provider, custom.trim())) }, enabled = custom.isNotBlank()) { Text("Use") }
                        }
                    }
                    val previous = prefs.getString("model_" + id, "").orEmpty()
                    if (previous.isNotBlank() && !manual && query.isBlank() && current.id != id &&
                        !loading && catalog.none { it.modelId == previous }) {
                        ActionRow(previous, "Last used", { onSelect(ChatRoute(provider, previous)) })
                    }
                    if (approved) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("ai-model-search"),
                        singleLine = true, placeholder = { Text("Search models") }, leadingIcon = { Icon(Icons.Filled.Search, null) })
                    if (loading || connected == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (failure.isNotBlank()) Text(failure, color = MaterialTheme.colorScheme.error)
                    if (approved && !loading && query.isNotBlank() && filtered.isEmpty()) Note("No matching models")
                    if (current.id != id) Note("Your next message shares recent chat history with " + provider.displayName + ".")
                    if (!approved && !manual && connected != null) {
                        val alternatives = AiProvider.entries.filter { it != provider }
                            .sortedByDescending { it in connected.orEmpty() }
                        SectionHeading("Switch provider")
                        LazyColumn(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(alternatives,key = { it.id }) { destination ->
                                val last = prefs.getString("model_" + destination.id,"").orEmpty()
                                ActionRow(destination.displayName, last.ifBlank {
                                    if (destination in connected.orEmpty()) "Key saved" else "API"
                                }, { provider = destination })
                            }
                        }
                    } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(filtered, key = { it.modelId }) { item ->
                            val active = item.provider == current.provider && item.modelId == current.model && current.cli == null
                            val details = listOfNotNull(
                                item.modelId.takeIf { it != item.displayName },
                                item.contextWindowTokens?.let { if (it >= 1000) "${it / 1000}k context" else "$it tokens" },
                                "Tools".takeIf { item.supportsToolCalling == AiCapabilitySupport.SUPPORTED },
                                "Streaming".takeIf { item.supportsStreaming == AiCapabilitySupport.SUPPORTED },
                            ).joinToString(" · ")
                            ActionRow(item.displayName.ifBlank { item.modelId }, details,
                                { onSelect(ChatRoute(provider, item.modelId)) }) {
                                if (active) Icon(Icons.Filled.Check, "Selected model", tint = MaterialTheme.colorScheme.primary)
                                IconButton({
                                    starred = if (item.modelId in starred) starred - item.modelId else starred + item.modelId
                                    prefs.edit().putStringSet("starred_$id", starred).apply()
                                }) {
                                    Icon(if (item.modelId in starred) Icons.Filled.Star else Icons.Filled.StarBorder, "Favorite model")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
