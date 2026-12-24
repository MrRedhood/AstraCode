package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.connectors.*
import com.astracode.ui.theme.glass
import com.astracode.ui.theme.BlueprintLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

internal enum class ModelEvidenceFilter(val title:String){
    ALL("All"),TOOLS("Known tools"),STREAM("Known streaming"),VISION("Known image input"),PRICE("Known price");
    fun accepts(model:AiModelCapabilities)=when(this){
        ALL->true;TOOLS->model.supportsToolCalling==AiCapabilitySupport.SUPPORTED
        STREAM->model.supportsStreaming==AiCapabilitySupport.SUPPORTED
        VISION->"image" in model.inputModalities
        PRICE->model.pricing!=null
    }
}
internal fun providerCapabilityEvidence(source:AiCapabilitySource)=when(source){
    AiCapabilitySource.PROVIDER_MODEL_METADATA->"Provider catalog metadata"
    AiCapabilitySource.PROVIDER_API_CONTRACT->"Provider API contract"
    AiCapabilitySource.PROVIDER_METADATA_AND_API_CONTRACT->"Catalog and API contract"
    AiCapabilitySource.USER_CONFIRMED->"User-confirmed documentation"
    AiCapabilitySource.UNKNOWN->"No capability evidence"
}
internal fun providerCatalogError(error:Exception):String=when(error){
    is AstraOfflineException->"AstraOffline blocks provider catalog requests."
    is AiRequestCancelledException->"Catalog request cancelled."
    is AiProviderRequestException->when(error.statusCode?:0){
        401,403->"Provider rejected credentials or account permissions."
        429->"Provider rate or quota pause. Inspect the provider's limits."
        404,400,422->"Provider model catalog endpoint rejected the request."
        in 500..599->"Provider catalog unavailable."
        else->"Provider catalog did not complete. Check the exact API route."
    }
    else->"Model catalog unavailable. Verify the exact configured endpoint and key."
}
internal fun modelSupportLabel(value:AiCapabilitySupport)=when(value){
    AiCapabilitySupport.SUPPORTED->"Supported";AiCapabilitySupport.UNSUPPORTED->"Unsupported";else->"Unknown"
}
private fun countLabel(value:Long?)=value?.let{String.format(Locale.US,"%,d",it)}?:"Unknown"
private fun priceLabel(value:Double)="\$"+String.format(Locale.US,"%.5g",value)

@Composable
private fun EvidenceMetric(title:String,value:String,modifier:Modifier=Modifier){
    Column(modifier.glass(radius=8).padding(9.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text(title,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,style=MaterialTheme.typography.titleSmall)
    }
}
@Composable
private fun HealthReceiptCard(value:AiProviderHealthObservation){
    Column(Modifier.fillMaxWidth().glass(radius=10).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(if(value.succeeded)Icons.Filled.CheckCircle else Icons.Filled.Info,null,tint=if(value.succeeded)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
            Text(value.outcome.description,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
        }
        Note(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(value.observedAtEpochMillis))+
            (value.statusCode?.let{" · HTTP "+it}.orEmpty()))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            EvidenceMetric("Total elapsed",value.elapsedMillis.toString()+" ms",Modifier.weight(1f))
            EvidenceMetric("First real text",value.firstTextMillis?.let{it.toString()+" ms"}?:"Not observed",Modifier.weight(1f))
        }
        val usage=value.usage
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            EvidenceMetric("Input tokens",countLabel(usage?.inputTokens),Modifier.weight(1f))
            EvidenceMetric("Output tokens",countLabel(usage?.outputTokens),Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            EvidenceMetric("Total tokens",countLabel(usage?.totalTokens),Modifier.weight(1f))
            EvidenceMetric("Cached input",countLabel(usage?.cachedInputTokens),Modifier.weight(1f))
        }
        if(usage?.estimatedCostUsd!=null)Note("Estimated from recent provider catalog price: "+priceLabel(requireNotNull(usage.estimatedCostUsd))+". Actual provider billing may differ.")
        else Note("Price or complete metered usage not returned; no zero-cost claim.")
        Note("This is the exact bounded diagnostic, not proof of tool calling, image support, long-context quality or present future availability.")
    }
}

