package com.astracode.app

import com.astracode.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiProvider
import com.astracode.connectors.WorkspaceAiAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberConnections(assistant: WorkspaceAiAssistant, refresh: Any): State<Set<AiProvider>?> =
    key(assistant, refresh) {
        produceState<Set<AiProvider>?>(null) {
            value = withContext(Dispatchers.IO) {
                AiProvider.entries.filter { runCatching { assistant.hasApiKey(it) }.getOrDefault(false) }.toSet()
            }
        }
    }

@Composable
internal fun ColumnScope.ProviderPicker(
    prefs: SharedPreferences, current: AiProvider, local: LocalAgent?, connected: Set<AiProvider>,
    selectedWeb: WebChat?, onWeb: (WebChat) -> Unit,
    onBack: () -> Unit, onPick: (AiProvider, LocalAgent?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val recent = remember(prefs) {
        (AiProvider.entries.map { it.id } + LocalAgent.entries.map { "cli-" + it.name })
            .associateWith { prefs.getString("model_" + it, "").orEmpty() }
    }
    val term = query.trim()
    val apis = AiProvider.entries.filter {
        (it.displayName + " " + it.id + " " + recent[it.id].orEmpty()).contains(term, ignoreCase = true)
    }.sortedByDescending { it in connected }
    val agents = LocalAgent.entries.filter {
        (it.title + " " + it.command + " CLI " + recent["cli-" + it.name].orEmpty()).contains(term, ignoreCase = true)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to models") }
        Text("Providers", style = MaterialTheme.typography.titleLarge)
    }
    OutlinedTextField(query, { query = it.take(256) }, Modifier.fillMaxWidth().testTag("provider-search"),
        singleLine = true, placeholder = { Text("Provider or recent model") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) {
            Icon(Icons.Filled.Close, "Clear search")
        } })
    key(term) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            val sites = WebChat.entries.filter { it.title.contains(term,true) }
            if (sites.isNotEmpty()) SectionHeading("Web chat · no API key")
            sites.forEach { site ->
                ProviderRow(site.id,site.title,"Sign in · transfer prompts and tool replies",site == selectedWeb,false) { onWeb(site) }
            }
            if (sites.isEmpty() && apis.isEmpty() && agents.isEmpty()) Note("No matching providers")
            if (apis.any { it.onDevice }) SectionHeading("On device · no API key")
            apis.filter { it.onDevice }.forEach { api ->
                ProviderRow(api.id,api.displayName,recent[api.id].orEmpty().ifBlank { "Local Ollama server" },
                    selectedWeb == null && local == null && current == api,false) { onPick(api,null) }
            }
            if (apis.any { !it.onDevice }) SectionHeading("API")
            apis.filterNot { it.onDevice }.forEach { api ->
                ProviderRow(api.id, api.displayName, recent[api.id].orEmpty(), selectedWeb == null && local == null && current == api,
                    api in connected) { onPick(api, null) }
            }
            if (agents.isNotEmpty()) SectionHeading("Command line")
            agents.forEach { agent ->
                ProviderRow(agent.name, agent.title, recent["cli-" + agent.name].orEmpty().ifBlank { agent.command },
                    local == agent, false) { onPick(current, agent) }
            }
        }
    }
}

@Composable
private fun ProviderRow(id: String, label: String, detail: String, selected: Boolean, savedKey: Boolean, onPick: () -> Unit) {
    Surface(onClick = onPick, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).glass(selected).testTag("provider-option-" + id),
        shape = MaterialTheme.shapes.medium,
        color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(31.dp).background(Nova,CircleShape),contentAlignment = Alignment.Center) {
                Text(label.take(1).uppercase(),style = MaterialTheme.typography.labelLarge,
                    color = androidx.compose.ui.graphics.Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                if (detail.isNotEmpty()) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (savedKey) Icon(Icons.Filled.Key, "Key saved", Modifier.size(18.dp))
            if (selected) Icon(Icons.Filled.Check, "Current provider", tint = MaterialTheme.colorScheme.primary)
        }
    }
}
