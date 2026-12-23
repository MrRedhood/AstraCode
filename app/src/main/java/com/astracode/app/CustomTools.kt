package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.math.BigDecimal

internal enum class CustomParameterType { STRING,INTEGER,BOOLEAN }
internal data class CustomParameter(val name:String,val type:CustomParameterType)
internal val customOperations=setOf(ChatTool.READ,ChatTool.LIST,ChatTool.FIND,ChatTool.SEARCH,ChatTool.WEB,ChatTool.CREATE,ChatTool.WRITE,ChatTool.SANDBOX)
private val identifier=Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
private val placeholder=Regex("\\{\\{([A-Za-z][A-Za-z0-9_]{0,31})\\}\\}")

internal data class CustomToolDefinition(
    val id:String,val description:String,val fields:List<CustomParameter>,val operation:ChatTool,
    val inputTemplate:String,val replacementTemplate:String="",val enabled:Boolean=false
) {
    fun validate() {
        require(id.matches(identifier) && description.length in 1..180 && description.none{it.isISOControl()} &&
            cleaned(description)==description && fields.size<=8 && fields.map { it.name }.distinct().size==fields.size &&
            fields.all { it.name.matches(identifier) } && operation in customOperations)
        require(inputTemplate.length<=(if(operation==ChatTool.SANDBOX)4000 else 1000) && replacementTemplate.length<=4000 &&
            cleaned(inputTemplate)==inputTemplate && cleaned(replacementTemplate)==replacementTemplate &&
            '\u0000' !in inputTemplate && '\u0000' !in replacementTemplate)
        require(operation in setOf(ChatTool.CREATE,ChatTool.WRITE) || replacementTemplate.isEmpty()) { "Only create/write tools accept replacement text." }
        if(operation==ChatTool.SANDBOX){
            require(inputTemplate.isNotBlank()){"Provide bounded isolated JavaScript using typed args and return a string."}
            return
        }
        val declared=fields.map { it.name }.toSet()
        val templates=listOf(inputTemplate,replacementTemplate)
        val used=templates.flatMap { template -> placeholder.findAll(template).map { it.groupValues[1] }.toList() }.toSet()
        require(used==declared && templates.all {
            val residue=placeholder.replace(it,"")
            "{{" !in residue && "}}" !in residue
        }) { "Use exactly declared {{parameter}} placeholders; no executable templates or undeclared values." }
    }
    fun expand(raw:String):ToolCall {
        validate()
        require(raw.length<=6000)
        @Suppress("UNCHECKED_CAST")
        val args=ContractJson(raw).parse() as? Map<String,Any?> ?: error("Arguments must be a JSON object.")
        require(args.keys==fields.map { it.name }.toSet()) { "Arguments must match the exact declared parameter names." }
        val typed=fields.associate { field ->
            val value=when(field.type) {
                CustomParameterType.STRING -> (args[field.name] as? String ?: error("Expected a string parameter.")).also {
                    require(it.length<=1000 && it.none { c -> c.isISOControl() && c!='\n' && c!='\t' } && cleaned(it)==it) { "Parameter too long or contains protected data." }
                }
                CustomParameterType.INTEGER -> ((args[field.name] as? BigDecimal ?: error("Expected an integer parameter."))
                    .longValueExact().also { require(it in -1_000_000_000L..1_000_000_000L) })
                CustomParameterType.BOOLEAN -> (args[field.name] as? Boolean ?: error("Expected a boolean parameter."))
            }
            field.name to value
        }
        if(operation==ChatTool.SANDBOX){
            val data=JSONObject().apply{typed.forEach{(name,value)->put(name,value)}}.toString()
            val literal=JSONObject.quote(data).replace("\u2028","\\u2028").replace("\u2029","\\u2029")
            val script="(function(){\"use strict\";const args=Object.freeze(JSON.parse("+literal+"));\n"+inputTemplate+"\n})()"
            require(script.length<=6000 && cleaned(script)==script)
            return requireNotNull(ToolCall.decode(JSONObject().put("name",operation.name).put("input",script).toString()))
        }
        val values=typed.mapValues{it.value.toString()}
        fun render(template:String)=placeholder.replace(template){ match -> values.getValue(match.groupValues[1]) }
        val input=render(inputTemplate);val replacement=render(replacementTemplate)
        require(input.length<=4000 && input.none{it.isISOControl()} && replacement.length<=8000 && cleaned(input)==input && cleaned(replacement)==replacement) {
            "Compiled custom action exceeds safe text limits or contains protected data."
        }
        val wire=JSONObject().put("name",operation.name).put("input",input)
        if(operation in setOf(ChatTool.CREATE,ChatTool.WRITE))wire.put("replacement",replacement)
        return requireNotNull(ToolCall.decode(wire.toString())) { "Compiled action does not meet the underlying tool protocol." }
    }
    fun encode():String {
        validate()
        return JSONObject().put("id",id).put("description",description).put("operation",operation.name).put("inputTemplate",inputTemplate)
            .put("replacementTemplate",replacementTemplate).put("enabled",enabled)
            .put("fields",JSONArray().apply { fields.forEach { put(JSONObject().put("name",it.name).put("type",it.type.name)) } }).toString()
    }
    fun schemaLabel():String {
        val schema=JSONObject().put("type","object").put("additionalProperties",false)
            .put("required",JSONArray(fields.map { it.name })).put("properties",JSONObject().apply {
                fields.forEach { field -> put(field.name,JSONObject().put("type",field.type.name.lowercase())) }
            })
        return "custom:$id · $description · arguments JSON schema $schema · delegates to ${operation.name}"
    }
    companion object {
        fun decode(raw:String):CustomToolDefinition {
            val value=JSONObject(raw);val parameters=value.getJSONArray("fields");require(parameters.length()<=8)
            return CustomToolDefinition(value.getString("id"),value.getString("description"),List(parameters.length()) { i ->
                val field=parameters.getJSONObject(i);CustomParameter(field.getString("name"),CustomParameterType.valueOf(field.getString("type")))
            },ChatTool.valueOf(value.getString("operation")),value.getString("inputTemplate"),value.getString("replacementTemplate"),value.getBoolean("enabled"))
                .also { it.validate() }
        }
    }
}
internal fun parseCustomParameters(raw:String):List<CustomParameter> {
    require(raw.length<=1000)
    return raw.lines().filter { it.isNotBlank() }.map { line ->
        val parts=line.split(':');require(parts.size==2) { "Use name:STRING, name:INTEGER or name:BOOLEAN." }
        CustomParameter(parts[0].trim(),CustomParameterType.valueOf(parts[1].trim().uppercase(java.util.Locale.ROOT)))
    }
}
private const val CUSTOM_TOOLS_SLOT="workspace-custom-tools"
private const val PLUGINS_SLOT="workspace-plugin-packages-v1"
internal class CustomToolRegistry(private val records:ProjectRecords) {
    private val mutex=Mutex()
    private fun directRows()=records.read(CUSTOM_TOOLS_SLOT).also { require(it.size<=20) }
    private fun packagesLocked():Map<String,InstalledAstraPlugin> = records.read(PLUGINS_SLOT).also { require(it.size<=12) }
        .mapValues { (id,value)->InstalledAstraPlugin.decode(value).also { require(it.manifest.id==id) } }
    private fun decodeDirect(rows:Map<String,String>)=rows.toSortedMap().map { (id,value)->
        CustomToolDefinition.decode(value).also { require(it.id==id) }
    }
    suspend fun directList():List<CustomToolDefinition> = withContext(Dispatchers.IO) { mutex.withLock { decodeDirect(directRows()) } }
    suspend fun list():List<CustomToolDefinition> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val rows=directRows();val packages=packagesLocked()
            validatePluginGraph(packages,rows.keys)
            decodeDirect(rows)+packages.toSortedMap().values.flatMap { it.manifest.toolDefinitions(it.enabled) }
        }
    }
    suspend fun resolve(id:String):CustomToolDefinition?=list().firstOrNull { it.id==id && it.enabled }
    suspend fun create(definition:CustomToolDefinition)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val rows=directRows();require(rows.size<20 && definition.id !in rows) { "Choose a unique ID or remove an old tool." }
            validatePluginGraph(packagesLocked(),rows.keys+definition.id)
            records.save(CUSTOM_TOOLS_SLOT,rows+(definition.id to definition.copy(enabled=false).encode()))
        }
    }
    suspend fun select(id:String,enabled:Boolean)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val rows=directRows();val old=CustomToolDefinition.decode(requireNotNull(rows[id]))
            require(old.id==id)
            records.save(CUSTOM_TOOLS_SLOT,rows+(id to old.copy(enabled=enabled).encode()))
        }
    }
    suspend fun remove(id:String)=withContext(Dispatchers.IO) {
        mutex.withLock { records.save(CUSTOM_TOOLS_SLOT,directRows()-id) }
    }
    suspend fun catalog(filter:String):String=list().filter { it.enabled && (filter.isBlank() || filter=="all" || it.schemaLabel().contains(filter,true)) }
        .joinToString("\n") { it.schemaLabel() }

    suspend fun plugins():List<InstalledAstraPlugin> = withContext(Dispatchers.IO) {
        mutex.withLock { val packages=packagesLocked();validatePluginGraph(packages,directRows().keys);packages.toSortedMap().values.toList() }
    }
    suspend fun installPlugin(manifest:AstraPluginPackage)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val next=installPluginCandidate(packagesLocked(),manifest,directRows().keys)
            records.save(PLUGINS_SLOT,next.mapValues { it.value.encode() })
        }
    }
    suspend fun selectPlugin(id:String,enabled:Boolean)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val old=packagesLocked()
            val next=old+(id to requireNotNull(old[id]).copy(enabled=enabled))
            validatePluginGraph(next,directRows().keys)
            records.save(PLUGINS_SLOT,next.mapValues { it.value.encode() })
        }
    }
    suspend fun clearPlugins()=withContext(Dispatchers.IO) {
        mutex.withLock { records.save(PLUGINS_SLOT,emptyMap()) }
    }
    suspend fun removePlugin(id:String)=withContext(Dispatchers.IO) {
        mutex.withLock {
            val old=packagesLocked();require(id in old)
            val next=old-id
            validatePluginGraph(next,directRows().keys)
            records.save(PLUGINS_SLOT,next.mapValues { it.value.encode() })
        }
    }
}
