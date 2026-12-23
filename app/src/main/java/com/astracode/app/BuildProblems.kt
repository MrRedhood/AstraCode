package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.buildengine.BuildDiagnosticSeverity

/** Bind an asynchronous jump to its actual editor, even if a document is still closing. */
internal data class SourceJump(val path: String, val line: Int, val column: Int? = null, val documentId: String? = null) {
    fun offset(text: String): Int? {
        if (line < 1 || line > text.length + 1) return null
        var start = 0
        repeat(line - 1) {
            val next = text.indexOf('\n', start)
            if (next < 0) return null
            start = next + 1
        }
        if (column == null || column <= 1) return start
        val end = text.indexOfAny(charArrayOf('\r', '\n'), start).let { if (it < 0) text.length else it }
        val pos = start + (column - 1).coerceAtMost(end - start)
        return if (pos > start && pos < end && text[pos].isLowSurrogate()) pos - 1 else pos
    }
}

/** Local, deterministic guidance: never run a fix or claim a diagnosis from model prose. */
internal fun diagnosticAdvice(message: String): String? {
    val normalized = message.take(8_000).lowercase()
    return when {
        "nullpointerexception" in normalized ->
            "Inspect the linked frame for an unexpectedly null value; verify initialization and nullable inputs before changing code."
        "indexoutofboundsexception" in normalized || "arrayindexoutofboundsexception" in normalized ->
            "Check the linked collection access against its current length and validate its input index."
        "unresolved reference" in normalized || "cannot find symbol" in normalized ->
            "Check the highlighted identifier, its import and the dependency that defines it."
        "type mismatch" in normalized || "incompatible types" in normalized ->
            "Compare the declared type with the supplied value; inspect the highlighted expression before changing it."
        "expecting " in normalized || "syntax error" in normalized || "unexpected token" in normalized ->
            "Inspect the highlighted token and preceding line for a missing delimiter or invalid syntax."
        "duplicate class" in normalized || "duplicate symbol" in normalized ->
            "Compare declared dependencies and duplicate source declarations before removing anything."
        "could not resolve" in normalized || "could not find" in normalized && "dependency" in normalized ->
            "Inspect dependency coordinates and repository availability; avoid changing versions until the cause is known."
        "429" in normalized && ("http" in normalized || "rate limit" in normalized || "status code" in normalized) ->
            "The service may be throttling requests. Wait before retrying; check provider or repository limits."
        Regex("""(?:http(?: status)?|status code)\s*[:=]?\s*401\b""").containsMatchIn(normalized) || "unauthorized" in normalized || "invalid api key" in normalized ->
            "Review the selected connection and its credential in Settings. Do not paste a key into chat."
        Regex("""(?:http(?: status)?|status code)\s*[:=]?\s*403\b""").containsMatchIn(normalized) || "forbidden" in normalized || "permission denied" in normalized ->
            "Check the selected workspace or provider permissions; do not disable security controls to proceed."
        "timed out" in normalized || "timeout" in normalized || "unable to resolve host" in normalized ->
            "Check connectivity and service availability. Retry only after confirming the previous operation did not complete."
        else -> null
    }
}

@Composable
internal fun BuildProblems(diagnostics: List<BuildDiagnostic>, onOpen: (BuildDiagnostic) -> Unit) {
    if (diagnostics.isEmpty()) return
    val issues = remember(diagnostics) { diagnostics.distinctBy { it.copy(rawLine = "") }.sortedBy { it.severity } }
    var showAll by remember(issues) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Problems · " + issues.size, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (issues.size > 3) TextButton({ showAll = true }) { Text("View all") }
    }
    issues.take(3).forEach { ProblemRow(it, onOpen) }
    if (showAll) AlertDialog(onDismissRequest = { showAll = false },
        title = { Text("Build problems") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 500.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(issues) { problem ->
                    ProblemRow(problem) { showAll = false; onOpen(it) }
                }
            }
        },
        confirmButton = { TextButton({ showAll = false }) { Text("Close") } })
}

@Composable
private fun ProblemRow(issue: BuildDiagnostic, onOpen: (BuildDiagnostic) -> Unit) {
    val error = issue.severity == BuildDiagnosticSeverity.ERROR
    val advice = remember(issue.message) { diagnosticAdvice(issue.message) }
    var expanded by remember(issue) { mutableStateOf(false) }
    val location = issue.path + ":" + issue.line + (issue.column?.let { ":" + it } ?: "")
    Surface(onClick = { onOpen(issue) }, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag("build-problem-" + location),
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(issue.severity.name.lowercase().replaceFirstChar { it.uppercase() } + " · " + location,
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(issue.message, maxLines = if (expanded) 12 else 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium)
            if (advice != null) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide suggested check" else "Suggested check") }
                if (expanded) Text(advice, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
