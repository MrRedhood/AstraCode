package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import java.util.Locale

internal fun activityDuration(ms: Long): String =
    if (ms < 1000L) "${ms.coerceAtLeast(0L)} ms" else String.format(Locale.ROOT,"%.2f s",ms / 1000.0)

internal fun recordedActionPath(item: MessageActivity): String? {
    if (!item.succeeded || item.policyDecision != null || item.kind !in setOf(ActivityKind.READ, ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.MOVED)) return null
    return runCatching { WorkspaceSafety.validatePath(item.detail) }.getOrNull()?.takeIf { path ->
        path.length <= 240 && !isSigningMaterial(path) && isAiWorkspaceTextFile(path) &&
            path.split('/').none { it.equals(".git", true) || it.equals(".astracode", true) }
    }
}

/** Summaries are counts of completed action records, not assistant claims or
 * unique files. Two modifications of one file are two recorded operations. */
internal fun recordedActionLabel(item:MessageActivity):String=when(item.kind){
    ActivityKind.CREATED -> "Created"
    ActivityKind.EDITED -> if(item.operationLabel=="Edit active file")"Modified buffer" else "Modified"
    ActivityKind.MOVED -> "Moved"
    ActivityKind.REMOVED -> "Deleted to Trash"
    ActivityKind.DELETED -> "Deleted"
    ActivityKind.LIST -> "Listed"
    ActivityKind.READ -> "Read"
    ActivityKind.SEARCH -> "Searched"
    ActivityKind.COMMAND -> "Ran"
    ActivityKind.OTHER -> item.operationLabel ?: "Tool"
    else -> item.kind.label
}

internal fun verifiedActionSummary(items:List<MessageActivity>):String {
    val counts=linkedMapOf<String,Int>()
    for(item in items){
        if(!item.succeeded||item.policyDecision!=null || item.kind in setOf(ActivityKind.SUMMARY,ActivityKind.OTHER))continue
        val label=recordedActionLabel(item)
        counts[label]=(counts[label]?:0)+1
    }
    return counts.entries.joinToString(" · "){(label,count)->"$label $count"}
}
