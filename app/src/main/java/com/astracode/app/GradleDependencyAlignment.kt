package com.astracode.app

private data class GradleToken(val contents: String, val offset: Int, val end: Int, val quoted: Boolean = false)
internal data class GradleLiteralUse(
    val path: String, val artifact: String, val version: String, val versionStart: Int, val versionEnd: Int,
)
private val gradleConfiguration = Regex(
    "(?:implementation|api|compileOnly|runtimeOnly|classpath|kapt|ksp|annotationProcessor|" +
        "[A-Za-z][A-Za-z0-9_]*(?:Implementation|Api|CompileOnly|RuntimeOnly|AnnotationProcessor))"
)
private val gradleArtifact = Regex("[a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+")
private val fixedVersion = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,89}")

private fun gradleTokens(source: String): List<GradleToken> = buildList {
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c.isWhitespace() -> i++
            source.startsWith("//", i) -> {
                i = source.indexOf('\n', i + 2).takeIf { it >= 0 } ?: source.length
            }
            source.startsWith("/*", i) -> {
                var depth = 1
                i += 2
                while (i < source.length && depth > 0) {
                    when {
                        source.startsWith("/*", i) -> { depth++; i += 2 }
                        source.startsWith("*/", i) -> { depth--; i += 2 }
                        else -> i++
                    }
                }
            }
            source.startsWith("$/", i) -> {
                val start = i
                val end = source.indexOf("/$", i + 2)
                i = if (end >= 0) end + 2 else source.length
                add(GradleToken("", start, i))
            }
            c == '/' && lastOrNull()?.contents in setOf("=", "~", "(", "[", ",", "return") -> {
                val start = i++
                while (i < source.length && source[i] != '/') {
                    if (source[i] == '\\' && i + 1 < source.length) i += 2 else i++
                }
                if (i < source.length) i++
                add(GradleToken("", start, i))
            }
            c == '\'' || c == '"' -> {
                val start = i
                val marker = c.toString().repeat(3)
                if (source.startsWith(marker, i)) {
                    val end = source.indexOf(marker, i + 3)
                    i = if (end >= 0) end + 3 else source.length
                    add(GradleToken("", start, i))
                    continue
                }
                var escaped = false
                i++
                while (i < source.length && source[i] != c && source[i] != '\n') {
                    if (source[i] == '\\') {
                        escaped = true
                        i += if (i + 1 < source.length) 2 else 1
                    } else i++
                }
                if (i < source.length && source[i] == c && !escaped) {
                    add(GradleToken(source.substring(start + 1, i), start, i + 1, quoted = true))
                } else add(GradleToken("", start, i))
                if (i < source.length && source[i] == c) i++
            }
            c == '_' || c.isLetter() -> {
                val start = i++
                while (i < source.length && (source[i] == '_' || source[i].isLetterOrDigit())) i++
                add(GradleToken(source.substring(start, i), start, i))
            }
            else -> { add(GradleToken(c.toString(), i, i + 1)); i++ }
        }
        require(size <= 40_000) { "Gradle script exceeds literal dependency analysis limit" }
    }
}

internal fun gradleLiteralUses(path: String, source: String): List<GradleLiteralUse> {
    if (!path.endsWith(".gradle") && !path.endsWith(".gradle.kts")) return emptyList()
    val tokens = gradleTokens(source)
    var depth = 0
    var dependencyDepth = 0
    return buildList {
        tokens.forEachIndexed { index, token ->
            if (token.quoted) return@forEachIndexed
            when (token.contents) {
                "{" -> {
                    depth++
                    val preceding = tokens.getOrNull(index - 1)
                    if (dependencyDepth == 0 && preceding != null && preceding.contents == "dependencies" && !preceding.quoted) dependencyDepth = depth
                }
                "}" -> {
                    if (depth == dependencyDepth) dependencyDepth = 0
                    depth = (depth - 1).coerceAtLeast(0)
                }
                else -> {
                    if (dependencyDepth == 0 || !gradleConfiguration.matches(token.contents) ||
                        tokens.getOrNull(index - 1)?.contents == "."
                    ) return@forEachIndexed
                    val startsCall = tokens.getOrNull(index + 1)?.let { it.contents == "(" && !it.quoted } == true
                    val literal = tokens.getOrNull(index + if (startsCall) 2 else 1)?.takeIf { it.quoted }
                        ?: return@forEachIndexed
                    if (startsCall) {
                        val close = tokens.getOrNull(index + 3)
                        if (close == null || close.contents != ")" || close.quoted) return@forEachIndexed
                    } else if (source.substring(token.end, literal.offset).any { it != ' ' && it != '\t' }) return@forEachIndexed
                    val match = coordinate.matchEntire(literal.contents) ?: return@forEachIndexed
                    val version = match.groups[2] ?: return@forEachIndexed
                    add(GradleLiteralUse(path, match.groupValues[1], version.value,
                        literal.offset + 1 + version.range.first, literal.offset + 2 + version.range.last))
                }
            }
        }
    }
}

internal fun alignGradleLiteralVersions(
    files: Map<String, String>, target: String, version: String,
): List<Revision> {
    val artifact = coordinate.matchEntire(target)?.groupValues?.get(1) ?: target
    require(gradleArtifact.matches(artifact) && fixedVersion.matches(version) &&
        !version.contains("SNAPSHOT", ignoreCase = true) && !version.startsWith("latest.", ignoreCase = true)
    ) { "Enter group:artifact and a fixed version" }
    val uses = files.flatMap { (path, source) -> gradleLiteralUses(path, source) }.filter { it.artifact == artifact }
    require(uses.map { it.version }.distinct().size > 1) { "No mixed literal versions found for $artifact in supported Gradle calls" }
    val changed = uses.filter { it.version != version }.groupBy(GradleLiteralUse::path)
    require(changed.size <= 12) { "Review conflict changes in groups of 12 scripts or fewer" }
    return changed.entries.sortedBy { it.key }.map { (path, entries) ->
        val old = files.getValue(path)
        val updated = StringBuilder(old)
        entries.sortedByDescending(GradleLiteralUse::versionStart).forEach { use ->
            updated.replace(use.versionStart, use.versionEnd, version)
        }
        Revision(path, old, updated.toString())
    }
}
