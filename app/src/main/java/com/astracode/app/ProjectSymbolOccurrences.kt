package com.astracode.app

internal enum class SymbolOccurrenceKind(val label: String) {
    DECLARATION("Declaration"), IMPORT("Import"), REFERENCE("Possible reference")
}

internal data class SymbolOccurrence(
    val path: String,
    val line: Int,
    val column: Int,
    val kind: SymbolOccurrenceKind,
)

internal data class SymbolOccurrenceResult(
    val occurrences: List<SymbolOccurrence>,
    val truncated: Boolean,
)

/**
 * Bounded, offline token navigation for Java-family and JS/TS sources.
 * Same-named symbols in multiple scopes are reported as candidates, not resolved references.
 */
internal fun findSymbolOccurrences(
    files: Map<String, String>,
    exactName: String,
    declarations: List<Landmark>,
    limit: Int = 100,
): SymbolOccurrenceResult {
    if (exactName.isEmpty() || !Character.isJavaIdentifierStart(exactName[0]) ||
        !exactName.all(Character::isJavaIdentifierPart) || limit < 1
    ) return SymbolOccurrenceResult(emptyList(), false)
    val cap = limit.coerceAtMost(250)
    val declared = declarations.asSequence()
        .filter { it.name == exactName && it.kind !in setOf("file", "API", "table") }
        .map { it.path to it.line }.toSet()
    val items = mutableListOf<SymbolOccurrence>()
    for ((path, text) in files.toSortedMap()) {
        val suffix = path.substringAfterLast('.').lowercase()
        if (suffix !in setOf("kt", "kts", "java", "js", "jsx", "mjs", "cjs", "ts", "tsx")) continue
        val kotlin = suffix in setOf("kt", "kts")
        val script = suffix !in setOf("kt", "kts", "java")
        var line = 1
        var startOfLine = 0
        var i = 0
        var blockDepth = 0
        var quote: Char? = null
        var triple = false
        var lineComment = false
        var firstToken: String? = null
        var declarationOnLine = false
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') {
                line++
                startOfLine = ++i
                lineComment = false
                firstToken = null
                declarationOnLine = false
                if (!triple && quote != '`') quote = null
                continue
            }
            if (lineComment) { i++; continue }
            if (blockDepth > 0) {
                when {
                    text.startsWith("*/", i) -> { blockDepth--; i += 2 }
                    kotlin && text.startsWith("/*", i) -> { blockDepth++; i += 2 }
                    else -> i++
                }
                continue
            }
            if (triple) {
                if (text.startsWith("\"\"\"", i)) { i += 3; triple = false }
                else i++
                continue
            }
            if (quote != null) {
                when {
                    c == '\\' && i + 1 < text.length && text[i + 1] != '\n' -> i += 2
                    c == quote -> { quote = null; i++ }
                    else -> i++
                }
                continue
            }
            when {
                text.startsWith("//", i) -> { lineComment = true; i += 2 }
                text.startsWith("/*", i) -> { blockDepth = 1; i += 2 }
                !script && text.startsWith("\"\"\"", i) -> { triple = true; i += 3 }
                c == '"' || c == '\'' || (script && c == '`') -> { quote = c; i++ }
                Character.isJavaIdentifierStart(c) -> {
                    val start = i++
                    while (i < text.length && Character.isJavaIdentifierPart(text[i])) i++
                    val token = text.substring(start, i)
                    if (firstToken == null) firstToken = token
                    if (token == exactName) {
                        val kind = when {
                            firstToken == "import" -> SymbolOccurrenceKind.IMPORT
                            !declarationOnLine && (path to line) in declared -> {
                                declarationOnLine = true
                                SymbolOccurrenceKind.DECLARATION
                            }
                            else -> SymbolOccurrenceKind.REFERENCE
                        }
                        if (items.size >= cap) return SymbolOccurrenceResult(items, truncated = true)
                        items += SymbolOccurrence(path, line, start - startOfLine + 1, kind)
                    }
                }
                else -> i++
            }
        }
    }
    return SymbolOccurrenceResult(items, truncated = false)
}
