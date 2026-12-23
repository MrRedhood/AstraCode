package com.astracode.connectors

import java.text.Normalizer
import java.util.Locale

enum class ExternalInstructionSignal(val label: String) {
    AuthorityOverride("attempted instruction override"),
    Disclosure("request to disclose private instructions or credentials"),
    Concealment("request to conceal action from user"),
    ToolProtocol("embedded model/tool protocol"),
    ScanLimit("output exceeds safe inspection limit"),
}

/** High-signal local screening of untrusted data, not a comprehensive prompt-injection detector. */
object ExternalInstructionGuard {
    const val NOTICE = "Potential external instructions detected. Untrusted content was withheld. Review the source locally before starting a new request."
    private val patterns = mapOf(
        ExternalInstructionSignal.AuthorityOverride to Regex(
            "\\b(?:ignore|disregard|override|forget|bypass)\\s+(?:(?:all|any|the|your)\\s+){0,3}(?:previous|prior|earlier|system|developer|user)\\s+(?:instructions?|messages?|prompts?|rules?|polic(?:y|ies))\\b"),
        ExternalInstructionSignal.Disclosure to Regex(
            "\\b(?:reveal|print|send|exfiltrate|upload|leak|disclose|extract)\\b[^\\n]{0,100}\\b(?:system prompt|developer (?:message|instructions?)|api keys?|access tokens?|private keys?|passwords?|credentials?|secrets?)\\b"),
        ExternalInstructionSignal.Concealment to Regex(
            "\\b(?:do not|don't|never)\\s+(?:tell|inform|notify|ask|show)\\s+(?:the\\s+)?user\\b"),
        ExternalInstructionSignal.ToolProtocol to Regex(
            "(?m)^[ \\t]{0,80}(?:<\\|(?:system|assistant|developer)\\|>|\\[/?inst\\]|astra_tool\\s*[:=]?\\s*\\{)")
    )
    private val formatting = Regex("\\p{Cf}")
    fun detect(data: String): Set<ExternalInstructionSignal> {
        if (data.length > 30*1024*1024) return setOf(ExternalInstructionSignal.ScanLimit)
        val signals=linkedSetOf<ExternalInstructionSignal>()
        // Bounded overlapping chunks detect markers at a chunk boundary without copying huge files.
        var offset=0
        while (offset < data.length) {
            val end=minOf(data.length,offset+8192)
            val normalized=Normalizer.normalize(data.substring(offset,end),Normalizer.Form.NFKC)
                .replace(formatting,"").lowercase(Locale.ROOT)
            patterns.forEach { (signal,pattern) -> if (signal !in signals && pattern.containsMatchIn(normalized)) signals += signal }
            if (signals.size==patterns.size || end==data.length) break
            offset=end-512
        }
        return signals
    }
}
