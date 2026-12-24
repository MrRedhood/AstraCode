package com.astracode.connectors

import android.content.Context
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

private const val PROVIDER_CATALOG_CACHE_MAX_CHARS=1_500_000
private const val PROVIDER_CATALOG_MAX_MODELS=500
private const val PROVIDER_CATALOG_TTL=15L*60L*1000L

internal fun providerEvidenceHash(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}

/** Exact normalized user-approved route identity. No API key, raw custom URL, or query is persisted. */
fun providerEndpointIdentity(provider:AiProvider,customBaseUrl:String=""):String{
    val uri=URI(AiProviderAdapters.forProvider(provider).streamingUrl(customBaseUrl))
    require(uri.scheme.equals("https",true)&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&uri.fragment==null)
    if(provider.customEndpoint)require(!AiSecretRedactor.redact(uri.rawPath.orEmpty()).wasRedacted&&
        !Regex("(?i)%0a|%0d|%00").containsMatchIn(uri.rawPath.orEmpty())){"Custom endpoint path must not contain credential-like or control data."}
    val host=uri.host.lowercase(Locale.ROOT)
    val port=if(uri.port==-1)443 else uri.port
    require(port in 1..65535)
    return providerEvidenceHash(provider.id+"\u0000https\u0000"+host+"\u0000"+port+"\u0000"+uri.rawPath.orEmpty()+"\u0000"+uri.rawQuery.orEmpty())
}
fun providerEndpointDisplay(provider:AiProvider,customBaseUrl:String="",catalog:Boolean=false):String{
    val adapter=AiProviderAdapters.forProvider(provider)
    val uri=URI(if(catalog)adapter.modelCatalogUrl(customBaseUrl)else adapter.streamingUrl(customBaseUrl))
    val path=AiSecretRedactor.redact(uri.rawPath.orEmpty()).content.take(200)
    return "https://"+uri.host+(if(uri.port!=-1&&uri.port!=443)":"+uri.port else "")+path
}
fun safeProviderModelId(value:String):Boolean=value.length in 1..256&&value==value.trim()&&
    value.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&!AiSecretRedactor.redact(value).wasRedacted
private fun safeCatalogSet(values:Set<String>):Set<String> = values.filter{it.matches(Regex("[a-zA-Z0-9_.-]{1,64}"))&&
    !AiSecretRedactor.redact(it).wasRedacted}.sorted().take(32).toSet()
internal fun safeCatalogModel(value:AiModelCapabilities):AiModelCapabilities?{
    if(!safeProviderModelId(value.modelId))return null
    val label=AiSecretRedactor.redact(value.displayName.take(512)).content
        .filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.trim().take(180).ifBlank{value.modelId.take(180)}
    val pricing=value.pricing?.takeIf{it.inputUsdPerMillionTokens in 0.0..1e9&&it.outputUsdPerMillionTokens in 0.0..1e9&&
        (it.cachedInputUsdPerMillionTokens==null||it.cachedInputUsdPerMillionTokens in 0.0..1e9)}
    return value.copy(displayName=label,contextWindowTokens=value.contextWindowTokens?.takeIf{it in 1..10_000_000_000L},
        maxOutputTokens=value.maxOutputTokens?.takeIf{it in 1..10_000_000_000L},inputModalities=safeCatalogSet(value.inputModalities),
        outputModalities=safeCatalogSet(value.outputModalities),supportedParameters=safeCatalogSet(value.supportedParameters),pricing=pricing)
}

/** Provider metadata is untrusted and can maliciously reflect the credential or
 * the configured custom URL. Use exact values in-memory only; none are written
 * to the catalog, health receipt, error message or diagnostics. */
