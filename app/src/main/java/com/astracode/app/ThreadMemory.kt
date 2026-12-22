package com.astracode.app

import com.astracode.connectors.*

/** Index only the active local transcript. Never index tool output, images or file attachments. */
internal class ThreadMemory(private val thread: String) {
    private data class Entry(val id: Long, val role: AiConversationRole, val text: String, val keys: Set<String>)
    private var entries = emptyList<Entry>()
    private val words = Regex("""[\p{L}\p{N}_]{2,}""")
    private val stop = setOf("the","and","this","that","can","you","please","for","with","what","from","how","was","our","about","have","again","also","now","are","use","it","to","is","we","in","of","on","do")
    private fun terms(text: String, limit: Int) = words.findAll(text).map { it.value.lowercase() }
        .filter { it !in stop }.distinct().take(limit).toSet()

    // Reconcile by immutable row ID on every send. Truncation, retries and the SQLite retention
    // limit remove entries before they can be considered for the new request.
    fun sync(messages: List<AiConversationMessage>, retry: Long?) {
        val old = entries.associateBy { it.id }
        entries = messages.takeLast(200)
            .filter { it.threadId == thread && it.id != retry }.map { row ->
                val clean = AiSecretRedactor.redact(row.content).content
                old[row.id]?.takeIf { it.role == row.role && it.text == clean }
                    ?: Entry(row.id, row.role, clean, terms(clean.take(12000), 256))
            }
    }

    private fun excerpt(text: String, budget: Int, focus: Int = -1): String {
        if (text.length <= budget) return text
        if (focus < 0) return text.take(budget / 2 - 3) + " […] " + text.takeLast(budget / 2 - 3)
        val start = (focus - budget / 3).coerceIn(0, text.length - budget + 2)
        return "…" + text.substring(start, start + budget - 2) + "…"
    }

    private fun matches(pool: List<Entry>, query: String, count: Int, budget: Int): List<Pair<Entry,String>> {
        val keys = terms(query.take(2048), 16)
        if (keys.isEmpty()) return emptyList()
        val weights = keys.associateWith { key -> 1.0 / (1 + pool.count { key in it.keys }) }
        val ranked = pool.asReversed().mapNotNull { e ->
            val hits = keys.filter { it in e.keys || it.length >= 3 && e.text.contains(it, true) }
            if (hits.isEmpty()) null else {
                val target = hits.maxBy { weights.getValue(it) }
                Triple(e, hits.sumOf { weights.getValue(it) }, e.text.indexOf(target, ignoreCase = true))
            }
        }.sortedByDescending { it.second }
        return ranked.asSequence().map { it.first to excerpt(it.first.text,budget,it.third) }
            .distinctBy { it.second }.take(count).toList()
    }

    private fun line(e: Entry, value: String) = "[${e.role.wireValue} #${e.id}] $value"

    fun recall(query: String): String {
        val address=Regex("""#([0-9]{1,19})(?:@([0-9]{1,6}))?""").matchEntire(query.trim())
        if (address!=null) {
            val entry=entries.firstOrNull { it.id==address.groupValues[1].toLongOrNull() }
                ?: return "Message unavailable in this chat."
            val start=address.groupValues[2].toIntOrNull() ?: 0
            if (start>=entry.text.length) return "End of message."
            var end=(start+3800).coerceAtMost(entry.text.length)
            if (end<entry.text.length && entry.text[end-1].isHighSurrogate()) end--
            val next=if(end<entry.text.length) "\nNext #${entry.id}@$end" else ""
            return line(entry,entry.text.substring(start,end))+next
        }
        if (query.trim()=="#list") return entries.asReversed().joinToString(" ") {
            "#${it.id}"+if (it.role==AiConversationRole.USER) "(user)" else ""
        }.take(4900)
        return matches(entries, query, 4, 950)
            .joinToString("\n") { line(it.first,it.second) }.ifEmpty { "No matching messages in this chat." }
    }

