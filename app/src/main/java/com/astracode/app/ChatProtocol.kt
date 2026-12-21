package com.astracode.app

/** Strip transport framing, never infer an action from ordinary source code or a quoted example. */
internal object ChatProtocol {
    private const val marker = "ASTRA_TOOL"
    private val start = Regex("""(?<![A-Za-z0-9_])ASTRA_TOOL(?=\s*[\x60{]|\s*$)""")
    private val fence = Regex("(?i)^```(?:json|text)?[ \\t]*\\r?\\n")
    private val example = Regex("""(?i)\b(example|sample|illustration|syntax|demonstration|pretend|hypothetical|do not|don't|never|would|could|quoted|output format)\b""")
    private val narrationTools = setOf(ChatTool.CREATE, ChatTool.WRITE, ChatTool.LIST, ChatTool.READ,
        ChatTool.SKILL, ChatTool.CATALOG, ChatTool.FIND, ChatTool.MANIFESTS, ChatTool.EDITOR, ChatTool.BUILD)

    private fun unwrap(value: String): String? {
        val opening = fence.find(value) ?: return value
        if (!value.endsWith("\n```")) return null
        return value.substring(opening.range.last+1).removeSuffix("```").trim()
    }

    fun parse(text: String): ToolCall? {
        if (text.length > 140000) return null
        val answer = text.trim()
        val match = start.find(answer) ?: return null
        var prefix = answer.take(match.range.first).trimEnd()
        var raw = answer.substring(match.range.first)
        val opening = prefix.lastIndexOf("```")
        if (opening >= 0) {
            val framed = answer.substring(opening)
            if (!fence.containsMatchIn(framed)) return null
            raw = unwrap(framed) ?: return null
            prefix = prefix.take(opening).trimEnd()
        }
        if (!raw.startsWith(marker)) return null
        val json = unwrap(raw.removePrefix(marker).trim()) ?: return null
        if (!json.startsWith('{') || !json.endsWith('}')) return null
        // An optional short progress sentence may precede file operations. Commands,
        // deletion, installed tools and delegation still require a standalone call.
        if (prefix.isNotEmpty()) {
            if (prefix.length > 1000 || example.containsMatchIn(prefix) ||
                prefix.replace(Regex("`[a-zA-Z0-9_./-]+`"),"").any { it in "`~><{}" } || prefix.contains(marker) ||
                prefix.endsWith('?') || prefix.lines().any { it.trimStart().startsWith('"') }) return null
            if ('\n' !in answer.substring(prefix.length,match.range.first) && prefix.last() !in ".!…") return null
        }
        val call = ToolCall.decode(json) ?: return null
        return call.takeIf { prefix.isEmpty() || it.tool in narrationTools }
    }

    fun hasRequest(text: String) = start.containsMatchIn(text)

    /** Incomplete tool JSON must never flicker in the streaming Markdown renderer. */
    fun visible(text: String, streaming: Boolean): String {
        val markerStart = start.find(text)?.range?.first
        if (markerStart == null && !streaming) return text
        val cut = markerStart ?: run {
            val trimmed = text.trimEnd()
            val partial = (marker.length downTo 1).firstOrNull { length ->
                trimmed.endsWith(marker.take(length)) && (trimmed.length == length ||
                    trimmed[trimmed.length-length-1].isWhitespace())
            } ?: return text
            trimmed.length - partial
        }
        val intro = text.take(cut).trimEnd().replace(Regex("(?i)```(?:json|text)?$"),"").trimEnd()
        if (streaming) return intro
        val note = "**Action not run**\n\nThis saved reply contained an unprocessed tool request. Send the task again to retry."
        return if (intro.isEmpty()) note else "$intro\n\n$note"
    }
}