internal class ProviderReflectionGuard(provider:AiProvider,customBaseUrl:String,credential:String?){
    private val secrets=credential?.takeIf{it.isNotBlank()}?.let{value->
        listOf(value,java.net.URLEncoder.encode(value,"UTF-8")).distinct()
    }.orEmpty()
    private val endpoints=if(provider.customEndpoint)buildList{
        customBaseUrl.trim().trimEnd('/').takeIf{it.isNotBlank()}?.let(::add)
        runCatching{AiProviderAdapters.forProvider(provider).streamingUrl(customBaseUrl)}.getOrNull()?.let(::add)
        runCatching{AiProviderAdapters.forProvider(provider).modelCatalogUrl(customBaseUrl)}.getOrNull()?.let(::add)
        runCatching{URI(AiProviderAdapters.forProvider(provider).streamingUrl(customBaseUrl)).host}.getOrNull()?.takeIf{it.isNotBlank()}?.let(::add)
    }.distinct() else emptyList()
    fun credentialReflected(value:String)=secrets.any{secret->if(secret.length>=8)value.contains(secret,ignoreCase=true) else value.equals(secret,ignoreCase=true)}
    fun permits(value:String):Boolean=
        !credentialReflected(value)&&endpoints.none{endpoint->if(endpoint.length>=8)value.contains(endpoint,ignoreCase=true) else value.equals(endpoint,ignoreCase=true)}
    /** Inspect decoded JSON values before adapters normalize names or parameters. */
    fun permitsCatalogItem(item:JSONObject):Boolean{
        val pending=ArrayDeque<Pair<Any?,Int>>()
        pending.add(item to 0)
        var remaining=4096
        while(pending.isNotEmpty()){
            val (value,depth)=pending.removeFirst()
            if(--remaining<0||depth>12)return false
            when(value){
                is String->if(!permits(value))return false
                is JSONObject->{
                    val keys=value.keys()
                    while(keys.hasNext()){
                        val key=keys.next()
                        if(!permits(key)||pending.size>=4096)return false
                        pending.add(value.opt(key) to depth+1)
                    }
                }
                is JSONArray->{
                    if(value.length()>4096-pending.size)return false
                    for(i in 0 until value.length())pending.add(value.opt(i) to depth+1)
                }
            }
        }
        return true
    }
    fun model(value:AiModelCapabilities):AiModelCapabilities?{
        val strings=listOf(value.modelId,value.displayName)+value.inputModalities+value.outputModalities+value.supportedParameters
        if(strings.any{!permits(it)})return null
        return safeCatalogModel(value)
    }
}

data class AiUserCapabilityConfirmations(val contextWindowTokens:Long?=null,val toolCallingConfirmed:Boolean=false,val streamingConfirmed:Boolean=false)

data class AiObservedModelCatalog(val provider:AiProvider,val observedAtEpochMillis:Long,val models:List<AiModelCapabilities>){
    init{
        require(observedAtEpochMillis>0&&models.size<=PROVIDER_CATALOG_MAX_MODELS&&models.all{it.provider==provider})
        require(models.map{it.modelId}.distinct().size==models.size)
    }
    fun isFresh(now:Long=System.currentTimeMillis()):Boolean=now-observedAtEpochMillis in 0L until PROVIDER_CATALOG_TTL
}
internal data class ProviderEvidenceIdentity(val provider:AiProvider,val endpoint:String,val revision:String){
    init{require(endpoint.matches(Regex("[a-f0-9]{64}"))&&(revision=="legacy"||revision.matches(Regex("[a-f0-9]{32}"))))}
    val key get()=provider.id+"|"+endpoint+"|"+revision
}
private fun ProviderEvidenceIdentity.addIdentity(value:JSONObject)=value.put("endpoint",endpoint).put("revision",revision)
private fun ProviderEvidenceIdentity.matches(value:JSONObject)=value.optString("endpoint")==endpoint&&value.optString("revision")==revision
private fun encodeCatalogModel(value:AiModelCapabilities):JSONObject=JSONObject()
    .put("id",value.modelId).put("name",value.displayName).put("context",value.contextWindowTokens?:JSONObject.NULL)
    .put("output",value.maxOutputTokens?:JSONObject.NULL)
    .put("inputs",JSONArray(value.inputModalities.sorted())).put("outputs",JSONArray(value.outputModalities.sorted()))
    .put("tools",value.supportsToolCalling.name).put("stream",value.supportsStreaming.name)
    .put("parameters",JSONArray(value.supportedParameters.sorted())).put("source",value.source.name).apply{
        value.pricing?.let{put("pricing",JSONObject().put("input",it.inputUsdPerMillionTokens)
            .put("output",it.outputUsdPerMillionTokens).put("cached",it.cachedInputUsdPerMillionTokens?:JSONObject.NULL))}
    }
