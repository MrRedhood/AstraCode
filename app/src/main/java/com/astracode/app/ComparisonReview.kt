package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.connectors.AiSecretRedactor

internal data class ComparedReply(
    val label: String,
    val response: String,
    val patches: List<String>,
    val responseClipped: Boolean,
)

internal fun reviewedComparisonReply(label: String, response: String): ComparedReply {
    val redacted = AiSecretRedactor.redact(response).content
    val text = redacted.take(18_000)
    val patches = mutableListOf<String>()
    var insideFence = false
    var open: MutableList<String>? = null
    for (line in text.lineSequence()) {
        val token = line.trim()
        if (insideFence && token == "```") {
            open?.joinToString("\n")?.takeIf(String::isNotBlank)?.let(patches::add)
            open = null
            insideFence = false
            if (patches.size == 4) break
        } else if (insideFence) {
            open?.add(line)
        } else if (token.startsWith("```")) {
            insideFence = true
            if (token.equals("```diff", true) || token.equals("```patch", true)) open = mutableListOf()
        }
    }
    return ComparedReply(AiSecretRedactor.redact(label).content.filterNot(Char::isISOControl).take(150),
        ChatProtocol.visible(text, streaming = false), patches, redacted.length > 18_000)
}

@Composable
internal fun ComparisonReviewDialog(replies: List<ComparedReply>, close: () -> Unit) {
    if (replies.size < 2) return
    var left by remember(replies) { mutableIntStateOf(0) }
    var right by remember(replies) { mutableIntStateOf(1) }
    var patches by remember(replies) { mutableStateOf(false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.86f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Review comparison", style = MaterialTheme.typography.titleLarge)
                Text("Model replies are independent proposals. No patches were applied or tests run by this comparison.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!patches, { patches = false }, { Text("Responses") })
                    FilterChip(patches, { patches = true }, { Text("Proposed patches") })
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    ComparisonSide(replies, left, right, patches, { left = it }, Modifier.weight(1f).fillMaxHeight())
                    ComparisonSide(replies, right, left, patches, { right = it }, Modifier.weight(1f).fillMaxHeight())
                }
                TextButton(close) { Text("Close review") }
            }
        }
    }
}

@Composable
private fun ComparisonSide(
    replies: List<ComparedReply>, index: Int, other: Int, patches: Boolean,
    select: (Int) -> Unit, modifier: Modifier,
) {
    var chooser by remember { mutableStateOf(false) }
    val reply = replies[index]
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().padding(6.dp)) {
            Box {
                TextButton({ chooser = true }, enabled = replies.size > 2) { Text(reply.label, maxLines = 2) }
                DropdownMenu(chooser, onDismissRequest = { chooser = false }) {
                    replies.forEachIndexed { i, candidate ->
                        DropdownMenuItem(text = { Text(candidate.label) }, enabled = i != other,
                            onClick = { chooser = false; select(i) })
                    }
                }
            }
            key(index, patches) {
                SelectionContainer {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (patches) {
                            if (reply.patches.isEmpty()) Text("No complete diff block found in this preview.")
                            else reply.patches.forEachIndexed { i, patch ->
                                Text("Patch " + (i + 1), style = MaterialTheme.typography.labelMedium)
                                Text(patch, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        } else Text(reply.response.ifBlank { "No visible text in this preview." },
                            style = MaterialTheme.typography.bodySmall)
                        if (reply.responseClipped) Text("Preview limited to 18,000 characters. Open the full chat reply.")
                    }
                }
            }
        }
    }
}
