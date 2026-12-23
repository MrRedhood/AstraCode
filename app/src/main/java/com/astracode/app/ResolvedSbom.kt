package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal const val SBOM_BEGIN="ASTRA_RESOLVED_SBOM_BEGIN"
internal const val SBOM_END="ASTRA_RESOLVED_SBOM_END"
internal data class ResolvedComponent(val ref:String,val group:String?,val name:String,val version:String?,val projectModule:Boolean=false)
internal data class GradleResolvedInventory(val components:List<ResolvedComponent>,val edges:Map<String,Set<String>>,val rootRef:String,val constraints:Int)

internal fun resolvedSbomCommand(module:String,configuration:String,wrapper:Boolean):String {
    require(module.matches(Regex("[A-Za-z0-9_-]{1,60}")) && configuration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}")))
    val gradle=if(wrapper)"sh gradlew" else "gradle"
    return "printf '\\n$SBOM_BEGIN\\n'; $gradle --offline --console=plain --no-daemon --max-workers=2 :$module:dependencies --configuration $configuration; astra_sbom_exit=\$?; printf '\\n$SBOM_END\\n'; exit \"\$astra_sbom_exit\""
}
private val coordinateName=Regex("[A-Za-z0-9_.-]{1,160}")
private val coordinateVersion=Regex("[A-Za-z0-9_.+~-]{1,160}")
private fun resolvedCoordinate(raw:String):ResolvedComponent {
    if(raw.startsWith("project ")) {
        val path=raw.removePrefix("project ")
        require(path.matches(Regex("(?::[A-Za-z0-9_-]{1,60}){1,10}"))) { "Unsupported project dependency." }
        return ResolvedComponent("gradle-project:$path",null,path,null,true)
    }
    val parts=raw.split(" -> ")
    require(parts.size in 1..2)
    val coordinate=if(parts.size==1)parts.first().split(':') else {
        val selected=parts[1].split(':')
        if(selected.size==3)selected else {
            val requested=parts.first().split(':')
            require(selected.size==1 && requested.size>=2)
            listOf(requested[0],requested[1],selected[0])
        }
    }
    require(coordinate.size==3 && coordinate[0].matches(coordinateName) && coordinate[1].matches(coordinateName) &&
        coordinate[2].matches(coordinateVersion) && coordinate[2]!="+" && !coordinate[2].endsWith(".+")) {
        "Unsupported or unresolved selected dependency coordinate."
    }
    val (group,name,version)=coordinate
    return ResolvedComponent("maven:$group:$name:$version",group,name,version)
}

/** Observed Gradle dependency report for one configuration, never a claim about every runtime artifact. */
internal fun parseResolvedGradleInventory(output:String,module:String,configuration:String):GradleResolvedInventory {
    require(output.length<=524288 && module.matches(Regex("[A-Za-z0-9_-]{1,60}")) &&
        configuration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}")))
    val lines=output.lineSequence().map { it.trimEnd() }.toList()
    require(lines.count { it==SBOM_BEGIN }==1 && lines.count { it==SBOM_END }==1) { "Incomplete dependency report." }
    val start=lines.indexOf(SBOM_BEGIN);val end=lines.indexOf(SBOM_END)
    require(start<end)
    val report=lines.subList(start+1,end)
    require(report.any { it.startsWith("BUILD SUCCESSFUL") })
    val headers=report.indices.filter { report[it]==configuration || report[it].startsWith("$configuration - ") }
    require(headers.size==1) { "Could not uniquely identify selected configuration." }
    val root="gradle-root:$module:$configuration"
    val components=linkedMapOf<String,ResolvedComponent>()
    val edges=linkedMapOf<String,MutableSet<String>>(root to linkedSetOf())
    val parents=mutableListOf(root)
    var constraints=0
    var edgeCount=0
    var finished=false
    var seenEmpty=false
    var sawTree=false
    val row=Regex("""^((?:\|    |     )*)(?:\+--- |\\--- )(.+)$""")
    for(line in report.drop(headers.single()+1)) {
        if(line.isBlank()) {
            if(sawTree || seenEmpty)finished=true
            continue
        }
        if(finished) {
            require(!line.contains("+--- ") && !line.contains("\\\\--- ")) { "Unexpected additional dependency tree." }
            continue
        }
        if(line=="No dependencies") { require(!sawTree);seenEmpty=true;continue }
        val match=row.matchEntire(line) ?: error("Unrecognized line in the selected dependency report.")
        require(!seenEmpty && !line.endsWith(" FAILED") && !line.endsWith(" (n)")) { "Selected configuration contains unresolved dependencies." }
        sawTree=true
        val level=match.groupValues[1].length/5
        require(level<40 && level<parents.size) { "Incomplete dependency hierarchy." }
        while(parents.size>level+1)parents.removeAt(parents.lastIndex)
        var raw=match.groupValues[2]
        if(raw.endsWith(" (c)")) { constraints++;require(constraints<=20000);continue }
        val repeated=raw.endsWith(" (*)")
        if(repeated)raw=raw.removeSuffix(" (*)")
        val component=resolvedCoordinate(raw)
        require(!repeated || component.ref in components) { "Repeated subtree has no prior resolved entry." }
        components[component.ref]=component
        require(components.size<=5000)
        if(edges.getOrPut(parents.last()){linkedSetOf()}.add(component.ref))edgeCount++
        edges.getOrPut(component.ref){linkedSetOf()}
        require(edgeCount<=30000)
        if(!repeated)parents.add(component.ref)
    }
    require(sawTree || seenEmpty) { "No dependency rows were found." }
    return GradleResolvedInventory(components.values.toList(),edges.mapValues { it.value.toSet() },root,constraints)
}
internal fun GradleResolvedInventory.cycloneDx(module:String,configuration:String,sourceHash:String):String {
    require(sourceHash.matches(Regex("[a-f0-9]{64}")))
    fun component(item:ResolvedComponent)=JSONObject().put("type","library").put("bom-ref",item.ref).put("name",item.name)
        .apply {
            if(item.group!=null && item.version!=null) {
                put("group",item.group);put("version",item.version)
                put("purl","pkg:maven/${item.group}/${item.name}@${item.version.replace("+","%2B")}")
            }
        }
    val root=JSONObject().put("type","application").put("name",module).put("bom-ref",rootRef)
    fun property(name:String,value:String)=JSONObject().put("name",name).put("value",value)
    return JSONObject().put("bomFormat","CycloneDX").put("specVersion","1.7").put("version",1)
        .put("metadata",JSONObject().put("component",root).put("properties",JSONArray(listOf(
            property("astra:configuration",configuration),property("astra:source-sha256",sourceHash),
            property("astra:scope","Observed Gradle report for one configuration; not installed-artifact proof."),
            property("astra:constraints-skipped",constraints.toString())))))
        .put("components",JSONArray(components.map(::component)))
        .put("dependencies",JSONArray(edges.entries.map { (ref,dependencies) ->
            JSONObject().put("ref",ref).put("dependsOn",JSONArray(dependencies.sorted()))
        })).put("compositions",JSONArray(listOf(JSONObject().put("aggregate","incomplete")))).toString(2)
}
