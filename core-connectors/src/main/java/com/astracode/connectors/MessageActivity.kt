package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject

enum class ActivityKind(val label: String) {
    SUMMARY("Reasoning summary"), TASK("Agent task"), READ("Read file"), SEARCH("Searched files"),
    LIST("Listed files"), DEPENDENCIES("Checked dependencies"), OUTLINE("Outlined file"),
    PROPOSED("Proposed change"), CREATED("Created file"), EDITED("Edited file"), REMOVED("Moved to recovery"), MOVED("Moved file"), DELETED("Deleted file"),
    COMMAND("Ran command"), OTHER("Tool call")
}

enum class ToolPolicyDecision(val label: String) {
    OutsideScope("Blocked by tool scope"),
    Declined("Approval declined"),
    InvalidRequest("Invalid action"),
    LimitReached("Action limit reached"),
    QuarantinedOutput("External instruction warning"),
}

/** Presentation metadata only. It is never included in a later provider request. */
data class MessageActivity(
    val kind: ActivityKind, val detail: String, val elapsedMs: Long? = null, val succeeded: Boolean = true,
    val previousPath: String? = null,
    val operationLabel: String? = null,
    val policyDecision: ToolPolicyDecision? = null,
    // Transient live diff only. Deliberately absent from encode/decode and provider history.
    val changePreview: String? = null,
) {
    fun safe(): MessageActivity = copy(
        detail = AiSecretRedactor.redact(detail.take(4096)).content
            .filterNot { it.isISOControl() && it != '\n' }.take(if (kind == ActivityKind.SUMMARY) 1800 else 240),
        elapsedMs = elapsedMs?.coerceAtLeast(0),
        succeeded = succeeded && policyDecision == null,
        operationLabel = operationLabel?.takeIf { it.length in 1..54 && it.all { c -> c.isLetterOrDigit() || c in " _-" } },
        changePreview = changePreview?.takeIf { succeeded && policyDecision == null && kind in setOf(ActivityKind.CREATED,ActivityKind.EDITED) && it.length <= 8192 }
            ?.let { AiSecretRedactor.redact(it).content.take(6000) },
        previousPath = previousPath?.takeIf { kind == ActivityKind.MOVED && policyDecision == null }?.let {
            AiSecretRedactor.redact(it.take(240)).content.filterNot(Char::isISOControl)
        },
    )

    companion object {
        internal fun encode(events: List<MessageActivity>): String {
            val result = JSONArray()
            events.takeLast(80).forEach { event ->
                val clean = event.safe()
                result.put(JSONObject().put("kind",clean.kind.name).put("detail",clean.detail)
                    .put("ms",clean.elapsedMs ?: -1L).put("ok",clean.succeeded).put("from", clean.previousPath).put("operation", clean.operationLabel).put("policy", clean.policyDecision?.name))
            }
            return result.toString()
        }

        internal fun decode(text: String?): List<MessageActivity> {
            if (text.isNullOrBlank()) return emptyList()
            val items = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
            return (0 until minOf(items.length(),80)).mapNotNull {
                val row = items.optJSONObject(it) ?: return@mapNotNull null
                val kind = ActivityKind.entries.find { item -> item.name == row.optString("kind") } ?: return@mapNotNull null
                MessageActivity(kind, row.optString("detail"),row.optLong("ms",-1).takeIf { ms -> ms >= 0 },
                    row.optBoolean("ok",false), row.optString("from", "").takeIf { path -> path.isNotEmpty() },
                    row.optString("operation","").takeIf(String::isNotEmpty),
                    ToolPolicyDecision.entries.firstOrNull { it.name == row.optString("policy","") }).safe()
            }
        }

        fun applied(change: AiWorkspaceFileChange) = MessageActivity(when (change.operation) {
            AiChangeOperation.CREATE -> ActivityKind.CREATED
            AiChangeOperation.MODIFY -> ActivityKind.EDITED
            AiChangeOperation.DELETE -> ActivityKind.REMOVED
        }, change.path)
    }
}

internal fun activityFromEvent(event: AiStreamEvent): MessageActivity? = when (event) {
    is AiStreamEvent.Status -> if (event.publicSummary && event.message.isNotBlank())
        MessageActivity(ActivityKind.SUMMARY,event.message).safe() else null
    is AiStreamEvent.PublicReasoning -> if(event.completed&&event.text.isNotBlank())
        MessageActivity(ActivityKind.SUMMARY,event.text,operationLabel=event.source.label).safe() else null
    is AiStreamEvent.ToolFinished -> {
        val kind = when (event.name) {
            "read_workspace_file" -> ActivityKind.READ
            "outline_workspace_file" -> ActivityKind.OUTLINE
            "search_workspace_files" -> ActivityKind.SEARCH
            "list_workspace_files" -> ActivityKind.LIST
            "list_workspace_dependencies" -> ActivityKind.DEPENDENCIES
            else -> ActivityKind.OTHER
        }
        MessageActivity(kind, event.target, event.elapsedMs, event.succeeded, operationLabel = event.name).safe()
    }
    else -> null
}

class ActivityRecorder {
    private val entries = ArrayDeque<MessageActivity>()

    fun accept(event: AiStreamEvent) { acceptAndRecord(event) }

    @Synchronized fun acceptAndRecord(event: AiStreamEvent): MessageActivity? {
        val entry = activityFromEvent(event) ?: return null
        if (entries.size == 40) entries.removeFirst()
        entries.addLast(entry)
        return entry
    }

    @Synchronized fun snapshot(): List<MessageActivity> = entries.toList()
}
