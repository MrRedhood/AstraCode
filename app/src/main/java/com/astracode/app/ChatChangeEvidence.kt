package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity

internal data class ChangeEvidence(val recorded: Int, val notCompleted: Int) {
    val description: String get() = when {
        recorded == 0 -> "No successful changes recorded"
        notCompleted > 0 -> "$recorded operations recorded; $notCompleted not completed"
        else -> "$recorded successful change operations recorded"
    }
}

/** Only recorded operation outcomes count, never assistant text or unrelated command labels. */
internal fun changeEvidence(actions: List<MessageActivity>): ChangeEvidence? {
    val changes = actions.filter { it.kind in setOf(ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.MOVED,
        ActivityKind.REMOVED, ActivityKind.DELETED) }
    if (changes.isEmpty()) return null
    val completed = changes.count { it.succeeded && it.policyDecision == null }
    return ChangeEvidence(completed, changes.size - completed)
}
