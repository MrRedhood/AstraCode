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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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
    prefs: SharedPreferences, current: AiProvider, local: LocalAgent?, connected: Set<AiProvider>?,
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
    }.sortedByDescending { it in connected.orEmpty() }
    val agents = LocalAgent.entries.filter {
        (it.title + " " + it.command + " CLI " + recent["cli-" + it.name].orEmpty()).contains(term, ignoreCase = true)
    }
    Row(Modifier.fillMaxWidth().chatPane(18).padding(horizontal=5.dp,vertical=5.dp),verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack,modifier=Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to models") }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text("Providers", style = MaterialTheme.typography.titleLarge)
            Text("Choose your AI connection",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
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
                    connected?.contains(api),paused) { onPick(api, null) }
            }
            if (agents.isNotEmpty()) SectionHeading("Command line")
            agents.forEach { agent ->
                ProviderRow(agent.name, agent.title, recent["cli-" + agent.name].orEmpty().ifBlank { agent.command },
                    local == agent, null, commandLine=true) { onPick(current, agent) }
            }
        }
    }
}

@Composable
private fun ProviderRow(id:String,label:String,detail:String,isSelected:Boolean,savedKey:Boolean?,
    cooldown:ProviderCooldown?=null,commandLine:Boolean=false,onPick:()->Unit) {
    val colors=MaterialTheme.colorScheme
    val ink=if(isSelected) colors.onPrimaryContainer else colors.onSurface
    val muted=if(isSelected)colors.onPrimaryContainer else colors.onSurfaceVariant
    Surface(onClick=onPick,modifier=Modifier.fillMaxWidth().padding(vertical=4.dp).chatPane(16,isSelected)
        .semantics{this.selected=isSelected}.testTag("provider-option-"+id),
        shape=MaterialTheme.shapes.medium,color=androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=9.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Box(Modifier.size(42.dp).background(if(isSelected)colors.primary else colors.surfaceContainerHigh,MaterialTheme.shapes.medium),
                contentAlignment=Alignment.Center){
                if(commandLine)Icon(Icons.Filled.Terminal,null,Modifier.size(21.dp),tint=if(isSelected)colors.onPrimary else colors.secondary)
                else Text(label.take(1).uppercase(),style=MaterialTheme.typography.titleMedium,color=if(isSelected)colors.onPrimary else colors.primary)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(label,style=MaterialTheme.typography.titleMedium,color=ink)
                if(detail.isNotEmpty())Text(detail,maxLines=2,overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.bodySmall,color=muted)
                val status=when{
                    commandLine->"Command line"
                    savedKey==true->"Saved key"
                    savedKey==false->"API key needed"
                    else->"Checking saved key"
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    if(savedKey==true&&!commandLine)Icon(Icons.Filled.Key,"Key saved",Modifier.size(15.dp),tint=if(isSelected)ink else colors.secondary)
                    Text(status,style=MaterialTheme.typography.labelSmall,color=muted)
                }
                cooldown?.let{Text(if(it.manual)"Rate/quota pause"else"Retry-After pause",
                    style=MaterialTheme.typography.labelSmall,color=colors.tertiary)}
            }
            if(isSelected)Icon(Icons.Filled.Check,"Current provider",Modifier.size(21.dp),tint=ink)
            else Icon(Icons.Filled.ChevronRight,null,Modifier.size(20.dp),tint=colors.onSurfaceVariant)
        }
    }
}