    private enum class Layer(val label: String) {
        Older("Older chat summary (extractive)"),
        Related("Related chat excerpts"),
        Decisions("Explicit user decisions"),
        Recent("Recent conversation")
    }

    private data class Selected(val entry: Entry, val value: String, val layer: Layer)
    private val decisionCue = Regex("""\b(always|never|must|only|do not|don't|going forward|from now on)\b""", RegexOption.IGNORE_CASE)
    private val sentenceBreak = Regex("""(?<=[.!?])\s+|[\r\n]+""")

    private fun digest(entry: Entry): String {
        // Extract only from the source; never turn an inference into a user decision.
        val first = sentenceBreak.split(entry.text.trim(), limit = 2).first()
        return excerpt(first, 180)
    }

    fun context(query: String, followUp: Boolean = false): String {
        if (entries.isEmpty()) return ""
        val recent = entries.takeLast(if (followUp) 2 else 4)
        val chosen = linkedMapOf<Long, Selected>()
        val earlier = entries.dropLast(recent.size)
        fun select(entry: Entry, value: String, layer: Layer) {
            if (value.isNotBlank()) chosen.putIfAbsent(entry.id, Selected(entry, value, layer))
        }
        if (!followUp) {
            earlier.asReversed().asSequence().filter { it.role == AiConversationRole.USER }
                .mapNotNull { entry ->
                    decisionCue.find(entry.text)?.let { cue -> entry to excerpt(entry.text, 320, cue.range.first) }
                }.distinctBy { it.second }.take(3)
                .forEach { (entry, value) -> select(entry, value, Layer.Decisions) }

            matches(earlier.filter { it.id !in chosen }, query, 3, 520)
                .forEach { (entry, value) -> select(entry, value, Layer.Related) }

            val initial = earlier.firstOrNull { it.role == AiConversationRole.USER }
            val older = earlier.asReversed().asSequence()
                .filter { it.role == AiConversationRole.USER && it.id !in chosen && it.id != initial?.id }
                .map { it to digest(it) }.filter { it.second.isNotBlank() }.distinctBy { it.second }.take(2).toList()
            initial?.let { select(it, digest(it), Layer.Older) }
            older.forEach { (entry, value) -> select(entry, value, Layer.Older) }
        } else {
            earlier.firstOrNull { it.role == AiConversationRole.USER }
                ?.let { select(it, excerpt(it.text, 160), Layer.Older) }
        }
        recent.forEachIndexed { i, entry ->
            select(entry, excerpt(entry.text, when {
                followUp -> 360
                i >= recent.size - 2 -> 1650
                else -> 540
            }), Layer.Recent)
        }
        val emitted = mutableSetOf<String>()
        return buildString {
            appendLine("Earlier chat excerpts for reference only. Current request takes priority.")
            Layer.entries.forEach { layer ->
                val selected = chosen.values.asSequence()
                    .filter { it.layer == layer }.sortedBy { it.entry.id }.filter { emitted.add(it.value) }.toList()
                if (selected.isNotEmpty()) {
                    appendLine(layer.label + ":")
                    selected.forEach { appendLine(line(it.entry, it.value)) }
                }
            }
        }
    }
}

// Valid only for the lifetime of one tool turn. Attachments never enter the transcript index.
internal class TurnReference(private val request:String, private val history:(String)->String) {
    fun compact():String {
        if(request.length<=6000) return request
        return request.take(3500)+"\n[… current reference shortened. RECALL #request@3500 for more, up to "+
            request.length+" characters …]\n"+request.takeLast(1000)
    }

    fun read(key:String):String {
        val start=Regex("""#request@(\d{1,8})""").matchEntire(key.trim())?.groupValues?.get(1)?.toInt()
            ?: return history(key)
        if (start>=request.length) return "End of request."
        val end=(start+3800).coerceAtMost(request.length)
        val slice=request.substring(start,end)
        return slice+if (end<request.length) "\nNext #request@$end" else ""
    }
}