@Composable
internal fun ProviderModelDetails(
    raw:AiModelCapabilities,base:String,assistant:WorkspaceAiAssistant,
    configured:Boolean,cooldown:ProviderCooldown?,catalogFresh:Boolean,
    onUse:()->Unit,onChanged:()->Unit,onPreset:(()->Unit)?,onDismiss:()->Unit,
    expectedEvidenceRouteId:String?=null,routeStillCurrent:()->Boolean={true}
){
    val scope=rememberCoroutineScope()
    var effective by remember(raw,base){mutableStateOf(raw)}
    var health by remember(raw,base){mutableStateOf<AiProviderHealthObservation?>(null)}
    var testBusy by remember{mutableStateOf(false)}
    var showTestReview by remember{mutableStateOf(false)}
    var showConfirm by remember{mutableStateOf(false)}
    var ready by remember{mutableStateOf(false)}
    var attested by remember{mutableStateOf(false)}
    var confirmTools by remember{mutableStateOf(false)}
    var confirmStream by remember{mutableStateOf(false)}
    var context by remember{mutableStateOf("")}
    var saving by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val endpoint=remember(raw.provider,base){runCatching{providerEndpointDisplay(raw.provider,base)}.getOrNull()}
    val offline=AstraOfflineNetwork.enabled
    DisposableEffect(assistant){onDispose{if(testBusy)assistant.cancelActiveRequests()}}
    LaunchedEffect(raw,base,expectedEvidenceRouteId){
        if(!routeStillCurrent()){ready=false;error="Provider endpoint or credential changed. Reopen model evidence.";return@LaunchedEffect}
        val observed=withContext(Dispatchers.IO){
            val confirmation=runCatching{assistant.userCapabilityConfirmations(raw.provider,raw.modelId,base)}.getOrDefault(AiUserCapabilityConfirmations())
            Triple(confirmation,runCatching{assistant.applyUserCapabilityOverrides(raw,base)}.getOrDefault(raw),
                runCatching{assistant.cachedProviderHealth(raw.provider,raw.modelId,base)}.getOrNull())
        }
        if(routeStillCurrent()){
            val (confirmation,capabilities,last)=observed
            context=confirmation.contextWindowTokens?.toString().orEmpty();confirmTools=confirmation.toolCallingConfirmed&&raw.supportsToolCalling!=AiCapabilitySupport.UNSUPPORTED
            confirmStream=confirmation.streamingConfirmed&&raw.supportsStreaming!=AiCapabilitySupport.UNSUPPORTED;effective=capabilities;health=last
            ready=true
        }else{ready=false;health=null;error="Provider endpoint or credential changed. Reopen model evidence."}
    }
    Dialog(onDismissRequest={if(testBusy)assistant.cancelActiveRequests();onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){BlueprintLabel("MODEL EVIDENCE");Text(raw.displayName,style=MaterialTheme.typography.titleLarge)}
                    IconButton({if(testBusy)assistant.cancelActiveRequests();onDismiss()}){Icon(Icons.Filled.Close,"Close model evidence")}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Note(raw.provider.displayName+" / "+raw.modelId)
                    if(endpoint!=null)Note(endpoint)
                    if(!routeStillCurrent())Note("Provider endpoint or credential changed. This evidence is historical; close and reopen before using it.")
                    Note("Catalog evidence: "+providerCapabilityEvidence(raw.source)+(if(catalogFresh&&routeStillCurrent())" · observed within 15 minutes"else" · may be stale or not listed"))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        EvidenceMetric("Context window",countLabel(effective.contextWindowTokens),Modifier.weight(1f))
                        EvidenceMetric("Max output",countLabel(effective.maxOutputTokens),Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        EvidenceMetric("Tool calling",modelSupportLabel(effective.supportsToolCalling),Modifier.weight(1f))
                        EvidenceMetric("Streaming",modelSupportLabel(effective.supportsStreaming),Modifier.weight(1f))
                    }
                    EvidenceMetric("Input modalities",effective.inputModalities.sorted().joinToString(", ").ifBlank{"Unknown"},Modifier.fillMaxWidth())
                    EvidenceMetric("Output modalities",effective.outputModalities.sorted().joinToString(", ").ifBlank{"Unknown"},Modifier.fillMaxWidth())
                    raw.pricing?.let{pricing->
                        Note((if(catalogFresh)"Recent"else"Last observed (may be stale)")+" provider prices per million tokens")
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            EvidenceMetric("Input",priceLabel(pricing.inputUsdPerMillionTokens),Modifier.weight(1f))
                            EvidenceMetric("Output",priceLabel(pricing.outputUsdPerMillionTokens),Modifier.weight(1f))
                        }
                        Note("Cached input: "+(pricing.cachedInputUsdPerMillionTokens?.let(::priceLabel)?:"Unknown"))
                    }?:Note("Provider did not disclose model pricing here.")
                    if(effective.source==AiCapabilitySource.USER_CONFIRMED)Note("User-confirmed exact route documentation is applied. Explicit unsupported capabilities and lower known catalog context limits are not overridden.")
                    SectionHeading("Verify exact API connection")
                    Note("Saving a key or listing models does not verify generation. Test one selected model only; no project, conversation or tool context is included.")
                    if(offline)Note("AstraOffline is on. Network diagnostic blocked.")
                    cooldown?.let{Note(if(it.manual)"Provider has a manual rate/quota pause. Check your account and resolve it in Unlimited Workflow."else"Provider Retry-After until "+java.util.Date(requireNotNull(it.resumeAt)))}
                    if(testBusy){
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton({assistant.cancelActiveRequests()},modifier=Modifier.testTag("provider-health-cancel")){Text("Cancel diagnostic")}
                    }else Button({if(routeStillCurrent())showTestReview=true else error="Provider route changed. Reopen model evidence."},enabled=configured&&endpoint!=null&&!offline&&cooldown==null&&ready&&routeStillCurrent(),modifier=Modifier.fillMaxWidth().testTag("provider-health-review")){
                        Text("Review one streaming test")
                    }
                    health?.let{HealthReceiptCard(it)}
                    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                    SectionHeading("Confirm independently documented capabilities")
                    OutlinedButton({showConfirm=!showConfirm},enabled=ready&&endpoint!=null&&!testBusy&&!saving&&routeStillCurrent()){
                        Text(if(showConfirm)"Hide documentation confirmations"else"Review capability confirmations")
                    }
                    if(showConfirm){
                        Note("Only attest capabilities you verified in the provider's documentation for this exact model and endpoint. Unknown flags stay unknown unless confirmed; a health test does not confirm tools or vision.")
                        OutlinedTextField(context,{context=it.filter(Char::isDigit).take(11);attested=false},Modifier.fillMaxWidth(),
                            label={Text("Verified context tokens (optional)")},enabled=!saving,singleLine=true)
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(confirmTools,{confirmTools=it;attested=false},enabled=!saving&&raw.supportsToolCalling!=AiCapabilitySupport.UNSUPPORTED)
                            Text("Documentation confirms native tool calling")
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(confirmStream,{confirmStream=it;attested=false},enabled=!saving&&raw.supportsStreaming!=AiCapabilitySupport.UNSUPPORTED)
                            Text("Documentation confirms streaming")
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(attested,{attested=it},enabled=!saving,modifier=Modifier.testTag("provider-capability-attestation"))
                            Text("I verified these exact model capabilities")
                        }
                        Button({
                            if(!routeStillCurrent()){error="Provider route changed. Reopen model evidence.";return@Button}
                            val amount=context.toLongOrNull();val tools=confirmTools;val stream=confirmStream
                            saving=true;scope.launch{
                                try{
                                    effective=withContext(Dispatchers.IO){
                                        check(routeStillCurrent()){"Provider route changed"}
                                        assistant.saveUserCapabilityOverrides(raw.provider,raw.modelId,amount,tools,stream,base,expectedEvidenceRouteId)
                                        check(routeStillCurrent()){"Provider route changed"}
                                        assistant.applyUserCapabilityOverrides(raw,base)
                                    }
                                    if(routeStillCurrent()){attested=false;error="";onChanged()}
                                    else{ready=false;error="Provider route changed. Reopen model evidence."}
                                }catch(cancel:CancellationException){throw cancel}
                                catch(_:Exception){error="Could not save these exact-route confirmations."}
                                finally{saving=false}
                            }
                        },enabled=attested&&!saving&&routeStillCurrent()&&(context.isBlank()||context.toLongOrNull()?.let{it in 1..10_000_000_000L}==true),modifier=Modifier.fillMaxWidth()){
                            Text("Save reviewed confirmations")
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    if(onPreset!=null)OutlinedButton({if(routeStillCurrent())onPreset()else error="Provider route changed. Reopen model evidence."},Modifier.weight(1f),enabled=!testBusy&&!saving&&endpoint!=null&&routeStillCurrent()){Text("Project preset")}
                    Button({if(routeStillCurrent())onUse()else error="Provider route changed. Reopen model evidence."},Modifier.weight(1f),enabled=!testBusy&&!saving&&endpoint!=null&&safeProviderModelId(raw.modelId)&&routeStillCurrent()){Text("Use exact route")}
                }
            }
        }
    }
    if(showTestReview)AlertDialog(onDismissRequest={showTestReview=false},title={Text("Run this one provider test?")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Note(raw.provider.displayName+" / "+raw.modelId)
            Note(endpoint.orEmpty())
            Note("One streamed request with fixed prompt: "+AI_PROVIDER_HEALTH_PROMPT+" Requested output cap: "+AI_PROVIDER_HEALTH_OUTPUT_CAP+" tokens. Provider protocol may include reasoning and other metering. Charges may apply even if the test fails. No project, history, user request, files, tools or alternate model sent.")
        }},
        confirmButton={TextButton({
            showTestReview=false
            if(!routeStillCurrent()){error="Provider route changed. Reopen model evidence.";return@TextButton}
            testBusy=true;error=""
            scope.launch{
                try{
                    assistant.beginOperation()
                    // The caller supplies the picker-owned diagnostic assistant.
                    val result=cancellableProviderRequest(assistant::cancelActiveRequests){
                        check(routeStillCurrent()){"Provider route changed"}
                        assistant.testConnection(raw.provider,raw.modelId,base,expectedEvidenceRouteId)
                    }
                    if(routeStillCurrent()){
                        health=result.observation
                        if(result.observation==null)error=result.message
                        onChanged()
                    }else{health=null;ready=false;error="Provider route changed. Reopen model evidence."}
                }catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){error="Diagnostic could not complete. No success recorded."}
                finally{testBusy=false}
            }
        },enabled=!AstraOfflineNetwork.enabled&&configured&&!testBusy&&routeStillCurrent()){Text("Run one test")}},
        dismissButton={TextButton({showTestReview=false}){Text("Cancel")}})
}

