package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject

internal data class PrunedUserExcerpt(
    val id: Long, val time: Long, val text: String, val instructionCue: Boolean,
)

internal object PrunedUserMemory {
    private val cue = Regex("""\b(always|never|must|only|do not|don't|going forward|from now on)\b""",RegexOption.IGNORE_CASE)

    fun excerpt(id: Long, time: Long, content: String): PrunedUserExcerpt? {
        if (content.length > 2_000 || "```" in content || "~~~" in content ||
            content.lineSequence().any { line ->
                val indent = line.takeWhile { it == ' ' || it == '\t' }
                indent.length >= 4 || '\t' in indent
            }) return null
        val plain = AiSecretRedactor.redact(content).content
            .replace(Regex("\\s+")," ").filterNot(Char::isISOControl).trim()
        if (plain.isBlank()) return null
        val hit = cue.find(plain)
        var start = (hit?.range?.first?.minus(48) ?: 0).coerceAtLeast(0)
        if (start > 0 && plain[start].isLowSurrogate()) start--
        var end = minOf(start+214,plain.length)
        if (end < plain.length && plain[end-1].isHighSurrogate()) end--
        return PrunedUserExcerpt(id,time,(if (start > 0) "…" else "") + plain.substring(start,end) +
            (if (end < plain.length) "…" else ""),hit != null)
    }

    fun combine(existing: List<PrunedUserExcerpt>, added: List<PrunedUserExcerpt>): List<PrunedUserExcerpt> {
        val sorted = (existing + added).sortedWith(compareBy<PrunedUserExcerpt> { it.time }.thenBy { it.id })
        val chosen = sorted.asReversed().distinctBy { it.text }
        val cues = chosen.filter { it.instructionCue }.take(8)
        val ordinary = chosen.filterNot { it.instructionCue }.take(4)
        return (cues + ordinary).sortedWith(compareBy<PrunedUserExcerpt> { it.time }.thenBy { it.id })
    }

    fun encode(entries: List<PrunedUserExcerpt>): String = JSONArray().apply {
        entries.takeLast(12).forEach { entry ->
            put(JSONObject().put("id",entry.id).put("at",entry.time).put("text",entry.text).put("cue",entry.instructionCue))
        }
    }.toString()

    fun decode(data: String?): List<PrunedUserExcerpt> {
        if (data.isNullOrBlank() || data.length > 8_000) return emptyList()
        return runCatching {
            val rows = JSONArray(data)
            (0 until minOf(rows.length(),12)).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                val text = row.optString("text")
                if (text.isBlank() || text.length > 216 || AiSecretRedactor.redact(text).wasRedacted) return@mapNotNull null
                PrunedUserExcerpt(row.getLong("id"),row.getLong("at"),text,row.optBoolean("cue"))
            }
        }.getOrDefault(emptyList())
    }
}
