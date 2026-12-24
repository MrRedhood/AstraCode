package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.platform.LocalContext
import com.astracode.ui.theme.glass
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

internal fun filterBuildProblems(diagnostics:List<BuildDiagnostic>,severity:BuildDiagnosticSeverity?,query:String):List<BuildDiagnostic>{
    val term=query.trim()
    return diagnostics.distinctBy{it.copy(rawLine="")}.filter{issue->
        (severity==null||issue.severity==severity) && (term.isBlank()||
            issue.path.contains(term,true)||issue.message.contains(term,true)||issue.severity.name.contains(term,true))
    }.sortedBy{it.severity}
}

/** User-reviewed copy contains only sanitized parsed evidence; raw compiler output stays local. */
internal fun copyableBuildProblemSummary(issues:List<BuildDiagnostic>):String=
    issues.take(50).joinToString("\n"){issue->
        val path=cleaned(issue.path).take(240)
        val message=cleaned(issue.message).replace(Regex("\\s+")," ").take(350)
        issue.severity.name+" · "+path+":"+issue.line+(issue.column?.let{":"+it}?:"")+" · "+message
    }.take(12000)

@Composable
internal fun BuildProblems(diagnostics: List<BuildDiagnostic>, onOpen: (BuildDiagnostic) -> Unit) {
    if(diagnostics.isEmpty())return
    val issues=remember(diagnostics){filterBuildProblems(diagnostics,null,"")}
    var showAll by remember(issues){mutableStateOf(false)}
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("Problems · "+issues.size,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
        TextButton({showAll=true},modifier=Modifier.testTag("build-problems-open")){Text(if(issues.size>3)"View all" else "Filter")}
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        BuildDiagnosticSeverity.entries.forEach{severity->
            val count=issues.count{it.severity==severity}
            if(count>0)Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
                Row(Modifier.padding(9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    Icon(when(severity){BuildDiagnosticSeverity.ERROR->Icons.Outlined.ErrorOutline;BuildDiagnosticSeverity.WARNING->Icons.Outlined.WarningAmber;BuildDiagnosticSeverity.INFO->Icons.Outlined.Info},
                        null,Modifier.size(16.dp),tint=if(severity==BuildDiagnosticSeverity.ERROR)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                    Text(count.toString()+" "+severity.name.lowercase(),style=MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    issues.take(3).forEach{ProblemRow(it,onOpen)}
    if(showAll)BuildProblemTriageDialog(issues,{showAll=false},{problem->showAll=false;onOpen(problem)})
}

@Composable
private fun BuildProblemTriageDialog(issues:List<BuildDiagnostic>,close:()->Unit,open:(BuildDiagnostic)->Unit){
    val context=LocalContext.current
    var severity by remember{mutableStateOf<BuildDiagnosticSeverity?>(null)}
    var query by remember{mutableStateOf("")}
    var copied by remember{mutableStateOf(false)}
    val matches=remember(issues,severity,query){filterBuildProblems(issues,severity,query)}
    AlertDialog(onDismissRequest=close,title={Text("Build problems")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedTextField(query,{query=it.take(160);copied=false},modifier=Modifier.fillMaxWidth().testTag("build-problems-search"),singleLine=true,
                    label={Text("Path, severity or diagnostic")},leadingIcon={Icon(Icons.Outlined.Search,null)})
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    FilterChip(severity==null,{severity=null;copied=false},{Text("All")},modifier=Modifier.testTag("build-problems-filter-all"))
                    BuildDiagnosticSeverity.entries.forEach{item->FilterChip(severity==item,{severity=item;copied=false},{Text(item.name.lowercase().replaceFirstChar{it.uppercase()})},modifier=Modifier.testTag("build-problems-filter-"+item.name))}
                }
                Text("${matches.size} matching / ${issues.size} parsed",style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("build-problems-count"))
                if(matches.isNotEmpty()){
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=340.dp).testTag("build-problems-results"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        items(matches){problem->ProblemRow(problem,open,tagPrefix="build-filtered-problem-")}
                    }
                    TextButton({
                        val clipboard=context.getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("AstraCode parsed problems",copyableBuildProblemSummary(matches)))
                        copied=clipboard!=null
                    },modifier=Modifier.testTag("build-problems-copy")){Icon(Icons.Outlined.ContentCopy,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp));Text(if(copied)"Copied" else "Copy matching (max 50)")}
                }else Note("No matching parsed diagnostics.")
            }
        },confirmButton={TextButton(close){Text("Close")}})
}

@Composable
private fun ProblemRow(issue: BuildDiagnostic, onOpen: (BuildDiagnostic) -> Unit,tagPrefix:String="build-problem-") {
    val error = issue.severity == BuildDiagnosticSeverity.ERROR
    val advice = remember(issue.message) { diagnosticAdvice(issue.message) }
    var expanded by remember(issue) { mutableStateOf(false) }
    val location = issue.path + ":" + issue.line + (issue.column?.let { ":" + it } ?: "")
    Surface(shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            // Source navigation and the independent advice toggle are distinct hit
            // targets. A tap in the diagnostic text never opens the advice button.
            Column(Modifier.fillMaxWidth().clickable{onOpen(issue)}.testTag(tagPrefix+location)
                .padding(horizontal=12.dp,vertical=10.dp)) {
                Text(issue.severity.name.lowercase().replaceFirstChar{it.uppercase()}+" · "+location,
                    color=if(error)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style=MaterialTheme.typography.labelMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(issue.message,maxLines=if(expanded)12 else 3,overflow=TextOverflow.Ellipsis,
                    style=MaterialTheme.typography.bodyMedium)
            }
            if(advice!=null){
                TextButton(onClick={expanded=!expanded},modifier=Modifier.padding(horizontal=8.dp)){
                    Text(if(expanded)"Hide suggested check" else "Suggested check")
                }
                if(expanded)Text(advice,modifier=Modifier.padding(horizontal=12.dp,vertical=8.dp),style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
