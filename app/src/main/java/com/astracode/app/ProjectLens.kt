package com.astracode.app

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import kotlin.math.pow

internal data class Landmark(val path:String,val line:Int,val name:String,val kind:String)
internal class ProjectLens(private val files: Map<String,String>) {
    private val decl = Regex("""\b(class|object|interface|enum|struct|type|fun|function|def|const|let|val|var|record)\s+([A-Za-z_]\w*)|(?:@(?:GET|POST|PUT|DELETE|PATCH)|\b(?:app|router)\.(?:get|post|put|delete|patch))\s*\(\s*["']([^"']+)|(?i:\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?)(\w+)|\b(?:void|String|int|boolean|double)\s+(\w+)\s*\(""")
    val nodes = buildList {
        for ((path,text) in files) {
            add(Landmark(path,1,path.substringAfterLast('/').substringBeforeLast('.'),"file"))
            text.lineSequence().forEachIndexed { i,line ->
                if (!line.trimStart().startsWith("//")) decl.findAll(line).forEach { hit ->
                    if (size < 30000) {
                        val g = hit.groupValues
                        add(Landmark(path,i+1,g.drop(2).first { it.isNotEmpty() }, when {
                            g[3].isNotEmpty() -> "API"
                            g[4].isNotEmpty() -> "table"
                            else -> g[1].ifEmpty { "method" }
                        }))
                    }
                }
            }
        }
    }
    private val owners = nodes.groupBy { it.name }.mapValues { (_,v) -> v.map { it.path }.distinct() }
        .filterValues { it.size <= 6 }
    private val tokens = Regex("""[A-Za-z_]\w{2,}|/[\w/-]+""")
    val links by lazy {
        files.mapValues { (path,body) ->
            val found = linkedSetOf<String>()
            for (m in tokens.findAll(body)) {
                owners[m.value]?.let { found.addAll(it) }
                if (found.size >= 200) break
            }
            found - path
        }
    }
    private val incoming by lazy {
        val result = mutableMapOf<String,MutableSet<String>>()
        links.forEach { (path,deps) -> deps.forEach { result.getOrPut(it) { linkedSetOf() }.add(path) } }
        result
    }
    fun matches(query:String) = nodes.filter {
        query.isBlank() || it.name.contains(query,true) || it.path.contains(query,true) || it.kind.equals(query,true)
    }
    fun occurrences(name: String) = findSymbolOccurrences(files, name, nodes)
    val qualifiedJvm by lazy { JvmProjectIndex(files) }
    fun qualifiedReferences(symbol:JvmProjectSymbol)=qualifiedJvm.references(symbol,files)

    fun affected(paths:Set<String>):Map<String,Int> {
        val dist = paths.associateWith { 0 }.toMutableMap()
        val queue = ArrayDeque(paths)
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            for (path in incoming[next].orEmpty()) if (path !in dist) {
                dist[path] = dist.getValue(next)+1
                queue.add(path)
            }
        }
        return dist
    }
    fun impact(paths:Set<String>):String {
        val hits = affected(paths)
        val tests = hits.keys.filter { it.contains("test",true) || it.contains("spec",true) }
        return "Estimated impact · " + hits.size + " files\nTests · " + tests.take(20).joinToString().ifEmpty { "none linked" } +
            "\n" + hits.entries.take(70).joinToString("\n") { (path,n) ->
                (if (n == 0) "Target" else if (n == 1) "Direct" else "Indirect +$n") + " · $path"
            }
    }
    fun context(goal:String):String {
        val terms = tokens.findAll(goal.lowercase()).map { it.value }.filter { it.length > 3 }.take(45).toSet()
        val paths = nodes.asSequence().filter { node -> terms.any { node.name.contains(it,true) } }.map { it.path }.distinct().take(8)
        return paths.joinToString("\n") { path ->
            "$path uses " + links[path].orEmpty().take(8).joinToString() + " · referenced by " + incoming[path].orEmpty().take(8).joinToString()
        }.take(2200)
    }
    fun violations(rules:String):Set<String> = buildSet {
        val pairs = rules.lines().filter(String::isNotBlank).map { line ->
            val parts = line.split("->").map(String::trim)
            require(parts.size == 2 && parts.none(String::isEmpty)) { "Use one forbidden path pair per line, such as domain/ -> ui/" }
            parts[0] to parts[1]
        }
        for ((path,text) in files) {
            for ((layer,banned) in pairs) if (path.contains(layer,true)) {
                links[path].orEmpty().filter { it.contains(banned,true) }.forEach { add("$path references $it") }
                val pkg = banned.trim('/').replace('/','.')
                text.lineSequence().filter { it.trimStart().startsWith("import ") && it.contains(pkg,true) }.forEach {
                    add("$path · " + it.trim().take(150))
                }
            }
            if (path.endsWith(".kt") && path.substringAfterLast('/').firstOrNull()?.isLowerCase() == true &&
                Regex("""(?m)^class [A-Z]""").containsMatchIn(text)) add("$path · Kotlin class file name starts lowercase")
        }
    }
}

internal const val DEFAULT_LAYERS = "domain/ -> ui/\ndomain/ -> data/\ndata/ -> ui/"

