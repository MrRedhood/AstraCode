package com.astracode.app

import com.astracode.ui.theme.*

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.connectors.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ChatRoute(val provider: AiProvider, val model: String, val cli: LocalAgent? = null,val reviewedEndpointId:String?=null) {
    val id get() = cli?.let { "cli-" + it.name } ?: provider.id
    val label get() = cli?.title ?: provider.displayName
    val modelLabel get() = model.ifBlank { if (cli != null) "Default" else "Choose model" }

    /** Called only after an explicit selection in the model picker, never during automatic send or branch. */
    fun withReviewedEndpoint(prefs:SharedPreferences):ChatRoute {
        if(cli!=null||!provider.customEndpoint)return copy(reviewedEndpointId=null)
        val exact=providerEndpointIdentity(provider,prefs.getString("base_url_"+provider.id,"").orEmpty())
        require(reviewedEndpointId==null||reviewedEndpointId==exact){"Custom endpoint changed during selection; review the route again."}
        return copy(reviewedEndpointId=exact)
    }

    fun persist(prefs: SharedPreferences, thread: String?) {
        val edit = prefs.edit().putString("chat_route", id).putString("model_$id", model)
        if (cli == null) edit.putString("provider", provider.id)
        val binding=reviewedEndpointId?.takeIf{cli==null&&provider.customEndpoint&&it.matches(Regex("[a-f0-9]{64}"))}
        if(binding==null)edit.remove("chat_reviewed_endpoint") else edit.putString("chat_reviewed_endpoint",binding)
        if (thread != null) {
            edit.putString("chat_route_$thread", id).putString("chat_model_$thread", model)
            if(binding==null)edit.remove("chat_reviewed_endpoint_$thread") else edit.putString("chat_reviewed_endpoint_$thread",binding)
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
            val binding=(if(thread==null)prefs.getString("chat_reviewed_endpoint",null) else if(saved!=null)prefs.getString("chat_reviewed_endpoint_$thread",null)else null)
                ?.takeIf{it.matches(Regex("[a-f0-9]{64}"))}
            val destination=AiProvider.fromId(if(local!=null)prefs.getString("provider","openai")else id)
            return ChatRoute(destination,model ?: prefs.getString("model_$id", "").orEmpty(),local,binding?.takeIf{local==null&&destination.customEndpoint})
        }
    }
}

/** Old or changed custom endpoint routes cannot share chat history until explicitly reselected. */
internal fun chatRouteEndpointReviewRequired(prefs:SharedPreferences,threadId:String?,route:ChatRoute):Boolean{
    if(route.cli!=null||!route.provider.customEndpoint)return false
    val current=runCatching{providerEndpointIdentity(route.provider,prefs.getString("base_url_"+route.provider.id,"").orEmpty())}.getOrNull()?:return true
    val stored=prefs.getString(if(threadId==null)"chat_reviewed_endpoint"else"chat_reviewed_endpoint_$threadId",null)
    return route.reviewedEndpointId!=current||stored!=current
}

private data class ModelEvidenceSelection(val raw:AiModelCapabilities,val base:String,val routeId:String,val catalogFresh:Boolean)
private data class LegacyKeyReview(val provider:AiProvider,val base:String,val routeId:String)

// Network metadata retrieval and local credential/model checks are different
// operations. Only the actual catalog request has a transport cancellation action.
internal enum class ModelPickerOperation(val title:String,val credentialMutation:Boolean=false){
    CATALOG("Loading provider model catalog…"),
    CHECK_ROUTE("Checking exact model route on this device…"),
    SAVE_CONNECTION("Updating saved provider connection…",true),
    CONFIRM_KEY("Binding saved key to reviewed endpoint…",true),
}