private fun JSONObject.optionalLong(name:String):Long?=if(isNull(name)||!has(name))null else getLong(name)
private fun JSONObject.optionalDouble(name:String):Double?=if(isNull(name)||!has(name))null else getDouble(name)
private fun JSONObject.boundedStringSet(name:String):Set<String>{
    val values=getJSONArray(name);require(values.length()<=32)
    return (0 until values.length()).map{values.getString(it)}.toSet()
}
private fun decodeCatalogModel(provider:AiProvider,value:JSONObject):AiModelCapabilities{
    val pricing=value.optJSONObject("pricing")?.let{AiModelPricing(it.getDouble("input"),it.getDouble("output"),it.optionalDouble("cached"))}
    return requireNotNull(safeCatalogModel(AiModelCapabilities(provider,value.getString("id"),value.getString("name"),
        contextWindowTokens=value.optionalLong("context"),maxOutputTokens=value.optionalLong("output"),
        inputModalities=value.boundedStringSet("inputs"),outputModalities=value.boundedStringSet("outputs"),
        supportsToolCalling=AiCapabilitySupport.valueOf(value.getString("tools")),
        supportsStreaming=AiCapabilitySupport.valueOf(value.getString("stream")),
        supportedParameters=value.boundedStringSet("parameters"),source=AiCapabilitySource.valueOf(value.getString("source")),pricing=pricing)))
}
internal fun encodeObservedCatalog(identity:ProviderEvidenceIdentity,snapshot:AiObservedModelCatalog):String{
    require(snapshot.provider==identity.provider)
    val items=JSONArray()
    snapshot.models.forEach{value->val safe=requireNotNull(safeCatalogModel(value));require(safe==value);items.put(encodeCatalogModel(safe))}
    val encoded=identity.addIdentity(JSONObject().put("at",snapshot.observedAtEpochMillis).put("models",items)).toString()
    require(encoded.length<=PROVIDER_CATALOG_CACHE_MAX_CHARS)
    return encoded
}
internal fun decodeObservedCatalog(identity:ProviderEvidenceIdentity,raw:String):AiObservedModelCatalog?{
    if(raw.length>PROVIDER_CATALOG_CACHE_MAX_CHARS)return null
    return runCatching{
        val root=JSONObject(raw)
        if(!identity.matches(root))return null
        val items=root.getJSONArray("models");require(items.length()<=PROVIDER_CATALOG_MAX_MODELS)
        AiObservedModelCatalog(identity.provider,root.getLong("at"),(0 until items.length()).map{decodeCatalogModel(identity.provider,items.getJSONObject(it))})
    }.getOrNull()
}

/** All persisted entries are bounded public model metadata or structured diagnostic counts, never credentials, prompt/response, raw provider error or query URLs. */
/** Nonsecret, process-local rendering epoch. Authoritative credential revisions
 * and transport checks still use the synchronized persisted identity. */
data class ProviderCredentialDisplayEpoch(val sequence:Long,val changing:Boolean)

internal class ProviderCredentialDisplayClock {
    @Volatile private var value=ProviderCredentialDisplayEpoch(0,false)
    private val observers=java.util.concurrent.CopyOnWriteArrayList<(ProviderCredentialDisplayEpoch)->Unit>()
    fun current()=value
    fun observe(observer:(ProviderCredentialDisplayEpoch)->Unit):AutoCloseable{
        observers.add(observer)
        runCatching{observer(value)}
        return AutoCloseable{observers.remove(observer);Unit}
    }
    // Caller holds the credential mutation monitor; callbacks must be nonblocking.
    fun <T> aroundMutation(change:()->T):T{
        publish(ProviderCredentialDisplayEpoch(value.sequence+1,true))
        try{return change()}
        finally{publish(ProviderCredentialDisplayEpoch(value.sequence+1,false))}
    }
    private fun publish(next:ProviderCredentialDisplayEpoch){
        value=next
        observers.forEach{observer->runCatching{observer(next)}}
    }
}

