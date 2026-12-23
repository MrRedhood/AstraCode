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
internal fun LicensePolicyPanel(run: DevelopmentRun, owner: CoroutineScope) {
    var opened by remember(run.workspace) { mutableStateOf(false) }
    var path by remember(run.workspace) { mutableStateOf("astra-sbom.json") }
    var policy by remember(run.workspace) { mutableStateOf(starterLicensePolicy) }
    var report by remember(run.workspace) { mutableStateOf("") }
    val idle = run.loaded && !run.active && !run.pending
    OutlinedButton({ opened = !opened },Modifier.fillMaxWidth()) { Text("Dependency license policy review") }
    if (!opened) return
    Note("Offline review of declared licenses from a saved CycloneDX 1.4–1.7 or SPDX 2.x JSON inventory. The editable starter list is a policy example, not a legal whitelist. A match only means the supplied identifier is on your list. OR alternatives require a choice, AND requires every license, and exceptions/custom/missing licenses require review. No conclusion about legal compliance, distribution obligations, completeness or licenses absent from the inventory.")
    OutlinedTextField(path,{ path = it.take(1000) },label={ Text("License-bearing SBOM path") },enabled=idle,modifier=Modifier.fillMaxWidth(),singleLine=true)
    OutlinedTextField(policy,{ policy=it.take(2000) },label={ Text("Allowed SPDX IDs (comma-separated)") },enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedButton({
        val selectedPath=path
        val selectedPolicy=policy
        run.launch(owner,"Review declared license policy") {
            report = withContext(Dispatchers.IO) {
                val allowed = parseLicensePolicy(selectedPolicy)
                val raw = requireNotNull(projectText(storage,selectedPath)) { "Saved inventory not found." }
                val audit = licenseInventory(raw,allowed)
                buildString {
                    appendLine(audit.inventory + " · " + audit.findings.size + " listed components/packages")
                    appendLine("Inventory SHA-256 · " + contentId(raw.toByteArray()))
                    appendLine("Policy identifiers · " + allowed.sorted().joinToString(", "))
                    LicenseVerdict.entries.forEach { verdict ->
                        appendLine(verdict.name.replace('_',' ') + " · " + audit.findings.count { it.verdict == verdict })
                    }
                    if (audit.findings.isEmpty()) appendLine("No component license evidence: coverage unknown.")
                    val ordered = audit.findings.sortedBy { when(it.verdict) {
                        LicenseVerdict.OUTSIDE_POLICY -> 0; LicenseVerdict.UNKNOWN -> 1
                        LicenseVerdict.ALLOWED_OPTION -> 2; LicenseVerdict.MATCH -> 3
                    } }
                    ordered.take(40).forEach { row -> appendLine("${row.verdict.name} · ${row.component.take(180)}\n  ${row.expression.ifBlank { "(no expression)" }.take(250)} · ${row.evidence}") }
                    if (ordered.size > 40) appendLine("Showing first 40 by review priority; totals include every parsed entry.")
                    appendLine("Inventory completeness and source licensing still need separate verification.")
                }.take(28000)
            }
        }
    },enabled=idle && path.isNotBlank() && policy.isNotBlank()) { Text("Check declared license policy") }
    if (report.isNotBlank()) {
        SelectionContainer { Text(report,Modifier.fillMaxWidth().heightIn(max=250.dp).verticalScroll(rememberScrollState()),
            style=MaterialTheme.typography.bodySmall) }
        TextButton({report=""}) { Text("Clear license report") }
    }
    Note("The SPDX expression specification and CycloneDX license metadata describe the source formats. Review actual license terms for distribution decisions.")
}