@Composable
internal fun ModelPickerActivity(operation:ModelPickerOperation,cancelCatalog:()->Unit){
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp)){
        BlueprintActivityStrip(true,operation.title,tag="model-picker-activity")
        if(operation==ModelPickerOperation.CATALOG){
            TextButton(cancelCatalog,Modifier.testTag("model-picker-cancel-catalog")){Text("Cancel catalog request")}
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
    workspaceId:String?=null,
) {
    val scope = rememberCoroutineScope()
    val context=LocalContext.current
    // Isolate the diagnostic transport from unrelated chat and development operations.
    val diagnostic=remember(context){WorkspaceAiAssistant(context)}
    val savedRevision by rememberCredentialDisplayEpoch(diagnostic)
    DisposableEffect(diagnostic){onDispose{diagnostic.cancelActiveRequests()}}
    var provider by remember { mutableStateOf(current.provider) }
    var cli by remember { mutableStateOf(current.cli) }
    var providers by remember(startProviders,startConnection){mutableStateOf(startProviders)}
    var connecting by remember(startProviders,startConnection){mutableStateOf(startConnection)}
    var refresh by remember { mutableIntStateOf(0) }
    var query by remember(provider, cli) { mutableStateOf("") }
    var filter by remember(provider,cli){mutableStateOf(ModelEvidenceFilter.ALL)}
    var manual by remember(provider, cli) { mutableStateOf(false) }
    var operation by remember { mutableStateOf<ModelPickerOperation?>(null) }
    val loading=operation!=null
    var failure by remember(provider,cli){mutableStateOf("")}
    var details by remember(savedRevision){mutableStateOf<ModelEvidenceSelection?>(null)}
    var presets by remember{mutableStateOf(false)}
    var presetCandidate by remember(savedRevision){mutableStateOf<ChatRoute?>(null)}
    var legacyReview by remember(savedRevision){mutableStateOf<LegacyKeyReview?>(null)}
    val connected = rememberConnections(assistant, refresh to (savedRevision.sequence/2)).value
    val local = cli
    val id = local?.let { "cli-" + it.name } ?: provider.id
    val savedModel=if(current.id==id)current.model else prefs.getString("model_$id","").orEmpty()
    var custom by remember(id){mutableStateOf("")}
    var customTouched by remember(id){mutableStateOf(false)}
    val approved = connected?.contains(provider) == true
    val base = prefs.getString("base_url_" + provider.id, "").orEmpty()
    var savedModelSafe by remember(id,savedModel,base,savedRevision){mutableStateOf<Boolean?>(if(savedModel.isBlank())true else null)}
    LaunchedEffect(id,savedModel,base,savedRevision){
        val checkedRevision=savedRevision
        if(!customTouched)custom=""
        if(checkedRevision.changing)return@LaunchedEffect
        val target=provider
        val valid=savedModel.isBlank()||withContext(Dispatchers.IO){diagnostic.providerModelIdIsSafe(target,savedModel,if(local==null)base else "")}
        if(provider==target&&cli==local&&diagnostic.modelSafetyDisplayEpoch()==checkedRevision){
            savedModelSafe=valid
            if(!customTouched)custom=if(valid)savedModel else ""
        }
    }
    val visibleCustom=if(customTouched||savedModelSafe==true)custom else ""
    val endpoint=remember(provider,base){runCatching{providerEndpointDisplay(provider,base)}.getOrNull()}
    var routeReady by remember(id,base,refresh,savedRevision){mutableStateOf(false)}
    var legacyEligible by remember(id,base,refresh,savedRevision){mutableStateOf(false)}
    var snapshot by remember(id,base,savedRevision){mutableStateOf<AiObservedModelCatalog?>(null)}
    var catalog by remember(id,base,savedRevision){mutableStateOf(emptyList<AiModelCapabilities>())}
    var catalogEvidenceId by remember(id,base,savedRevision){mutableStateOf<String?>(null)}
    fun routeEvidenceId(target:AiProvider,shownBase:String)=runCatching{diagnostic.providerEvidenceRouteId(target,shownBase)}.getOrNull()
    fun evidenceStillCurrent(target:AiProvider,shownBase:String,expected:String?):Boolean =
        expected!=null&&routeEvidenceId(target,shownBase)==expected&&
            routeEvidenceId(target,prefs.getString("base_url_"+target.id,"").orEmpty())==expected
    fun openLegacyReview(){
        if(operation!=null)return
        val expected=routeEvidenceId(provider,base)
        if(expected!=null&&evidenceStillCurrent(provider,base,expected))legacyReview=LegacyKeyReview(provider,base,expected)
        else failure="Configured endpoint changed. Review the connection again."
    }
    var cooldowns by remember{mutableStateOf<List<ProviderCooldown>>(emptyList())}
    val cooldown=cooldowns.firstOrNull{it.providerId==provider.id&&it.active(System.currentTimeMillis())}
    var starred by remember(id) { mutableStateOf(prefs.getStringSet("starred_$id", emptySet()).orEmpty().toSet()) }
    val filtered = remember(catalog, query, starred, current,filter,id) {
        catalog.asSequence().filter { filter.accepts(it)&&(it.displayName.contains(query,true)||it.modelId.contains(query,true)) }
            .sortedBy { if (current.id == id && current.model == it.modelId) 0 else if (it.modelId in starred) 1 else 2 }
            .toList()
    }
    // Merely opening or picking a provider reads local metadata/preferences only.
    LaunchedEffect(id,approved,base,refresh,savedRevision){
        val checkedRevision=savedRevision
        if(checkedRevision.changing)return@LaunchedEffect
        val target=provider
        val expected=routeEvidenceId(target,base)
        val localEvidence=withContext(Dispatchers.IO){
            val pauses=runCatching{ProviderCooldownStore(context).active()}.getOrDefault(emptyList())
            val available=approved&&local==null&&diagnostic.hasApiKeyForEndpoint(target,base)
            val migration=approved&&local==null&&diagnostic.canConfirmLegacyApiKeyEndpoint(target,base)
            val cached=if(available)runCatching{diagnostic.cachedModelCatalog(target,base)}.getOrNull()else null
            val effective=cached?.models?.map{runCatching{diagnostic.applyUserCapabilityOverrides(it,base)}.getOrDefault(it)}.orEmpty()
            Triple(available,cached,effective) to (pauses to migration)
        }
        if(provider==target&&cli==local&&diagnostic.modelSafetyDisplayEpoch()==checkedRevision&&evidenceStillCurrent(target,base,expected)){
            routeReady=localEvidence.first.first
            snapshot=localEvidence.first.second
            catalog=localEvidence.first.third
            catalogEvidenceId=expected
            legacyEligible=localEvidence.second.second
        }else{
            routeReady=false;snapshot=null;catalog=emptyList();catalogEvidenceId=null;legacyEligible=false
        }
        cooldowns=localEvidence.second.first
    }
    fun requestModelCatalog(){
        if(operation!=null||!routeReady||endpoint==null||AstraOfflineNetwork.enabled||cooldown!=null)return
        val destination=provider;val destinationBase=base
        val expected=routeEvidenceId(destination,destinationBase)
        if(!evidenceStillCurrent(destination,destinationBase,expected)){failure="Provider route changed. Review it again.";return}
        operation=ModelPickerOperation.CATALOG;failure=""
        scope.launch{
            try{
                diagnostic.beginOperation()
                // This picker owns a separate diagnostic assistant, never the
                // active chat transport. Cancel its blocking request immediately
                // when the picker coroutine is cancelled/dismissed.
                val evidence=cancellableProviderRequest(diagnostic::cancelActiveRequests){
                    diagnostic.fetchModelCatalog(destination,destinationBase,true,expectedEvidenceRouteId=expected)
                    val fresh=diagnostic.cachedModelCatalog(destination,destinationBase)
                    fresh to fresh?.models?.map{diagnostic.applyUserCapabilityOverrides(it,destinationBase)}.orEmpty()
                }
                if(provider==destination&&cli==null&&evidenceStillCurrent(destination,destinationBase,expected)){
                    snapshot=evidence.first;catalog=evidence.second;catalogEvidenceId=expected
                    if(catalog.isEmpty())failure="No compatible model IDs listed. Enter an exact model ID manually."
                }else if(provider==destination){
                    snapshot=null;catalog=emptyList();catalogEvidenceId=null
                    failure="Provider endpoint or credential changed during catalog retrieval. Refresh the exact route."
                }
            }catch(cancel:CancellationException){throw cancel}
            catch(e:Exception){failure=providerCatalogError(e)}
            finally{operation=null;refresh++}
        }
    }
    fun selectExact(chosen:ChatRoute,expectedEvidenceId:String?=null){
        if(operation!=null)return
        try{
            if(chosen.cli==null){
                require(safeProviderModelId(chosen.model)){"Choose a valid model ID."}
                val reviewed=chosen.withReviewedEndpoint(prefs)
                val chosenBase=prefs.getString("base_url_"+chosen.provider.id,"").orEmpty()
                val expected=expectedEvidenceId?:routeEvidenceId(chosen.provider,chosenBase)
                require(evidenceStillCurrent(chosen.provider,chosenBase,expected)){"Provider endpoint or credential changed; review the exact route."}
                operation=ModelPickerOperation.CHECK_ROUTE
                scope.launch{
                    try{
                        val (safeModel,bound)=withContext(Dispatchers.IO){
                            diagnostic.providerModelIdIsSafe(chosen.provider,chosen.model,chosenBase) to
                                (!chosen.provider.customEndpoint||diagnostic.hasApiKeyForEndpoint(chosen.provider,chosenBase))
                        }
                        if(!evidenceStillCurrent(chosen.provider,chosenBase,expected)){
                            failure="Configured endpoint or credential changed. Review the route again."
                        }else if(!safeModel)failure="Enter an exact model ID without API key or endpoint data."
                        else if(bound)onSelect(reviewed.withReviewedEndpoint(prefs))
                        else{
                            provider=chosen.provider;cli=null;connecting=true
                            failure="Confirm the original saved key or re-enter the key for this exact HTTPS endpoint."
                        }
                    }catch(cancel:CancellationException){throw cancel}
                    catch(_:Exception){failure="Configured endpoint changed. Review the route again."}
                    finally{operation=null}
                }
            }else if(chosen.model.isBlank())onSelect(chosen)
            else{
                operation=ModelPickerOperation.CHECK_ROUTE
                scope.launch{
                    try{
                        val safe=withContext(Dispatchers.IO){diagnostic.providerModelIdIsSafe(chosen.provider,chosen.model,"")}
                        if(safe)onSelect(chosen)else failure="Enter an exact CLI model ID without saved API key data."
                    }catch(cancel:CancellationException){throw cancel}
                    catch(_:Exception){failure="Could not verify the CLI model ID."}
                    finally{operation=null}
                }
            }
        }catch(_:Exception){
            failure="Review the configured HTTPS endpoint and exact model ID first."
            if(chosen.provider.customEndpoint){provider=chosen.provider;cli=null;connecting=true}
        }
    }
    fun displayedRoute(target:AiProvider,model:String,shownBase:String):ChatRoute?{
        val binding=if(target.customEndpoint){runCatching{providerEndpointIdentity(target,shownBase)}.getOrNull()?:return null}else null
        return ChatRoute(target,model,reviewedEndpointId=binding)
    }
    fun selectDisplayed(target:AiProvider,model:String,shownBase:String,expectedEvidenceId:String?=null){
        val chosen=displayedRoute(target,model,shownBase)
        if(chosen==null){failure="Configure the exact HTTPS provider endpoint first.";provider=target;cli=null;connecting=true;return}
        val expected=expectedEvidenceId?:routeEvidenceId(target,shownBase)
        if(!evidenceStillCurrent(target,shownBase,expected)){failure="Provider endpoint or credential changed; refresh and review the exact route.";return}
        selectExact(chosen,expected)
    }
    fun inspectModel(model:String,fromCatalog:Boolean=false){
        if(operation!=null||!safeProviderModelId(model))return
        val expected=routeEvidenceId(provider,base)
        if(expected==null||!evidenceStillCurrent(provider,base,expected)||fromCatalog&&catalogEvidenceId!=expected){
            failure="Provider endpoint or credential changed. Refresh the model evidence.";return
        }
        val observed=snapshot?.takeIf{catalogEvidenceId==expected}
        val listed=observed?.models?.singleOrNull{it.modelId==model}
        // Catalog rows were already screened with the exact credential. An entered
        // or last-used ID needs the same local check before displaying evidence.
        if(listed==null&&!diagnostic.providerModelIdIsSafe(provider,model,base)){
            failure="Enter an exact model ID without API key or endpoint data.";return
        }
        val raw=listed?:AiModelCapabilities(provider,model,model)
        details=ModelEvidenceSelection(raw,base,expected,observed?.isFresh()==true&&listed!=null)
    }
    fun closePicker(){
        if(operation?.credentialMutation!=true)onDismiss()
    }
    fun cancelConnection(){
        if(operation!=null)return
        if(startConnection)onDismiss()
        else{connecting=false;failure=""}
    }
    fun goBack(){
        if(operation?.credentialMutation==true)return
        when{
            providers->providers=false
            connecting->cancelConnection()
            else->closePicker()
        }
    }
    Dialog(onDismissRequest = ::goBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Get the focus/IME owners from this dialog, not the underlying Activity.
        val pickerFocus=LocalFocusManager.current
        val keyboard=LocalSoftwareKeyboardController.current
        fun releasePickerFocus(){
            pickerFocus.clearFocus(force=true)
            keyboard?.hide()
        }
        val entryTag=when{
            providers->"model-picker-providers-screen"
            connecting->"model-picker-connection-screen"
            else->"model-picker-models-screen"
        }
        Surface(Modifier.fillMaxSize().testTag(entryTag), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) { Sky(Modifier.fillMaxWidth().height(128.dp)) }
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (providers) {
                    ProviderPicker(prefs, provider, local, connected, onBack = { releasePickerFocus();providers = false },cooldowns=cooldowns,assistant=diagnostic) { chosen, tool ->
                        releasePickerFocus()
                        provider = chosen
                        cli = tool
                        providers = false
                        connecting = false
                    }
                    return@Column
                }
                Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Box(Modifier.size(42.dp).chatPane(12,true),contentAlignment=Alignment.Center){
                        Icon(Icons.Filled.Hub,null,Modifier.size(22.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                        Text(if(connecting)"Provider connection" else "AI model",style=MaterialTheme.typography.titleLarge,
                            fontWeight=FontWeight.SemiBold)
                        Text(if(connecting)"Configure the exact connection" else "Choose an exact model route",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({releasePickerFocus();closePicker()},enabled=operation?.credentialMutation!=true,
                        modifier=Modifier.size(48.dp)){Icon(Icons.Filled.Close,"Close model selector")}
                }
                Surface({ if(operation==null){releasePickerFocus();providers = true} },Modifier.fillMaxWidth().chatPane(18,true).testTag("ai-provider-$id"),
                    enabled=!loading,shape=MaterialTheme.shapes.medium,color=Color.Transparent) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primary,MaterialTheme.shapes.medium),
                            contentAlignment=Alignment.Center) {
                            Icon(if(local!=null)Icons.Filled.Terminal else Icons.Filled.Hub,null,
                                tint=MaterialTheme.colorScheme.onPrimary,modifier=Modifier.size(22.dp))
                        }
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(local?.title ?: provider.displayName,style=MaterialTheme.typography.titleMedium,
                                color=MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(when {
                                local!=null -> "Command line"
                                connected==null -> "Checking locally stored key"
                                approved&&routeReady -> "API key saved for configured route"
                                approved -> "Saved key · review configured endpoint"
                                else -> "API key needed"
                            },style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Icon(Icons.Filled.ExpandMore,"Choose provider",tint=MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                operation?.let{ModelPickerActivity(it){if(operation==ModelPickerOperation.CATALOG)diagnostic.cancelActiveRequests()}}
                if (local != null) {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!PhoneRuntime.granted(androidx.compose.ui.platform.LocalContext.current)) {
                            Note("This CLI requires an external runtime. Choose an API provider for in-app chat.")
                            TextButton({ releasePickerFocus();providers = true }) { Text("Choose provider") }
                            return@Column
                        }
                        if (local == LocalAgent.DSH) Note("Uses the model configured in DeepSeek Harness.")
                        else OutlinedTextField(visibleCustom, { custom = it.take(128);customTouched=true }, Modifier.fillMaxWidth(),
                            label = { Text("Model ID") }, placeholder = { Text("CLI default") }, singleLine = true)
                        Button({ selectExact(ChatRoute(provider, visibleCustom.trim(), local)) }, Modifier.fillMaxWidth(),enabled=!loading) {
                            Text(if(loading)"Checking model…" else "Use " + local.title)
                        }
                        if(failure.isNotBlank())Note(failure)
                        Note("Sends this chat’s recent messages to the local CLI. Its provider and tools use your CLI settings.")
                        CliAccounts(prefs, local) { selectExact(ChatRoute(provider, it, local)) }
                    }
                } else if (connecting) {
                    key(provider) {
                        var key by remember { mutableStateOf("") }
                        var url by remember { mutableStateOf(base) }
                        var removeReview by remember{mutableStateOf(false)}
                        fun save(remove: Boolean) {
                            if(operation!=null)return
                            val target = provider
                            val secret = key.trim()
                            val endpoint = url.trim().trimEnd('/')
                            operation=ModelPickerOperation.SAVE_CONNECTION
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        if (remove) assistant.removeApiKey(target)
                                        else {
                                            if (target.customEndpoint) {
                                                providerEndpointIdentity(target,endpoint)
                                                require(endpoint == base || secret.isNotEmpty()) { "Re-enter the key for a new endpoint" }
                                            }
                                            if (secret.isNotBlank()) assistant.saveApiKey(target, secret, if(target.customEndpoint)endpoint else null)
                                            if (target.customEndpoint) check(prefs.edit().putString("base_url_" + target.id, endpoint).commit()){"Endpoint was not saved; re-enter the key for the exact endpoint."}
                                        }
                                    }
                                    key = ""
                                    refresh++
                                    connecting = false
                                }catch(cancel:CancellationException){throw cancel}
                                catch(e:Exception){failure="Could not update the reviewed connection. Check the HTTPS endpoint and re-enter the API key."}
                                finally { operation=null }
                            }
                        }
                        // Keep credential fields scrollable and the review actions outside that
                        // scroll region. With the IME open, Save and Cancel must still be reachable.
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                    },Modifier.testTag("chat-summaries"),enabled=!loading)
                                }
                            }
                            if (provider == AiProvider.QWEN) Note("Use your Alibaba Cloud Model Studio workspace HTTPS endpoint ending in /compatible-mode/v1.")
                            if (provider.customEndpoint) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(),
                                label = { Text("HTTPS base URL") }, singleLine = true,enabled=!loading)
                            OutlinedTextField(key, { key = it.take(4096) }, Modifier.fillMaxWidth().testTag("connect-key"), singleLine = true,
                                label = { Text(if (approved) "Replace API key" else provider.keyLabel) },
                                visualTransformation = PasswordVisualTransformation(),enabled=!loading,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                            if(legacyEligible)OutlinedButton(::openLegacyReview,enabled=!loading,modifier=Modifier.fillMaxWidth()){
                                Text("Review existing saved key endpoint")
                            }
                            if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
                            if (approved) {
                                // Removing a saved key is intentionally separate from the save footer.
                                TextButton({releasePickerFocus();removeReview=true},
                                    enabled=!loading,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                                    colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)){
                                    Icon(Icons.Filled.DeleteOutline,null,Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Remove key")
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().chatPane(14).padding(6.dp).testTag("model-picker-connection-actions"),
                            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                            OutlinedButton({releasePickerFocus();cancelConnection()},
                                modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("model-picker-cancel-connection"),
                                enabled=!loading){Text("Cancel")}
                            Button({releasePickerFocus();save(false)},
                                modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("model-picker-save-connection"),
                                enabled=!loading&&key.trim().length in 20..4096){Text("Save")}
                        }
                        if(removeReview)AlertDialog(onDismissRequest={removeReview=false},title={Text("Remove saved API key?")},
                            text={Note("This removes the local encrypted key and its saved catalog/diagnostic evidence for "+provider.displayName+". It does not revoke the key at the provider. Future requests require re-entering a valid key.")},
                            confirmButton={TextButton({removeReview=false;save(true)},enabled=!loading){Text("Remove local key")}},
                            dismissButton={TextButton({removeReview=false}){Text("Cancel")}})
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        item("model-controls"){
                            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    if(endpoint!=null)Note("Configured API: "+endpoint)
                    if(provider.customEndpoint)Note("Choosing an exact model here explicitly reviews this custom HTTPS route before sending chat context.")
                    Column(Modifier.fillMaxWidth().chatPane(14).padding(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        val openConnection:()->Unit={if(operation==null){releasePickerFocus();connecting=true}}
                        val connectionModifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("model-picker-connection")
                        if(connected!=null&&(!approved||!routeReady)){
                            // A missing/unreviewed credential is the next meaningful step,
                            // not a secondary text link competing with the custom model control.
                            Button(openConnection,connectionModifier,enabled=!loading){
                                Icon(Icons.Filled.Key,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp))
                                Text(if(approved)"Manage key"else"Connect provider")
                            }
                        }else OutlinedButton(openConnection,connectionModifier,enabled=!loading){
                            Icon(Icons.Filled.Key,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp))
                            Text(if(approved)"Manage key"else"Connect provider")
                        }
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            OutlinedButton({if(operation==null)manual=!manual},Modifier.weight(1f).heightIn(min=48.dp).testTag("ai-manual-model-toggle"),
                                enabled=!loading){Text("Custom ID")}
                            IconButton(::requestModelCatalog,enabled=routeReady&&!loading&&!AstraOfflineNetwork.enabled&&cooldown==null,
                                modifier=Modifier.size(48.dp).chatPane(10)){Icon(Icons.Filled.Refresh,"Refresh models")}
                        }
                    }
                    if(legacyEligible)OutlinedButton(::openLegacyReview,enabled=!loading,modifier=Modifier.fillMaxWidth().testTag("provider-review-legacy-key")){
                        Text("Review existing saved key endpoint")
                    }
                    if(manual){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedTextField(visibleCustom,{custom=it.take(256);customTouched=true},Modifier.weight(1f).testTag("ai-manual-model-input"),
                                label={Text("Model ID")},singleLine=true,enabled=!loading)
                            Button({selectDisplayed(provider,visibleCustom.trim(),base)},enabled=safeProviderModelId(visibleCustom.trim())&&!loading){Text("Use")}
                        }
                        TextButton({inspectModel(visibleCustom.trim())},enabled=safeProviderModelId(visibleCustom.trim())&&!loading){Text("Inspect entered model")}
                    }
                    val previous=prefs.getString("model_"+id,"").orEmpty()
                    val last=if(current.id==id)current.model else previous
                    if(last.isNotBlank()&&!manual&&query.isBlank()&&catalog.none{it.modelId==last}){
                        if(savedModelSafe==true)ActionRow(last,if(current.id==id)"Select exact route again"else"Last used",
                            {selectDisplayed(provider,last,base)}){
                            IconButton({inspectModel(last)},enabled=!loading){Icon(Icons.Filled.Info,"Inspect last-used model")}
                        }else Note(if(savedModelSafe==null)"Checking saved model ID…" else "Saved model ID hidden. Enter an exact model ID.")
                    }
                    if(workspaceId!=null){
                        OutlinedButton({
                            if(operation!=null)return@OutlinedButton
                            val candidate=visibleCustom.trim().ifBlank{last}
                            presetCandidate=if(diagnostic.providerModelIdIsSafe(provider,candidate,base))displayedRoute(provider,candidate,base)else null
                            presets=true
                        },enabled=!loading,modifier=Modifier.fillMaxWidth().testTag("provider-project-presets")){Text("Project model presets")}
                    }
                    if(approved&&routeReady){
                        if(AstraOfflineNetwork.enabled)Note("AstraOffline is on; showing local catalog evidence only.")
                        cooldown?.let{Note(if(it.manual)"Provider has an unresolved quota/rate pause."else"Provider cooldown until "+java.util.Date(requireNotNull(it.resumeAt)))}
                        val observed=snapshot
                        if(observed==null){
                            Note("No locally observed catalog for this configured endpoint/key. Load metadata explicitly; no inference request is made.")
                            Button(::requestModelCatalog,Modifier.fillMaxWidth().testTag("provider-load-catalog"),enabled=!loading&&!AstraOfflineNetwork.enabled&&cooldown==null){Text("Load provider model catalog")}
                        }else{
                            Note(observed.models.size.toString()+" model entries observed · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(observed.observedAtEpochMillis))+
                                (if(observed.isFresh())" · recent evidence"else" · stale evidence, refresh before relying on current limits/prices"))
                        }
                        if(catalog.isNotEmpty()){
                            OutlinedTextField(query,{query=it.take(256)},Modifier.fillMaxWidth().testTag("ai-model-search"),
                                singleLine=true,placeholder={Text("Search models")},leadingIcon={Icon(Icons.Filled.Search,null)},enabled=!loading)
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                ModelEvidenceFilter.entries.forEach{item->FilterChip(filter==item,{filter=item},{Text(item.title)},enabled=!loading)}
                            }
                            if(filtered.isEmpty()&&!loading)Note("No models match these known-capability filters.")
                        }
                    }else if(approved&&connected!=null)Note("Saved credential is not ready for this exact configured endpoint. Review the connection before requesting metadata.")
                    if(failure.isNotBlank())Text(failure,color=MaterialTheme.colorScheme.error)
                    if(current.id!=id)Note("Your next message may share chat context with "+provider.displayName+" after exact route selection.")
                            }
                        }
                    if (!approved && !manual && connected != null) {
                        val alternatives=AiProvider.entries.filter{it!=provider}.sortedByDescending{it in connected.orEmpty()}
                        item("switch-heading"){SectionHeading("Switch provider")}
                        items(alternatives,key={"alt-"+it.id}){destination->
                            ActionRow(destination.displayName,if(destination in connected.orEmpty())"Key saved"else"API",{if(operation==null)provider=destination})
                        }
                    }else items(filtered,key={it.modelId}){item->
                        val active=item.provider==current.provider&&item.modelId==current.model&&current.cli==null
                        val summary=listOfNotNull(item.modelId.takeIf{it!=item.displayName},
                            item.contextWindowTokens?.let{if(it>=1000)(it/1000).toString()+"k context"else it.toString()+" tokens"},
                            "Tools".takeIf{item.supportsToolCalling==AiCapabilitySupport.SUPPORTED},
                            "Streaming".takeIf{item.supportsStreaming==AiCapabilitySupport.SUPPORTED}).joinToString(" · ")
                        ModelCatalogCard(item.displayName.ifBlank{item.modelId},summary,active,!loading,
                            onPick={
                                val expected=catalogEvidenceId
                                if(expected==null||!evidenceStillCurrent(provider,base,expected))failure="Provider route changed. Refresh the model catalog."
                                else selectDisplayed(provider,item.modelId,base,expected)
                            },onInspect={inspectModel(item.modelId,true)},favorite=item.modelId in starred,
                            onFavorite={
                                if(operation==null){
                                    starred=if(item.modelId in starred)starred-item.modelId else starred+item.modelId
                                    prefs.edit().putStringSet("starred_$id",starred).apply()
                                }
                            })
                    }
                }

                }
            }
        }
    }
    details?.let{selection->
        val raw=selection.raw
        val sameRoute={evidenceStillCurrent(raw.provider,selection.base,selection.routeId)}
        ProviderModelDetails(raw,selection.base,diagnostic,routeReady&&sameRoute(),cooldown,selection.catalogFresh,
            onUse={details=null;selectDisplayed(raw.provider,raw.modelId,selection.base,selection.routeId)},
            onChanged={refresh++},
            onPreset=if(workspaceId!=null)({
                if(sameRoute()){presetCandidate=displayedRoute(raw.provider,raw.modelId,selection.base);details=null;presets=true}
                else{details=null;failure="Provider route changed. Review the preset again."}
            })else null,
            onDismiss={details=null},expectedEvidenceRouteId=selection.routeId,routeStillCurrent=sameRoute)
    }
    if(presets&&workspaceId!=null){
        ProviderProjectPresets(workspaceId,prefs,connected.orEmpty(),presetCandidate,
            onUse={chosen->presets=false;selectExact(chosen)},onDismiss={presets=false})
    }
    legacyReview?.let{review->AlertDialog(onDismissRequest={legacyReview=null},title={Text("Confirm the original saved custom key?")},
        text={Column{
            Note(review.provider.displayName+" · "+providerEndpointDisplay(review.provider,review.base))
            Note("This is a local one-time migration of the existing saved key. Confirm only if you originally saved that key for this exact endpoint. If unsure, cancel and re-enter the correct key. No provider request or secret display occurs.")
        }},confirmButton={TextButton({
            legacyReview=null
            if(!evidenceStillCurrent(review.provider,review.base,review.routeId)){failure="Configured endpoint changed. Review the original key again.";return@TextButton}
            if(operation!=null)return@TextButton
            operation=ModelPickerOperation.CONFIRM_KEY
            scope.launch{
                try{
                    withContext(Dispatchers.IO){
                        check(evidenceStillCurrent(review.provider,review.base,review.routeId)){"Provider route changed"}
                        assistant.confirmLegacyApiKeyEndpoint(review.provider,review.base)
                    }
                    failure="";connecting=false;refresh++
                }catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){failure="Saved key could not be bound. Re-enter the key for this exact endpoint."}
                finally{operation=null}
            }
        },enabled=!loading&&legacyEligible&&evidenceStillCurrent(review.provider,review.base,review.routeId)){Text("Confirm original endpoint")}},dismissButton={TextButton({legacyReview=null}){Text("Cancel")}})}


}