internal val presetTasks=listOf("General","Planning","Implementation","Review","Fast focused tasks")
internal data class ProjectModelPreset(val id:String,val name:String,val task:String,val provider:AiProvider,val model:String,val endpointId:String){
    init{
        require(id.matches(Regex("[a-f0-9]{32}"))&&name.length in 1..60&&name==name.trim()&&name.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&cleaned(name)==name&&task in presetTasks&&safeProviderModelId(model)&&endpointId.matches(Regex("[a-f0-9]{64}")))
    }
    fun matchesEndpoint(prefs:SharedPreferences):Boolean=runCatching{
        endpointId==providerEndpointIdentity(provider,prefs.getString("base_url_"+provider.id,"").orEmpty())
    }.getOrDefault(false)
    fun encode()=JSONObject().put("id",id).put("name",name).put("task",task).put("provider",provider.id).put("model",model).put("endpoint",endpointId).toString()
    companion object{
        fun create(name:String,task:String,route:ChatRoute,prefs:SharedPreferences):ProjectModelPreset{
            require(route.cli==null)
            val exact=providerEndpointIdentity(route.provider,prefs.getString("base_url_"+route.provider.id,"").orEmpty())
            require(route.reviewedEndpointId==null||route.reviewedEndpointId==exact){"Endpoint changed before preset was saved."}
            return ProjectModelPreset(UUID.randomUUID().toString().replace("-",""),name.trim(),task,route.provider,route.model,exact)
        }
        fun decode(raw:String):ProjectModelPreset{
            require(raw.length<=2000);val value=JSONObject(raw)
            val provider=AiProvider.entries.single{it.id==value.getString("provider")}
            return ProjectModelPreset(value.getString("id"),value.getString("name"),value.getString("task"),provider,value.getString("model"),value.getString("endpoint"))
        }
    }
}
@Composable
internal fun ProviderProjectPresets(
    workspace:String,prefs:SharedPreferences,approved:Set<AiProvider>,
    candidate:ChatRoute?,onUse:(ChatRoute)->Unit,onDismiss:()->Unit
){
    val context=LocalContext.current
    val records=remember(context,workspace){ProjectRecords(context,workspace)}
    val scope=rememberCoroutineScope()
    var presets by remember(workspace){mutableStateOf<List<ProjectModelPreset>>(emptyList())}
    var loaded by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var task by remember{mutableStateOf("General")}
    suspend fun read():List<ProjectModelPreset> = withContext(Dispatchers.IO){
        val data=records.read("chat-model-presets-v1");require(data.size<=24)
        data.values.map{ProjectModelPreset.decode(it)}.sortedBy{it.name}
    }
    LaunchedEffect(workspace){
        try{presets=read();loaded=true}catch(cancel:CancellationException){throw cancel}catch(_:Exception){error="Saved model presets unavailable."}
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text("Project model presets")},
        text={Column(Modifier.heightIn(max=560.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Note("Encrypted local project choices for a future explicit selection. Task labels never switch models automatically. No credentials or duplicated endpoint URLs are stored.")
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(candidate!=null&&candidate.cli==null&&safeProviderModelId(candidate.model)){
                SectionHeading("Save displayed route")
                Note(candidate.label+" / "+candidate.model)
                runCatching{providerEndpointDisplay(candidate.provider,prefs.getString("base_url_"+candidate.provider.id,"").orEmpty())}.getOrNull()?.let{Note(it)}
                OutlinedTextField(name,{name=it.take(60)},Modifier.fillMaxWidth().testTag("provider-preset-name"),label={Text("Preset name")},enabled=loaded&&!busy,singleLine=true)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    presetTasks.forEach{value->FilterChip(task==value,{task=value},{Text(value)},enabled=loaded&&!busy)}
                }
                val valid=name.trim().length in 1..60&&name.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&cleaned(name)==name&&runCatching{providerEndpointIdentity(candidate.provider,prefs.getString("base_url_"+candidate.provider.id,"").orEmpty())}.isSuccess
                OutlinedButton({
                    val item=runCatching{ProjectModelPreset.create(name,task,candidate,prefs)}.getOrNull()
                    if(item==null){error="Review the current exact endpoint and choose a valid preset name.";return@OutlinedButton}
                    busy=true
                    scope.launch{
                        try{
                            val current=read();require(current.size<24&&current.none{it.name.equals(item.name,true)}){"Choose a unique name and keep at most 24 presets."}
                            withContext(Dispatchers.IO){records.save("chat-model-presets-v1",(current+item).associate{it.id to it.encode()})}
                            presets=(current+item).sortedBy{it.name};name="";error=""
                        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){error="Could not save preset. Choose a unique name and check the project preset limit."}
                        finally{busy=false}
                    }
                },enabled=loaded&&!busy&&valid&&presets.size<24,modifier=Modifier.fillMaxWidth().testTag("provider-preset-save")){Text("Save exact project preset")}
            }
            if(loaded&&presets.isEmpty())Note("No saved project model presets yet.")
            presets.forEach{item->
                Column(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp)){
                    Text(item.name+" · "+item.task,style=MaterialTheme.typography.titleSmall)
                    Note(item.provider.displayName+" / "+item.model)
                    val same=item.matchesEndpoint(prefs)
                    if(!same)Note("Configured endpoint changed. Review and save a new preset.")
                    else if(item.provider !in approved)Note("Connect this API provider before using the preset.")
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        TextButton({if(item.matchesEndpoint(prefs))onUse(ChatRoute(item.provider,item.model,reviewedEndpointId=item.endpointId.takeIf{item.provider.customEndpoint}))},enabled=loaded&&!busy&&same&&item.provider in approved){Text("Use")}
                        TextButton({busy=true;scope.launch{
                            try{
                                val next=read().filterNot{it.id==item.id}
                                withContext(Dispatchers.IO){records.save("chat-model-presets-v1",next.associate{it.id to it.encode()})}
                                presets=next;error=""
                            }catch(cancel:CancellationException){throw cancel}catch(_:Exception){error="Could not remove preset."}finally{busy=false}
                        }},enabled=loaded&&!busy){Text("Remove")}
                    }
                }
            }
        }},confirmButton={TextButton(onDismiss){Text("Close")}})
}
