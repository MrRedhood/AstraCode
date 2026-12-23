package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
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
import com.astracode.connectors.AiComparisonTestEvidence

internal data class ComparedReply(
    val label: String,
    val response: String,
    val patches: List<String>,
    val responseClipped: Boolean,
    val testEvidence: AiComparisonTestEvidence? = null,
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
internal fun ComparisonReviewDialog(replies: List<ComparedReply>,
                                    testPair: ((Int,Int,String,String)->Unit)? = null,close: () -> Unit) {
    if (replies.size < 2) return
    var left by remember(replies) { mutableIntStateOf(0) }
    var right by remember(replies) { mutableIntStateOf(1) }
    var patches by remember(replies) { mutableStateOf(false) }
    var tests by remember(replies) { mutableStateOf(false) }
    var base by remember(replies) { mutableStateOf("") }
    var test by remember(replies) { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.86f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Review comparison", style = MaterialTheme.typography.titleLarge)
                Text(if(replies.none { it.testEvidence!=null }) "Model replies are independent proposals. No patches were applied or tests run by this comparison."
                    else "No patches were applied to the source project. Recorded test results are isolated worktree observations.",
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!patches && !tests, { patches = false; tests=false }, { Text("Responses") })
                    FilterChip(patches, { patches = true; tests=false }, { Text("Proposed patches") })
                    FilterChip(tests, { patches=false; tests=true }, { Text("Test results") })
                }
                if(tests) {
                    val a=replies[left].testEvidence; val b=replies[right].testEvidence
                    if(a!=null && b!=null) Text(
                        if(a.baseCommit==b.baseCommit && a.commandSha256==b.commandSha256 && a.observedAt==b.observedAt)
                            "Same paired test run · one baseline"
                        else "Different test runs or input fingerprints; not directly comparable.",
                        style=MaterialTheme.typography.bodySmall)
                    if(testPair!=null) {
                        val eligible=listOf(replies[left],replies[right]).all { it.patches.size==1 && !it.responseClipped }
                        Note("Both replies need one complete small Git text diff. Tests run from this clean local HEAD in fresh worktrees, not an OS sandbox. Review code and trusted commands.")
                        OutlinedTextField(base,{base=it.take(64)},label={Text("Full local HEAD hash")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(test,{test=it.take(800)},label={Text("Trusted test command")},maxLines=2,modifier=Modifier.fillMaxWidth())
                        OutlinedButton({testPair(left,right,base.trim(),test)},enabled=eligible && base.isNotBlank() && test.isNotBlank()) {
                            Text("Review paired isolated tests")
                        }
                        if(!eligible) Note("Selected replies do not both have a single complete diff.")
                    } else Note("Open a private project, enable terminal tools and leave Plan mode to test.")
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    ComparisonSide(replies, left, right, patches, tests, { left = it }, Modifier.weight(1f).fillMaxHeight())
                    ComparisonSide(replies, right, left, patches, tests, { right = it }, Modifier.weight(1f).fillMaxHeight())
                }
                TextButton(close) { Text("Close review") }
            }
        }
    }
}

@Composable
private fun ComparisonSide(
    replies: List<ComparedReply>, index: Int, other: Int, patches: Boolean, tests: Boolean,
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
            key(index, patches, tests) {
                SelectionContainer {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (tests) {
                            val evidence=reply.testEvidence
                            if(evidence==null) Text("No locally verified test result for this proposal.")
                            else {
                                fun label(code:String)=when(code) {
                                    "0" -> "Passed · exit 0"
                                    "1" -> "Failed · exit 1"
                                    "REJECTED" -> "Patch did not apply safely"
                                    else -> "Indeterminate · exit $code"
                                }
                                Text(label(evidence.candidateExit),style=MaterialTheme.typography.titleSmall)
                                Text("Baseline: "+label(evidence.baselineExit.toString()))
                                Text("Base "+evidence.baseCommit.take(12))
                                Text("Patch SHA-256 "+evidence.patchSha256.take(16))
                                Text("Test SHA-256 "+evidence.commandSha256.take(16))
                                Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(evidence.observedAt)))
                            }
                        } else if (patches) {
                            if (reply.patches.isEmpty()) Text("No complete diff block found in this preview.")
                            else reply.patches.forEachIndexed { i, patch ->
                                Text("Patch " + (i + 1), style = MaterialTheme.typography.labelMedium)
                                Text(patch, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        } else Text(reply.response.ifBlank { "No visible text in this preview." },
                            style = MaterialTheme.typography.bodySmall)
                        if (!tests && reply.responseClipped) Text("Preview limited to 18,000 characters. Open the full chat reply.")
                    }
                }
            }
        }
    }
}
