package com.astracode.app

import android.content.Context
import org.json.JSONArray

internal data class ProjectArchitecture(val recordedAt: Long, val facts: List<String>) {
    init {
        require(recordedAt > 0 && facts.size <= 12)
        require(facts.all { it.isNotBlank() && it.length <= 220 && it.none(Char::isISOControl) && cleaned(it) == it })
    }

    fun record(): Map<String,String> = mapOf("schema" to "1","at" to recordedAt.toString(),
        "facts" to JSONArray(facts).toString())

    companion object {
        fun restore(saved: Map<String,String>): ProjectArchitecture? {
            if (saved.isEmpty()) return null
            require(saved["schema"] == "1")
            val facts = JSONArray(saved.getValue("facts"))
            require(facts.length() <= 12)
            return ProjectArchitecture(saved.getValue("at").toLong(),List(facts.length(),facts::getString))
        }
    }
}

private const val ArchitectureSlot = "workspace-architecture"
internal class ProjectArchitectureMemory(context: Context, workspace: String) {
    private val records = ProjectRecords(context,workspace)
    fun read() = ProjectArchitecture.restore(records.read(ArchitectureSlot))
    fun save(snapshot: ProjectArchitecture) = records.save(ArchitectureSlot,snapshot.record())
    fun remove() = records.save(ArchitectureSlot,emptyMap())
}

internal fun indexProjectArchitecture(paths: Iterable<String>, at: Long, gradle: Map<String,String> = emptyMap()): ProjectArchitecture {
    val known = linkedSetOf<String>()
    val segment = Regex("[A-Za-z0-9_.-]{1,50}")
    for (path in paths) {
        val parts = path.split('/')
        if (path.length !in 1..175 || parts.size > 12 || cleaned(path) != path ||
            parts.any { !segment.matches(it) || it.startsWith('.') || it in setOf("build","node_modules","target","vendor") } ||
            isSigningMaterial(path)) continue
        known += path
        if (known.size >= 2_000) break
    }
    val sourceTypes = linkedMapOf("kt" to "Kotlin","java" to "Java","ts" to "TypeScript","tsx" to "TSX",
        "js" to "JavaScript","py" to "Python","rs" to "Rust","go" to "Go","xml" to "XML","html" to "HTML",
        "cpp" to "C++","c" to "C")
    val counts = known.groupingBy { it.substringAfterLast('.',"") }.eachCount()
    val sources = sourceTypes.mapNotNull { (suffix,label) -> counts[suffix]?.let { "$label $it" } }
    val builds = known.mapNotNull { path ->
        if (path.substringAfterLast('/') !in setOf("build.gradle","build.gradle.kts","pom.xml","package.json","pyproject.toml","Cargo.toml","go.mod")) null
        else path.substringBeforeLast('/',"(root)")
    }.distinct().sorted()
    val android = known.filter { it.endsWith("/AndroidManifest.xml") }.size
    val tests = known.count { path -> path.split('/').any { it in setOf("test","tests","androidTest","__tests__") } }
    val supported = known.filter { it.substringAfterLast('/') in setOf("build.gradle","build.gradle.kts") }
    val scanned = supported.filter { it in gradle }.take(20).mapNotNull { path ->
        val source = gradle.getValue(path)
        if (source.length > 65_536) null
        else runCatching { gradleLiteralUses(path,source) }.getOrNull()
    }
    val uses = scanned.flatten().map { it.artifact + ":" + it.version }.distinct().sorted()
    val safeCoordinates = uses.filter { it.length <= 100 && '+' !in it && cleaned(it) == it }
    val facts = buildList {
        add("Eligible project files: ${known.size}.")
        if (sources.isNotEmpty()) add("File types: " + sources.take(12).joinToString(", ") + ".")
        if (builds.isNotEmpty()) {
            val named = builds.filter { it.length <= 52 }.take(3)
            if (named.isNotEmpty()) add("Directories with recognized build files: " + named.joinToString(", ") + ".")
            if (builds.size > named.size) add("Additional build directories: ${builds.size - named.size}.")
        }
        if (android > 0) add("Android manifests: $android.")
        if (tests > 0) add("Files in conventional test directories: $tests.")
        if (scanned.isNotEmpty()) {
            add("Literal Gradle dependency scan: ${scanned.size} of ${supported.size} scripts; ${uses.size} distinct coordinates. Catalogs and transitive resolution excluded.")
            safeCoordinates.take(5).forEach { add("Observed direct Gradle dependency: $it") }
        }
    }
    return ProjectArchitecture(at,facts)
}

private val architectureRequest = Regex(
    """\b(project|architecture|build|gradle|test[s]?|kotlin|android|file[s]?|code|source|module[s]?|dependenc(?:y|ies)|setup)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun projectArchitectureContext(snapshot: ProjectArchitecture?, question: String): String =
    if (snapshot == null || !architectureRequest.containsMatchIn(question.take(5000))) "" else
        snapshot.facts.joinToString("\n",prefix = "Recorded workspace architecture metadata (reference only; recheck live files):\n",postfix = "\n") { "• $it" }
