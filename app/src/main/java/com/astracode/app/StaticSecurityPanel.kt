package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun StaticSecurityPanel(run: DevelopmentRun,owner: CoroutineScope) {
    var opened by remember(run.workspace) { mutableStateOf(false) }
    var report by remember(run.workspace) { mutableStateOf("") }
    val idle=run.loaded && !run.active && !run.pending
    OutlinedButton({opened=!opened},Modifier.fillMaxWidth()) { Text("Static source security review") }
    if(!opened) return
    Note("Offline, bounded lexical rule scan of eligible saved Android XML/Kotlin/Java, Python and JavaScript/TypeScript source. Reports rule, path and line, not source bodies or secrets. Findings are review signals, not proof of exploitable vulnerabilities; comments can match and dynamic flows, binary code, generated sources, dependency vulnerabilities and excluded files are not covered.")
    OutlinedButton({
        run.launch(owner,"Static security review") {
            report=withContext(Dispatchers.IO) {
                val sources=projectSources(storage)
                val audit=scanStaticSecurity(sources)
                val output=buildString {
                    appendLine("${audit.files} supported files inspected · ${sources.size} eligible text sources supplied")
                    appendLine("Observed eligible source SHA-256 · "+sourceFingerprint(sources))
                    appendLine("High priority · "+audit.findings.count { it.risk==SecurityRisk.HIGH_PRIORITY }+
                        " · Review · "+audit.findings.count { it.risk==SecurityRisk.REVIEW })
                    if(audit.truncated) appendLine("Scanner limits reached; result is partial.")
                    if(audit.findings.isEmpty()) appendLine("No matching rule in scanned data. This does not establish security.")
                    audit.findings.take(40).forEach { finding ->
                        appendLine("${finding.risk.name} · ${finding.rule} · ${finding.path}:${finding.line}")
                        appendLine("  ${finding.note}")
                    }
                    if(audit.findings.size>40) appendLine("Showing first 40 by priority; totals include bounded findings.")
                    appendLine("Review sources: Android security risks/checklist, OWASP SQL Injection Prevention, Python security considerations.")
                }.take(28000)
                records.save("static-security-evidence",mapOf("at" to System.currentTimeMillis().toString(),"report" to output))
                output
            }
        }
    },enabled=idle) { Text("Scan local source risks") }
    OutlinedButton({
        run.launch(owner,"Load static security evidence") {
            val saved=withContext(Dispatchers.IO) { records.read("static-security-evidence") }
            val timestamp=saved["at"]?.toLongOrNull() ?: error("No completed static review.")
            report=java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp))+"\nHistorical evidence; rerun after edits.\n"+saved["report"].orEmpty()
        }
    },enabled=idle) { Text("Show last source review") }
    if(report.isNotBlank()) {
        SelectionContainer { Text(report,Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall) }
        TextButton({report=""}) { Text("Hide report") }
    }
    OutlinedButton({
        run.launch(owner,"Clear static review evidence") {
            withContext(Dispatchers.IO) { records.save("static-security-evidence",emptyMap()) }
            report=""
        }
    },enabled=idle) { Text("Clear saved security review") }
}
