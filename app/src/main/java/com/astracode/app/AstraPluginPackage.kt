package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

private val pluginIdPattern=Regex("[a-z][a-z0-9_]{0,14}")
internal data class PluginVersion(val major:Int,val minor:Int,val patch:Int):Comparable<PluginVersion> {
    init{require(listOf(major,minor,patch).all { it in 0..9999 })}
    override fun compareTo(other:PluginVersion)=compareValuesBy(this,other,PluginVersion::major,PluginVersion::minor,PluginVersion::patch)
    override fun toString()="$major.$minor.$patch"
    companion object {
        fun parse(raw:String):PluginVersion {
            require(raw.matches(Regex("(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,3})\\.(0|[1-9][0-9]{0,3})"))) { "Use stable numeric major.minor.patch." }
            val p=raw.split('.').map(String::toInt)
            return PluginVersion(p[0],p[1],p[2])
        }
    }
}
internal fun pluginVersionMatches(version:PluginVersion,constraint:String):Boolean {
    val base=PluginVersion.parse(constraint.removePrefix("^"))
    if(!constraint.startsWith('^'))return version==base
    if(version<base)return false
    return when {
        base.major>0 -> version.major==base.major
        base.minor>0 -> version.major==0 && version.minor==base.minor
        else -> version==base
    }
}

internal data class AstraPluginPackage(
    val id:String,val version:PluginVersion,val description:String,val dependencies:Map<String,String>,
    val tools:List<CustomToolDefinition>
) {
    fun validate() {
        require(id.matches(pluginIdPattern) && description.length in 1..180 && description.none{it.isISOControl()} &&
            cleaned(description)==description && dependencies.size<=8 && dependencies.keys.all { it.matches(pluginIdPattern) && it!=id } &&
            tools.size in 1..8 && tools.map { it.id }.distinct().size==tools.size)
        dependencies.values.forEach { PluginVersion.parse(it.removePrefix("^")) }
        tools.forEach { tool ->
            require(!tool.enabled) { "Plugin manifests cannot enable tools automatically." }
            tool.validate()
            tool.copy(id=id+"_"+tool.id).validate()
        }
    }
    fun toolDefinitions(enabled:Boolean):List<CustomToolDefinition> {
        validate()
        return tools.map { it.copy(id=id+"_"+it.id,enabled=enabled) }
    }
    fun encode():String {
        validate()
        return JSONObject().put("format",if(tools.any{it.operation==ChatTool.SANDBOX})"astra-plugin-2" else "astra-plugin-1").put("id",id).put("version",version.toString())
            .put("description",description).put("dependencies",JSONObject(dependencies.toSortedMap()))
            .put("tools",JSONArray().apply { tools.forEach { put(JSONObject(it.encode())) } }).toString(2)
    }
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun decode(raw:String):AstraPluginPackage {
            require(raw.length<=20000 && cleaned(raw)==raw) { "Use a bounded plugin JSON without secrets." }
            val strict=ContractJson(raw).parse() as? Map<String,Any?> ?: error("Plugin must be a JSON object.")
            require(strict.keys==setOf("format","id","version","description","dependencies","tools") && strict["format"] in setOf("astra-plugin-1","astra-plugin-2")) {
                "Unsupported plugin SDK format or executable package."
            }
            val deps=strict["dependencies"] as? Map<String,Any?> ?: error("Dependencies must be an object.")
            val dependencies=deps.mapValues { it.value as? String ?: error("Dependency version must be text.") }
            val items=strict["tools"] as? List<*> ?: error("Tools must be an array.")
            require(items.size in 1..8)
            fun string(value:Any?)=value as? String ?: error("Expected plugin text field.")
            val manifest=AstraPluginPackage(string(strict["id"]),PluginVersion.parse(string(strict["version"])),string(strict["description"]),
                dependencies,items.map { item ->
                    val tool=item as? Map<String,Any?> ?: error("Tool must be an object.")
                    require(tool.keys==setOf("id","description","operation","inputTemplate","replacementTemplate","enabled","fields"))
                    require(tool["enabled"]==false) { "Imported tools must be explicitly disabled." }
                    val fields=tool["fields"] as? List<*> ?: error("Fields must be an array.")
                    require(fields.size<=8)
                    CustomToolDefinition(string(tool["id"]),string(tool["description"]),fields.map { rawField ->
                        val field=rawField as? Map<String,Any?> ?: error("Field must be an object.")
                        require(field.keys==setOf("name","type"))
                        CustomParameter(string(field["name"]),CustomParameterType.valueOf(string(field["type"])))
                    },ChatTool.valueOf(string(tool["operation"])),string(tool["inputTemplate"]),string(tool["replacementTemplate"]),false)
                })
            if(strict["format"]=="astra-plugin-1")require(manifest.tools.none{it.operation==ChatTool.SANDBOX}){"Sandbox computation requires plugin SDK format 2."}
            manifest.validate()
            return manifest
        }
    }
}
internal data class InstalledAstraPlugin(val manifest:AstraPluginPackage,val enabled:Boolean=false) {
    fun encode()=JSONObject().put("manifest",manifest.encode()).put("enabled",enabled).toString()
    companion object{fun decode(raw:String)=JSONObject(raw).let { InstalledAstraPlugin(AstraPluginPackage.decode(it.getString("manifest")),it.getBoolean("enabled")) }}
}

internal fun validatePluginGraph(plugins:Map<String,InstalledAstraPlugin>,directIds:Set<String>) {
    require(plugins.size<=12)
    val owners=directIds.toMutableSet()
    var toolCount=0
    plugins.forEach { (id,plugin)->
        plugin.manifest.validate();require(id==plugin.manifest.id)
        plugin.manifest.toolDefinitions(plugin.enabled).forEach { tool ->
            require(owners.add(tool.id)) { "Namespaced plugin tool conflicts with an existing custom tool." }
            require(++toolCount<=60) { "Plugin tool limit exceeded." }
        }
        plugin.manifest.dependencies.forEach { (dependency,constraint)->
            val actual=plugins[dependency] ?: error("Missing dependency: $dependency $constraint")
            require(pluginVersionMatches(actual.manifest.version,constraint)) { "Incompatible dependency: $dependency needs $constraint" }
            require(!plugin.enabled || actual.enabled) { "Disable dependents first, or enable required dependency $dependency." }
        }
    }
    val visiting=hashSetOf<String>();val visited=hashSetOf<String>()
    fun visit(id:String) {
        if(id in visited)return
        require(visiting.add(id)) { "Cyclic plugin dependency." }
        plugins.getValue(id).manifest.dependencies.keys.forEach(::visit)
        visiting.remove(id);visited.add(id)
    }
    plugins.keys.forEach(::visit)
}
internal fun installPluginCandidate(old:Map<String,InstalledAstraPlugin>,manifest:AstraPluginPackage,directIds:Set<String>):Map<String,InstalledAstraPlugin> {
    manifest.validate()
    old[manifest.id]?.let { require(manifest.version>it.manifest.version) { "Update needs a newer stable version. No implicit downgrade." } }
    return (old+(manifest.id to InstalledAstraPlugin(manifest,false))).also { validatePluginGraph(it,directIds) }
}
