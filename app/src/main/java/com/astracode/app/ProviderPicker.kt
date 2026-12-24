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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiProvider
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.connectors.ProviderCooldown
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
    onBack: () -> Unit, cooldowns:List<ProviderCooldown> = emptyList(),assistant:WorkspaceAiAssistant?=null,onPick: (AiProvider, LocalAgent?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val context=LocalContext.current
    val checker=remember(context,assistant){assistant?:WorkspaceAiAssistant(context)}
    val displayEpoch by rememberCredentialDisplayEpoch(checker)
    var recent by remember(prefs,current,displayEpoch){mutableStateOf<Map<String,String>>(emptyMap())}
    LaunchedEffect(prefs,current,displayEpoch){
        val checkedEpoch=displayEpoch
        if(checkedEpoch.changing)return@LaunchedEffect
        val screened=withContext(Dispatchers.IO){
            buildMap{
                AiProvider.entries.forEach{api->
                    val model=prefs.getString("model_"+api.id,"").orEmpty()
                    val base=prefs.getString("base_url_"+api.id,"").orEmpty()
                    if(model.isNotBlank()&&checker.providerModelIdIsSafe(api,model,base))put(api.id,model)
                }
                LocalAgent.entries.forEach{agent->
                    val id="cli-"+agent.name
                    val model=prefs.getString("model_"+id,"").orEmpty()
                    if(model.isNotBlank()&&checker.providerModelIdIsSafe(current,model,""))put(id,model)
                }
            }
        }
        if(checker.modelSafetyDisplayEpoch()==checkedEpoch)recent=screened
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
        Column(Modifier.weight(1f)) {
            BlueprintLabel("AI CONNECTIONS")
            Text("Providers", style = MaterialTheme.typography.titleLarge)
        }
    }
    OutlinedTextField(query, { query = it.take(256) }, Modifier.fillMaxWidth().testTag("provider-search"),
        singleLine = true, placeholder = { Text("Provider or recent model") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) {
            Icon(Icons.Filled.Close, "Clear search")
        } })
    key(term) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            if (apis.isEmpty() && agents.isEmpty()) Note("No matching providers")
            if (apis.isNotEmpty()) SectionHeading("API")
            apis.forEach { api ->
                val paused=cooldowns.firstOrNull{it.providerId==api.id&&it.active(System.currentTimeMillis())}
                ProviderRow(api.id, api.displayName, recent[api.id].orEmpty(), local == null && current == api,
                    api in connected,paused) { onPick(api, null) }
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
private fun ProviderRow(id: String, label: String, detail: String, selected: Boolean, savedKey: Boolean, cooldown:ProviderCooldown?=null,onPick: () -> Unit) {
    Surface(onClick = onPick, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(selected,radius=18).testTag("provider-option-" + id),
        shape = MaterialTheme.shapes.medium,
        color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).glass(active=selected,radius=14),contentAlignment = Alignment.Center) {
                Text(label.take(1).uppercase(),style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                if (detail.isNotEmpty()) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                cooldown?.let{Text(if(it.manual)"Rate/quota pause"else"Retry-After pause",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.tertiary)}
            }
            if (savedKey) Column(horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Filled.Key, "Key saved", Modifier.size(18.dp), tint=MaterialTheme.colorScheme.secondary);Text("Saved",style=MaterialTheme.typography.labelSmall)}
            if (selected) Icon(Icons.Filled.Check, "Current provider", tint = MaterialTheme.colorScheme.primary)
        }
    }
}
