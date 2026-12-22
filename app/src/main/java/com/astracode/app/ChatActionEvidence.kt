package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import java.util.Locale

internal fun activityDuration(ms: Long): String =
    if (ms < 1000L) "${ms.coerceAtLeast(0L)} ms" else String.format(Locale.ROOT,"%.2f s",ms / 1000.0)

internal fun recordedActionPath(item: MessageActivity): String? {
    if (!item.succeeded || item.kind !in setOf(ActivityKind.READ, ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.MOVED)) return null
    return runCatching { WorkspaceSafety.validatePath(item.detail) }.getOrNull()?.takeIf { path ->
        path.length <= 240 && !isSigningMaterial(path) && isAiWorkspaceTextFile(path) &&
            path.split('/').none { it.equals(".git", true) || it.equals(".astracode", true) }
    }
}
