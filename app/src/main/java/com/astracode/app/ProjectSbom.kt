package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal data class ProjectSbom(val json: String,val count: Int,val inspectedScripts: Int,val skippedScripts: Int)

/**
 * A declared Gradle inventory, deliberately incomplete. This does not resolve
 * dependencies, execute project scripts or claim packaged/transitive components.
 * CycloneDX 1.7 reference: https://cyclonedx.org/docs/1.7/json/
 */
internal fun declaredGradleSbom(files: Map<String,String>): ProjectSbom {
    val scripts = files.filterKeys { it.substringAfterLast('/') in setOf("build.gradle","build.gradle.kts") }
        .toSortedMap()
    val parsed = scripts.entries.take(80).mapNotNull { (path,source) ->
        if (source.length > 65_536 || !isAiWorkspaceTextFile(path) || cleaned(path) != path) null
        else runCatching { gradleLiteralUses(path,source) }.getOrNull()
    }
    val token = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
    val entries = parsed.flatten().filter { use ->
        val group = use.artifact.substringBefore(':')
        val artifact = use.artifact.substringAfter(':')
        token.matches(group) && token.matches(artifact) && token.matches(use.version) &&
            !use.version.startsWith("latest.",ignoreCase=true) && !use.version.endsWith("-SNAPSHOT",ignoreCase=true) &&
            cleaned(use.artifact + ":" + use.version) == use.artifact + ":" + use.version
    }.distinctBy { it.artifact to it.version }.sortedWith(compareBy<GradleLiteralUse> { it.artifact }.thenBy { it.version })
    val components = JSONArray()
    entries.take(400).forEach { item ->
        val group = item.artifact.substringBefore(':')
        val name = item.artifact.substringAfter(':')
        val purl = "pkg:maven/$group/$name@" + item.version
        components.put(JSONObject().put("type","library").put("group",group).put("name",name)
            .put("version",item.version).put("purl",purl).put("bom-ref",purl))
    }
    val properties = JSONArray()
    fun property(key: String, value: String) { properties.put(JSONObject().put("name","astracode:$key").put("value",value)) }
    property("scope","Declared fixed literal direct Gradle dependencies only; catalogs, computed versions, resolved/transitive artifacts, plugins and packaged components not verified.")
    property("scripts-inspected",parsed.size.toString())
    property("scripts-skipped",(scripts.size-parsed.size).toString())
    property("matching-coordinates",entries.size.toString())
    property("exported-coordinates",components.length().toString())
    val doc = JSONObject().put("bomFormat","CycloneDX").put("specVersion","1.7").put("version",1)
        .put("metadata",JSONObject().put("properties",properties)).put("components",components)
        .put("compositions",JSONArray().put(JSONObject().put("aggregate","incomplete")))
    return ProjectSbom(doc.toString(2),components.length(),parsed.size,scripts.size-parsed.size)
}
