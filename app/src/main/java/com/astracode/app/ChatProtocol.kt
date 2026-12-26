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

    // Only unambiguously named source languages qualify, not arbitrary fence labels,
    // JSON/text/protocol framing or unlabelled blocks. This affects display/recovery
    // only; the executable parser above remains strictly fail-closed.
    private val sourceLanguages = setOf(
        "kotlin","kt","kts","java","javascript","js","typescript","ts","tsx","jsx",
        "python","py","bash","sh","zsh","shell","fish","c","cpp","c++","csharp","cs",
        "rust","rs","go","swift","dart","ruby","rb","php","lua","perl","r","sql",
        "html","xml","css","scss","yaml","yml","toml","groovy","gradle","scala",
        "haskell","hs","clojure","lisp","elixir","erlang","powershell","ps1"
    )
    private data class SourceFence(val char: Char, val length: Int, val namedSource: Boolean, val opener: Int, val contentStart: Int)

    // Recognize complete matching fence lines, not substrings of a longer opener.
    // Consume each line at most once even when the reply contains many markers.
    private fun markerCut(text: String, streaming: Boolean): Int? {
        var match = start.find(text)
        val partial = if (streaming) {
            val trimmed = text.trimEnd()
            val length = (marker.length downTo 1).firstOrNull { n ->
                trimmed.endsWith(marker.take(n)) && (trimmed.length == n ||
                    trimmed[trimmed.length-n-1].isWhitespace())
            }
            length?.let { trimmed.length-it }
        } else null
        if (match == null && partial == null) return null

        var active: SourceFence? = null
        var lineStart = 0
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n',lineStart).let { if (it < 0) text.length else it }
            var pos = lineStart
            while (pos < lineEnd && pos-lineStart < 4 && text[pos] == ' ') pos++
            val fenceStart = pos
            val char = text.getOrNull(pos)
            if (pos-lineStart <= 3 && (char == '`' || char == '~')) {
                while (pos < lineEnd && text[pos] == char) pos++
            }
            val run = pos-fenceStart
            var boundary = false
            if (run >= 3 && char != null) {
                val info = text.substring(pos,lineEnd).trim()
                val previous = active
                if (previous == null && (char != '`' || '`' !in info)) {
                    active = SourceFence(char,run,info.lowercase() in sourceLanguages,lineStart,lineEnd+1)
                    boundary = true
                } else if (previous != null && char == previous.char && run >= previous.length && info.isEmpty()) {
                    active = null
                    boundary = true
                }
            }

            // A directive at the start of any source line is still ambiguous. Keep
            // it hidden. Only inline source (e.g. a string literal or comment) is inert.
            var firstCode = lineStart
            while (firstCode < lineEnd && text[firstCode].isWhitespace()) firstCode++
            fun inlineSource(offset: Int): Boolean =
                !boundary && active?.namedSource == true && firstCode < offset
            fun hiddenAt(offset: Int): Int {
                // Remove an empty transport opener, but never a genuine closing
                // fence that precedes a later top-level request.
                val block = active
                return if (!boundary && block != null && !block.namedSource &&
                    offset >= block.contentStart &&
                    text.substring(block.contentStart,offset).isBlank()) block.opener else offset
            }
            while (match != null && match.range.first < lineEnd) {
                val offset = match.range.first
                if (!inlineSource(offset)) return hiddenAt(offset)
                match = start.find(text,match.range.last+1)
            }
            if (partial != null && partial in lineStart until lineEnd && !inlineSource(partial))
                return hiddenAt(partial)
            if (match == null && (partial == null || partial < lineEnd)) return null
            lineStart = lineEnd+1
        }
        return null
    }

    fun hasRequest(text: String) = markerCut(text,false) != null

    private fun intro(text: String, cut: Int) =
        text.take(cut).trimEnd()

    /** Incomplete tool JSON must never flicker in the streaming Markdown renderer. */
    fun visible(text: String, streaming: Boolean): String {
        ChatQuestionProtocol.projection(text,streaming)?.let { return it }
        val cut = markerCut(text,streaming) ?: return text
        val intro = intro(text,cut)
        if (streaming) return intro
        val note = "**Action not run**\n\nThis saved reply contained an unprocessed tool request. Send the task again to retry."
        return if (intro.isEmpty()) note else "$intro\n\n$note"
    }

    /** In-memory projection only: legacy raw assistant rows are never replayed
     * as tool requests or billed as giant unexecuted replacement payloads. */
    fun referenceText(text: String): String {
        ChatQuestionProtocol.projection(text,false)?.let { return it }
        val cut = markerCut(text,false) ?: return text
        val intro = intro(text,cut)
        val note = "[Unprocessed tool request omitted; no action inferred.]"
        return if (intro.isEmpty()) note else "$intro\n\n$note"
    }
}