/** Give the actual catalog model name the full available line on a phone.
 * Evidence and favorite each retain their own separate 48dp controls. */
@Composable
internal fun ModelCatalogCard(label:String,summary:String,isSelected:Boolean,enabled:Boolean,onPick:()->Unit,
    onInspect:()->Unit,favorite:Boolean,onFavorite:()->Unit){
    val colors=MaterialTheme.colorScheme
    val ink=if(isSelected)colors.onPrimaryContainer else colors.onSurface
    val muted=if(isSelected)colors.onPrimaryContainer else colors.onSurfaceVariant
    Surface(onClick=onPick,enabled=enabled,modifier=Modifier.fillMaxWidth().chatPane(15,isSelected)
        .semantics{selected=isSelected},color=Color.Transparent,shape=MaterialTheme.shapes.medium){
        Column(Modifier.fillMaxWidth().padding(start=12.dp,end=6.dp,top=10.dp,bottom=3.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Icon(Icons.Filled.Hub,null,Modifier.size(18.dp),tint=if(isSelected)ink else colors.secondary)
                Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,
                    color=ink,fontWeight=FontWeight.SemiBold,maxLines=3,overflow=TextOverflow.Ellipsis)
                if(isSelected)Icon(Icons.Filled.Check,"Selected model",Modifier.size(20.dp),tint=ink)
            }
            if(summary.isNotBlank())Text(summary,style=MaterialTheme.typography.bodySmall,color=muted)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
                IconButton(onInspect,modifier=Modifier.size(48.dp),enabled=enabled){
                    Icon(Icons.Filled.Info,"Inspect model evidence",tint=muted)
                }
                IconButton(onFavorite,modifier=Modifier.size(48.dp),enabled=enabled){
                    Icon(if(favorite)Icons.Filled.Star else Icons.Filled.StarBorder,"Favorite model",
                        tint=if(favorite&&!isSelected)colors.primary else muted)
                }
            }
        }
    }
}