internal fun importReport(files: Map<String,String>):String = buildString {
    val paths = files.keys
    val gradle = files.filterKeys { it.endsWith(".gradle") || it.endsWith(".gradle.kts") }
    val profile = DevProfile.detect(paths)
    appendLine("Suggested profile · " + (profile?.title ?: "Custom"))
    appendLine("${files.size} readable source and configuration files")
    profile?.let { appendLine("Requires " + it.tools) }
    if (gradle.isNotEmpty()) {
        if ("gradle/wrapper/gradle-wrapper.properties" !in files) appendLine("Missing Gradle wrapper settings. Install Gradle or add a verified wrapper.")
        files["gradle/wrapper/gradle-wrapper.properties"]?.let {
            appendLine("Gradle · " + it.substringAfter("distributionUrl=","unknown").substringBefore("\n").substringAfterLast('/'))
            if ("distributionSha256Sum=" !in it) appendLine("Wrapper download has no pinned checksum")
        }
        gradle.forEach { (path,body) ->
            Regex("""\b(compileSdk(?:Version)?|targetSdk(?:Version)?|minSdk(?:Version)?)\s*=?\s*(\d+)""").findAll(body).forEach {
                val level = it.groupValues[2].toIntOrNull() ?: 0
                appendLine("$path · " + it.value + when {
                    it.value.startsWith("compile") && level != 36 -> " · check SDK $level installation"
                    it.value.startsWith("min") -> " · older devices excluded"
                    else -> ""
                })
            }
            if (Regex("""externalNativeBuild|ndkVersion|cmake""").containsMatchIn(body)) appendLine("$path · native build requires compatible NDK tools")
            if (Regex("""['"][^'"]+:\+['"]|SNAPSHOT""").containsMatchIn(body)) appendLine("$path · unpinned dependencies")
            if ("libs." in body && "gradle/libs.versions.toml" !in files) appendLine("$path · check missing version catalog")
            if ("com.google.gms.google-services" in body && paths.none { it.endsWith("google-services.json") }) appendLine("$path · check Firebase configuration")
        }
    }
    if ("package.json" in files) {
        if (paths.none { it in setOf("package-lock.json","yarn.lock","pnpm-lock.yaml") }) appendLine("No visible JavaScript lockfile")
        if (Regex("preinstall|postinstall|prepare").containsMatchIn(files.getValue("package.json"))) appendLine("Review automatic npm install scripts")
    }
    if (paths.any { it.endsWith(".py") } && paths.none { it.endsWith("requirements.txt") || it.endsWith("pyproject.toml") })
        appendLine("No visible Python dependency manifest")
    files.filterKeys { it.endsWith(".sh") || it.endsWith(".kts") || it.endsWith(".gradle") }.forEach { (path,body) ->
        if (Regex("""/usr/bin/|/bin/bash|sudo |powershell|cmd\.exe|x86_64""").containsMatchIn(body)) appendLine("$path · check host-specific commands on Android")
    }
    files.filterKeys { it.endsWith("AndroidManifest.xml") }.forEach { (path,body) ->
        Regex("""<uses-feature\b[^>]+>""").findAll(body).filter { "required=\"false\"" !in it.value }.forEach {
            appendLine("$path · required hardware " + it.value.substringAfter("android:name=\"").substringBefore('"'))
        }
        if ("screenOrientation=\"portrait\"" in body) appendLine("$path · check rotation and large screens")
        if ("supports-screens" in body) appendLine("$path · review screen-size filters")
    }
    if (paths.any { "/res/layout/" in it } && paths.none { "/layout-sw" in it || "/layout-land" in it })
        appendLine("Check default layouts on tablets and in landscape")
    append("Static checks only. Review untrusted scripts and dependencies before running.")
}.take(10000)

internal fun xmlRoot(text:String):org.w3c.dom.Element {
    require(!text.contains("<!DOCTYPE",true) && !text.contains("<!ENTITY",true))
    val factory = DocumentBuilderFactory.newInstance()
    factory.isExpandEntityReferences = false
    return factory.newDocumentBuilder().parse(InputSource(StringReader(text))).documentElement
}

internal fun contrast(one:String,two:String):Double {
    fun light(value:String):Double {
        require(value.matches(Regex("#[a-fA-F0-9]{6}")))
        val c = value.drop(1).chunked(2).map {
            val s = it.toInt(16)/255.0
            if (s <= 0.04045) s/12.92 else ((s+0.055)/1.055).pow(2.4)
        }
        return .2126*c[0]+.7152*c[1]+.0722*c[2]
    }
    val a = light(one)
    val b = light(two)
    return (maxOf(a,b)+.05)/(minOf(a,b)+.05)
}

internal fun accessibility(files:Map<String,String>):List<String> = buildList {
    files.forEach { (path,text) ->
        if (path.endsWith(".xml") && "/layout" in path) {
            val root = runCatching { xmlRoot(text) }.getOrNull()
            if (root == null) { add("$path · invalid layout XML"); return@forEach }
            val elements = root.getElementsByTagName("*")
            for (i in -1 until elements.length) {
                val el = if (i<0) root else elements.item(i) as org.w3c.dom.Element
                fun attr(key:String) = el.getAttribute("android:$key")
                val at = "$path · " + attr("id").ifEmpty { el.tagName + " #$i" }
                if ("Image" in el.tagName && attr("contentDescription").isBlank() && attr("importantForAccessibility") != "no") add("$at · missing image label")
                if (el.tagName.endsWith("Button") || attr("clickable") == "true") {
                    if (listOf("layout_width","layout_height").any { attr(it).removeSuffix("dp").toFloatOrNull()?.let { n -> n in 0f..47.99f } == true && attr(it)!="0dp" }) add("$at · check 48dp touch target")
                    if (attr("focusable")=="false") add("$at · excluded from keyboard focus")
                }
                if (runCatching { contrast(attr("textColor"),attr("background")) < 4.5 }.getOrDefault(false)) add("$at · low literal text contrast")
            }
        }
        if (path.endsWith(".kt")) text.lineSequence().forEachIndexed { i,line ->
            if (Regex("""\b(Icon|Image)\(""").containsMatchIn(line) && "null" in line) add("$path:${i+1} · verify decorative image or add a label")
        }
    }
}.take(300)
