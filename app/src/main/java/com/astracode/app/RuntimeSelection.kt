package com.astracode.app

import org.json.JSONObject

internal data class RuntimeCandidate(val profile: DevProfile,val evidence: String,val required: Set<String>)
internal fun detectRuntimeCandidates(files: Map<String,String>): List<RuntimeCandidate> {
    val paths = files.keys
    val pkg = files["package.json"]?.let { runCatching { JSONObject(it) }.getOrNull() }
    val reactNative = listOf("dependencies","devDependencies").any { pkg?.optJSONObject(it)?.has("react-native") == true }
    val flutter = files["pubspec.yaml"]?.let { Regex("""(?m)^\s*sdk\s*:\s*flutter\s*(?:#.*)?$""").containsMatchIn(it) } == true
    val android = paths.any { it == "settings.gradle" || it == "settings.gradle.kts" } &&
        paths.any { it.endsWith("/AndroidManifest.xml") }
    val python = "pyproject.toml" in paths || "requirements.txt" in paths || paths.any { it.endsWith(".py") && '/' !in it }
    return buildList {
        if (flutter) add(RuntimeCandidate(DevProfile.FLUTTER,"pubspec declares Flutter SDK",setOf("flutter","dart","java","sdk36")))
        if (reactNative) add(RuntimeCandidate(DevProfile.REACT,"package declares react-native",setOf("node","npm","java","javac","sdk36","react-wrapper")))
        if (android && !reactNative && !flutter) add(RuntimeCandidate(DevProfile.NATIVE,"Gradle settings and Android manifest",setOf("java","javac","sdk36","wrapper")))
        if (pkg != null && !reactNative) add(RuntimeCandidate(DevProfile.WEB,"parseable package.json",setOf("node","npm")))
        if (python) add(RuntimeCandidate(DevProfile.PYTHON,"Python manifest or top-level source",setOf("python")))
    }
}

internal const val RUNTIME_PRESENCE_PROBE = """for tool in java javac node npm python flutter dart; do
if command -v "${'$'}tool" >/dev/null 2>&1; then printf 'ASTRA_RUNTIME:%s\n' "${'$'}tool"; fi
done
if { [ -n "${'$'}ANDROID_HOME" ] && [ -f "${'$'}ANDROID_HOME/platforms/android-36/android.jar" ]; } ||
   { [ -n "${'$'}ANDROID_SDK_ROOT" ] && [ -f "${'$'}ANDROID_SDK_ROOT/platforms/android-36/android.jar" ]; }; then printf 'ASTRA_RUNTIME:sdk36\n'; fi
if [ -f gradlew ] && [ -f gradle/wrapper/gradle-wrapper.jar ]; then printf 'ASTRA_RUNTIME:wrapper\n'; fi
if [ -f android/gradlew ] && [ -f android/gradle/wrapper/gradle-wrapper.jar ]; then printf 'ASTRA_RUNTIME:react-wrapper\n'; fi
"""
private val runtimeMarkers = setOf("java","javac","node","npm","python","flutter","dart","sdk36","wrapper","react-wrapper")
internal fun runtimePresence(output: String): Set<String> = output.lineSequence().mapNotNull { line ->
    line.removePrefix("ASTRA_RUNTIME:").takeIf { line.startsWith("ASTRA_RUNTIME:") && it in runtimeMarkers }
}.toSet()

internal fun selectedRuntime(candidates: List<RuntimeCandidate>,present: Set<String>): RuntimeCandidate? =
    candidates.singleOrNull()?.takeIf { present.containsAll(it.required) }

internal fun runtimeSelectionReport(candidates: List<RuntimeCandidate>,present: Set<String>): String = buildString {
    appendLine("Local runtime selection · command and SDK-file presence only. Versions, binary compatibility and successful builds are not established.")
    if (candidates.isEmpty()) appendLine("No supported unambiguous manifest detected; choose a profile manually.")
    candidates.forEach { candidate ->
        val missing = candidate.required - present
        appendLine(candidate.profile.title + " · " + candidate.evidence + " · " +
            if (missing.isEmpty()) "required items found" else "missing " + missing.sorted().joinToString())
    }
    if (candidates.size > 1) appendLine("Multiple project stacks detected. Select the intended profile manually; nothing was switched.")
    else if (selectedRuntime(candidates,present) == null) appendLine("No complete presence-based draft selection. Nothing installed.")
}
