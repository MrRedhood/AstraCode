package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

internal enum class PatchLineKind { Header, Hunk, Added, Removed, Context }

internal fun isPatchFence(language: String) = language.equals("diff", true) || language.equals("patch", true)

internal fun patchLineKind(line: String): PatchLineKind = when {
    line.startsWith("diff --git ") || line.startsWith("--- ") || line.startsWith("+++ ") ||
        line.startsWith("index ") -> PatchLineKind.Header
    line.startsWith("@@") -> PatchLineKind.Hunk
    line.startsWith("+") -> PatchLineKind.Added
    line.startsWith("-") -> PatchLineKind.Removed
    else -> PatchLineKind.Context
}

private const val PATCH_VIEW_CHAR_LIMIT = 20_000
private const val PATCH_VIEW_LINE_LIMIT = 180

@Composable
internal fun StreamingPatchCard(text: String, streaming: Boolean) {
    val patch = remember(text) { text.take(PATCH_VIEW_CHAR_LIMIT).lineSequence().take(PATCH_VIEW_LINE_LIMIT + 1).toList() }
    val clipped = text.length > PATCH_VIEW_CHAR_LIMIT || patch.size > PATCH_VIEW_LINE_LIMIT
    val tint = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().testTag("streaming-proposed-patch"), color = tint.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if (streaming) "Live proposed patch" else "Proposed patch", style = MaterialTheme.typography.titleSmall)
            Text("Preview only · not applied by this view", style = MaterialTheme.typography.labelSmall)
            SelectionContainer {
                Column {
                    patch.take(PATCH_VIEW_LINE_LIMIT).forEach { line ->
                        val color = when (patchLineKind(line)) {
                            PatchLineKind.Header -> tint.onSurfaceVariant
                            PatchLineKind.Hunk, PatchLineKind.Added -> tint.primary
                            PatchLineKind.Removed -> tint.error
                            PatchLineKind.Context -> tint.onSurface
                        }
                        Text(line.ifEmpty { " " }, color = color,
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            if (clipped) Text("Preview shortened. Open the full reply for the rest.", style = MaterialTheme.typography.labelSmall)
        }
    }
}
