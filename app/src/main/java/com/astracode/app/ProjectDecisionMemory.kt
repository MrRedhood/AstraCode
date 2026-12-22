package com.astracode.app

import android.content.Context
import com.astracode.connectors.AiSecretRedactor
import java.util.UUID

internal data class ProjectDecision(val id: String, val savedAt: Long, val text: String)

internal class ProjectDecisionMemory(context: Context, workspaceId: String) {
    private val records = ProjectRecords(context, workspaceId)

    fun list(): List<ProjectDecision> = records.read("chat-decisions").mapNotNull { (id, record) ->
        val savedAt = record.substringBefore('\n').toLongOrNull() ?: return@mapNotNull null
        val text = record.substringAfter('\n', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ProjectDecision(id, savedAt, text)
    }.sortedWith(compareByDescending<ProjectDecision> { it.savedAt }.thenBy { it.id })

    @Synchronized fun save(text: String, now: Long = System.currentTimeMillis()): ProjectDecision {
        val clean = AiSecretRedactor.redact(text).content.trim()
        require(clean.length in 1..1_600) { "Write a decision of at most 1,600 characters" }
        val existing = list()
        existing.firstOrNull { it.text == clean }?.let { return it }
        require(existing.size < 24) { "Remove a decision before saving another" }
        val next = ProjectDecision(UUID.randomUUID().toString(), now, clean)
        persist(existing + next)
        return next
    }

    @Synchronized fun remove(id: String) = persist(list().filterNot { it.id == id })

    private fun persist(decisions: List<ProjectDecision>) {
        records.save("chat-decisions", decisions.associate { it.id to (it.savedAt.toString() + "\n" + it.text) })
    }
}

private val projectTerm = Regex("""[\p{L}\p{N}_]{3,}""")
private val projectStop = setOf("the", "and", "this", "with", "for", "only", "from", "please", "must", "would", "what", "work", "about", "use")
private fun projectTerms(value: String) = projectTerm.findAll(value.take(2_000))
    .map { it.value.lowercase() }.filter { it !in projectStop }.distinct().take(30).toSet()

/** No provider call is needed to select project memory. Only user-saved, relevant decisions qualify. */
internal fun matchingProjectDecisions(decisions: List<ProjectDecision>, query: String): List<String> {
    val terms = projectTerms(query)
    if (terms.isEmpty()) return emptyList()
    return decisions.asSequence()
        .map { note -> note to projectTerms(note.text).count { it in terms } }
        .filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<ProjectDecision, Int>> { it.second }
            .thenByDescending { it.first.savedAt })
        .take(2).map { (note, _) -> note.text.take(380) }.distinct().toList()
}

internal fun projectDecisionContext(decisions: List<ProjectDecision>, query: String): String =
    matchingProjectDecisions(decisions, query).takeIf { it.isNotEmpty() }?.joinToString(
        separator = "\n", prefix = "Relevant user-saved project decisions for reference only:\n", postfix = "\n",
    ) { value -> "• " + value } ?: ""