internal class ProviderEvidenceStore(context:Context){
    private val prefs=context.applicationContext.getSharedPreferences("astracode_provider_evidence_v2",Context.MODE_PRIVATE)
    private companion object{val lock=Any();val displayClock=ProviderCredentialDisplayClock()}
    fun displayEpoch()=displayClock.current()
    fun observeDisplayEpoch(observer:(ProviderCredentialDisplayEpoch)->Unit)=displayClock.observe(observer)
    fun identity(provider:AiProvider,base:String):ProviderEvidenceIdentity=synchronized(lock){
        val revision=prefs.getString("revision_"+provider.id,"legacy")?.takeIf{it=="legacy"||it.matches(Regex("[a-f0-9]{32}"))}?:error("Provider evidence revision unavailable")
        ProviderEvidenceIdentity(provider,providerEndpointIdentity(provider,base),revision)
    }
    /** All credential epochs, not any credential bytes. Enables bounded in-memory
     * safety decisions to expire immediately when any provider saves/removes a key. */
    fun credentialSafetyRevision():String=synchronized(lock){
        providerEvidenceHash(AiProvider.entries.joinToString("\u0000"){provider->
            provider.id+":"+prefs.getString("revision_"+provider.id,"legacy").orEmpty()
        })
    }
    private fun invalidate(provider:AiProvider,pending:Boolean){
        val revision=UUID.randomUUID().toString().replace("-","")
        val edit=prefs.edit().putString("revision_"+provider.id,revision).remove("catalog_"+provider.id).remove("health_"+provider.id)
        // A crash during key rotation must not let an old key go to a new endpoint.
        if(pending)edit.putString("credential_endpoint_"+provider.id,"pending")
        check(edit.commit()){"Could not reset prior provider evidence."}
    }
    fun changeCredential(provider:AiProvider,base:String?,removing:Boolean=false,change:()->Unit):Unit=synchronized(lock){displayClock.aroundMutation{
        val endpoint=if(provider.customEndpoint&&!removing)providerEndpointIdentity(provider,requireNotNull(base){"Review the custom HTTPS endpoint when saving this key."})else null
        invalidate(provider,provider.customEndpoint)
        change()
        if(provider.customEndpoint){
            val key="credential_endpoint_"+provider.id
            val final=if(removing)prefs.edit().remove(key)else prefs.edit().putString(key,requireNotNull(endpoint))
            check(final.commit()){"Custom key endpoint update incomplete. Re-enter the key safely."}
        }
        Unit
    }}
    fun <T> readCredential(provider:AiProvider,base:String,read:()->T):T=synchronized(lock){
        if(provider.customEndpoint){
            val currentEndpoint=providerEndpointIdentity(provider,base)
            val bound=prefs.getString("credential_endpoint_"+provider.id,null)
            require(bound==currentEndpoint){"The saved custom API key is not confirmed for this endpoint. Review connection and confirm the original saved key or re-enter it."}
        }
        read()
    }
    fun legacyCredentialUnbound(provider:AiProvider,base:String):Boolean=synchronized(lock){
        if(!provider.customEndpoint)return@synchronized false
        providerEndpointIdentity(provider,base)
        prefs.getString("credential_endpoint_"+provider.id,null)==null
    }
    fun confirmLegacyCredential(provider:AiProvider,base:String,hasKey:()->Boolean)=synchronized(lock){displayClock.aroundMutation{
        require(provider.customEndpoint&&prefs.getString("credential_endpoint_"+provider.id,null)==null&&hasKey()){"Only an existing unbound legacy key can be confirmed."}
        val endpoint=providerEndpointIdentity(provider,base)
        invalidate(provider,false)
        check(prefs.edit().putString("credential_endpoint_"+provider.id,endpoint).commit()){"Could not bind the saved key to its reviewed endpoint."}
    }}
    private fun current(identity:ProviderEvidenceIdentity):Boolean=
        prefs.getString("revision_"+identity.provider.id,"legacy")==identity.revision
    fun catalog(identity:ProviderEvidenceIdentity):AiObservedModelCatalog?=synchronized(lock){
        if(!current(identity))return@synchronized null
        prefs.getString("catalog_"+identity.provider.id,null)?.let{decodeObservedCatalog(identity,it)}
    }
    fun saveCatalog(identity:ProviderEvidenceIdentity,snapshot:AiObservedModelCatalog)=synchronized(lock){
        if(!current(identity))return@synchronized
        val value=encodeObservedCatalog(identity,snapshot)
        check(prefs.edit().putString("catalog_"+identity.provider.id,value).commit())
    }
    fun health(identity:ProviderEvidenceIdentity,model:String,permitsModel:(String)->Boolean={true}):AiProviderHealthObservation?=synchronized(lock){
        if(!current(identity))return@synchronized null
        val rows=readHealth(identity)
        val safe=rows.filter{permitsModel(it.modelId)}
        if(safe.size!=rows.size)writeHealth(identity,safe)
        safe.firstOrNull{it.modelId==model}
    }
    private fun readHealth(identity:ProviderEvidenceIdentity):List<AiProviderHealthObservation>{
        val raw=prefs.getString("health_"+identity.provider.id,null)?:return emptyList()
        if(raw.length>20000)return emptyList()
        return runCatching{
            val root=JSONObject(raw);if(!identity.matches(root))return emptyList()
            val rows=root.getJSONArray("rows");require(rows.length()<=8)
            (0 until rows.length()).map{decodeProviderHealth(identity.provider,rows.getJSONObject(it))}
        }.getOrDefault(emptyList())
    }
    fun saveHealth(identity:ProviderEvidenceIdentity,value:AiProviderHealthObservation,permitsModel:(String)->Boolean={true})=synchronized(lock){
        require(identity.provider==value.provider&&permitsModel(value.modelId))
        if(!current(identity))return@synchronized
        val rows=(listOf(value)+readHealth(identity).filter{it.modelId!=value.modelId&&permitsModel(it.modelId)}).take(8)
        writeHealth(identity,rows)
    }
    private fun writeHealth(identity:ProviderEvidenceIdentity,rows:List<AiProviderHealthObservation>){
        if(rows.isEmpty()){check(prefs.edit().remove("health_"+identity.provider.id).commit());return}
        val encoded=identity.addIdentity(JSONObject().put("rows",JSONArray(rows.map(::encodeProviderHealth)))).toString()
        require(encoded.length<=20000)
        check(prefs.edit().putString("health_"+identity.provider.id,encoded).commit())
    }
}
