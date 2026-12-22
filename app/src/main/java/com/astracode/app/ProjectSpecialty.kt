package com.astracode.app

import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal enum class ProjectSpecialty(val label: String, val approvedWorkerRole: Regex) {
    Tests("Test specialist", Regex("test|qa|verif", RegexOption.IGNORE_CASE)),
    Build("Build specialist", Regex("build|gradle|dependenc|release", RegexOption.IGNORE_CASE)),
    Ui("UI specialist", Regex("designer|front[- ]?end|compose|\\bui\\b", RegexOption.IGNORE_CASE)),
    Docs("Documentation specialist", Regex("doc|technical writ", RegexOption.IGNORE_CASE)),
    General("Developer", Regex("develop|implement|coder", RegexOption.IGNORE_CASE)),
}

internal class SpecialistRouting(val specialty: ProjectSpecialty) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SpecialistRouting>
}

internal fun assignmentSpecialty(paths: List<String>): ProjectSpecialty {
    val result = paths.map { original ->
        val path = "/" + original.lowercase(Locale.ROOT)
        val last = path.substringAfterLast('/')
        when {
            Regex("/(?:test|tests|androidtest|__tests__)/").containsMatchIn(path) ||
                Regex("(?:tests?|spec)\\.(?:kt|java|js|tsx?|py|rs|go)$").containsMatchIn(last) ->
                ProjectSpecialty.Tests
            last.endsWith(".gradle") || last.endsWith(".gradle.kts") || last == "androidmanifest.xml" ||
                last in setOf("libs.versions.toml", "gradle.properties", "package.json", "cargo.toml") -> ProjectSpecialty.Build
            "/docs/" in path || last.endsWith(".md") || last.endsWith(".rst") -> ProjectSpecialty.Docs
            Regex("/(?:ui|screens|compose|layout)/").containsMatchIn(path) ||
                Regex("(?:screen|activity|fragment)\\.(?:kt|java)$").containsMatchIn(last) -> ProjectSpecialty.Ui
            else -> ProjectSpecialty.General
        }
    }.distinct()
    return result.singleOrNull() ?: ProjectSpecialty.General
}
