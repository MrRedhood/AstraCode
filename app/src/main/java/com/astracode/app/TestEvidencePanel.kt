package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

private data class LoadedTestEvidence(val report:LocalTestReport,val path:String?)
private data class EvidenceSourceReceipt(val candidate:TestSourceCandidate,val digest:String,val line:Int,val excerpt:String)
private data class TestRerunEvidence(val target:String,val okay:Boolean,val output:String,val reportNotice:String)
private fun WorkspaceStorage.reportInventoryStamp():Map<String,Pair<Long,java.time.Instant>>{
    val entries=requireNotNull(chatSnapshot(this)){"Could not verify complete project inventory before test execution"}
    return entries.filterKeys{isAiWorkspaceTextFile(it)&&!isSigningMaterial(it)}
        .mapValues{(_,entry)->entry.sizeBytes to entry.modifiedAt}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Bench.testEvidencePanel(access:ChatAccess){
    if(!access.privateProject){XStudioCard("Test evidence","Use a private project to map source and rerun tests.",Icons.Outlined.FactCheck){
        Note("Report evidence is local. A private workspace is needed for checked source navigation.")
    };return}
    val station=this
    var localPath by remember(run.workspace){mutableStateOf("")}
    var discovery by remember(run.workspace){mutableStateOf<ReportDiscovery?>(null)}
    var loaded by remember(run.workspace){mutableStateOf<LoadedTestEvidence?>(null)}
    var filter by remember(run.workspace){mutableStateOf("All")}
    var query by remember(run.workspace){mutableStateOf("")}
    var limit by remember{mutableIntStateOf(40)}
    var selectedIndex by remember(run.workspace){mutableStateOf<Int?>(null)}
    var candidates by remember(run.workspace){mutableStateOf<List<TestSourceCandidate>>(emptyList())}
    var selectedCandidate by remember(run.workspace){mutableStateOf<TestSourceCandidate?>(null)}
    var sourceReceipt by remember(run.workspace){mutableStateOf<EvidenceSourceReceipt?>(null)}
    var rerun by remember(run.workspace){mutableStateOf<TestRerunEvidence?>(null)}
    var history by remember(run.workspace){mutableStateOf<List<TestEvidenceSnapshot>>(emptyList())}
    var historyReady by remember(run.workspace){mutableStateOf(false)}
    var historyError by remember(run.workspace){mutableStateOf("")}
    var compareDigest by remember(run.workspace){mutableStateOf<String?>(null)}
    var importBusy by remember{mutableStateOf(false)}
    var importMessage by remember{mutableStateOf("")}
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    fun clearSelection(){selectedIndex=null;candidates=emptyList();selectedCandidate=null;sourceReceipt=null}
    fun accept(report:LocalTestReport,path:String?){
        loaded=LoadedTestEvidence(report,path);clearSelection();limit=40;compareDigest=null
    }
    LaunchedEffect(run.workspace){
        try{history=withContext(Dispatchers.IO){decodeTestEvidenceHistory(run.records.read(testEvidenceHistorySlot))};historyReady=true}
        catch(e:CancellationException){throw e}catch(_:Exception){historyError="Saved report history could not be read. Existing records were not overwritten.";historyReady=false}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&!importBusy)scope.launch{
            importBusy=true;importMessage=""
            try{
                val report=readPickedTestReport(uri){requireNotNull(context.contentResolver.openInputStream(uri))}
                accept(report,null);rerun=null;importMessage="Opened selected JUnit XML from your document picker."
            }catch(e:CancellationException){throw e}catch(e:Exception){importMessage=cleaned(e.message.orEmpty()).take(200).ifBlank{"Report could not be imported"}}
            finally{importBusy=false}
        }
    }
    XStudioCard("Test reports & triage","Observed JUnit XML results, source links and reviewed reruns",Icons.Outlined.FactCheck){
        Note("Load a saved UTF-8 JUnit XML report (Gradle, compatible pytest/Node reporters, or Android test output). Counts are derived from actual testcase entries, not suite counters. Reports may be stale; an imported report is not proof that tests just ran.")
        task("Find local test report files"){
            authorize(ChatTool.READ,"Find saved XML reports in standard build/test-results and Android connected test output directories")
            discovery=withContext(Dispatchers.IO){discoverTestReports(storage)}
            val result=requireNotNull(discovery)
            "Found "+result.files.size+" eligible XML files"+if(result.capped)" (bounded discovery)" else ""
        }
        discovery?.let{result->
            if(result.files.isEmpty())Note("No reports found under supported report directories. Enter a custom project-relative path or choose a document.")
            result.files.take(20).forEach{file->
                Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    TextButton({localPath=file.path},enabled=idle,modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.fillMaxWidth()){Text(file.path,style=MaterialTheme.typography.bodySmall);Text(file.bytes.toString()+" bytes",style=MaterialTheme.typography.labelSmall)}
                    }
                }
            }
            if(result.files.size>20||result.capped)Note("Recent 20 candidates shown. Enter an exact XML path for other reports.")
        }
        OutlinedTextField(localPath,{localPath=it.take(500)},label={Text("Project-relative XML report")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("test-evidence-report-path"))
        task("Open saved test report",localPath.isNotBlank()&&!importBusy){
            val path=testEvidenceFilePath(localPath.trim())
            authorize(ChatTool.READ,"Read the selected JUnit XML report: "+path)
            val report=withContext(Dispatchers.IO){loadLocalTestReport(storage,path)}
            accept(report,path);rerun=null
            "Parsed "+report.cases.size+" actual testcase entries. Digest "+report.digest.take(12)
        }
        if(com.astracode.connectors.AstraOfflineNetwork.enabled)Note("AstraOffline: choose a built-in Android local document provider. Third-party or cloud documents are blocked.")
        button("Choose XML document",!importBusy){picker.launch(arrayOf("application/xml","text/xml","*/*"))}
        if(importBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(importMessage.isNotBlank())Note(importMessage)
    }
    val opened=loaded?:return
    val report=opened.report
    XStudioCard("Reported results","Observed cases in the selected XML · "+report.digest.take(12),Icons.Outlined.Assessment){
        val counts=remember(report){report.counts}
        TestCaseOutcome.entries.chunked(2).forEach{pair->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                pair.forEach{outcome->
                    val tint=when(outcome){TestCaseOutcome.PASSED->MaterialTheme.colorScheme.primaryContainer;TestCaseOutcome.FAILED,TestCaseOutcome.ERROR->MaterialTheme.colorScheme.errorContainer;TestCaseOutcome.SKIPPED->MaterialTheme.colorScheme.tertiaryContainer}
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(12.dp),color=tint){
                        Column(Modifier.padding(12.dp)){Text(counts[outcome].toString(),style=MaterialTheme.typography.headlineSmall);Text(outcome.title,style=MaterialTheme.typography.labelMedium)}
                    }
                }
            }
        }
        if(report.cases.isEmpty())Note("Empty report: no test outcomes observed.")
        else{
            val passed=counts.getValue(TestCaseOutcome.PASSED)
            LinearProgressIndicator(progress={passed.toFloat()/report.cases.size},modifier=Modifier.fillMaxWidth())
            Text("$passed / ${report.cases.size} reported passing cases",style=MaterialTheme.typography.labelMedium)
        }
        Note("Reported duration ${report.milliseconds} ms across ${report.knownTimeCases} timestamped cases (sum, not wall-clock).")
        if(report.ignoredTimes>0)Note("${report.ignoredTimes} invalid duration values omitted.")
        if(report.curtailedDetails)Note("Some detailed failure text was shortened to the safe display limit.")
        if(report.ambiguousIdentities.isNotEmpty())Note("${report.ambiguousIdentities.size} repeated case identities cannot be compared reliably across reports.")
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            (listOf("All")+TestCaseOutcome.entries.map{it.title}).forEach{name->
                FilterChip(filter==name,{filter=name;limit=40;clearSelection()},{Text(name)},enabled=idle,modifier=Modifier.testTag("test-evidence-filter-"+name.lowercase()))
            }
        }
        OutlinedTextField(query,{query=it.take(140);limit=40;clearSelection()},label={Text("Find test class, name or suite")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth())
        val filtered=remember(report,query,filter){
            report.cases.withIndex().filter{(_,row)->(filter=="All"||row.outcome.title==filter)&&
                (row.label.contains(query,true)||row.suite.contains(query,true))}
        }
        Text("${filtered.size} matching cases · showing ${minOf(limit,filtered.size)}",style=MaterialTheme.typography.labelSmall)
        filtered.take(limit).forEach{(index,row)->
            Surface(onClick={selectedIndex=index;candidates=emptyList();selectedCandidate=null;sourceReceipt=null},enabled=idle,
                modifier=Modifier.fillMaxWidth().testTag("test-evidence-case-"+index),shape=RoundedCornerShape(12.dp),
                color=if(selectedIndex==index)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface){
                Row(Modifier.padding(10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                    val icon=when(row.outcome){TestCaseOutcome.PASSED->Icons.Outlined.CheckCircle;TestCaseOutcome.FAILED,TestCaseOutcome.ERROR->Icons.Outlined.ErrorOutline;TestCaseOutcome.SKIPPED->Icons.Outlined.RemoveCircleOutline}
                    Icon(icon,row.outcome.title,tint=if(row.outcome in setOf(TestCaseOutcome.FAILED,TestCaseOutcome.ERROR))MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)){Text(row.label,style=MaterialTheme.typography.titleSmall,maxLines=2);Text(row.suite,style=MaterialTheme.typography.bodySmall,maxLines=1)}
                    Text(row.milliseconds?.let{"$it ms"}?:"—",style=MaterialTheme.typography.labelSmall)
                }
            }
        }
        if(filtered.size>limit&&limit<160)TextButton({limit=(limit+40).coerceAtMost(160)}){Text("Show next 40")}
        if(filtered.size>160&&limit==160)Note("Use the search/filter to view more case results without loading a huge mobile list.")
    }
    selectedIndex?.let{index->report.cases.getOrNull(index)}?.let{row->
        XStudioCard("Selected testcase",row.outcome.title,Icons.Outlined.BugReport){
            Text(row.label,style=MaterialTheme.typography.titleMedium)
            if(row.message.isNotBlank())SelectionContainer{Text(row.message)}
            if(row.detail.isNotBlank())SelectionContainer{Text(row.detail,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            if(row.fileHint!=null)Note("Reported file: "+row.fileHint.takeLast(160))
            task("Find matching saved test source"){
                authorize(ChatTool.READ,"Match this report's test class/file and stack hints against saved project paths; report-provided external paths are not opened")
                val inventory=withContext(Dispatchers.IO){requireNotNull(chatSnapshot(storage)){"Could not inspect project inventory"}}
                candidates=withContext(Dispatchers.Default){testReportSources(row,inventory.keys)}
                selectedCandidate=candidates.singleOrNull();sourceReceipt=null
                "Found "+candidates.size+" candidate saved source paths. Confirm a match; the report may refer to older code."
            }
            if(candidates.isEmpty())Note("No matched source yet. Report paths never authorize opening other files.")
            candidates.forEach{candidate->
                Surface(onClick={selectedCandidate=candidate;sourceReceipt=null},enabled=idle,shape=RoundedCornerShape(10.dp),
                    color=if(selectedCandidate==candidate)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest){
                    Column(Modifier.fillMaxWidth().padding(9.dp)){
                        Text(candidate.path,style=MaterialTheme.typography.titleSmall)
                        Text(candidate.reason,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            selectedCandidate?.let{candidate->
                task("Inspect source location"){
                    authorize(ChatTool.READ,"Inspect the selected saved source "+candidate.path)
                    val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,candidate.path)){"Source missing or protected"}}
                    val line=testEvidenceSourceLine(row,candidate,source)
                    val lines=source.lines()
                    val from=maxOf(0,line-4);val to=minOf(lines.size,line+3)
                    val excerpt=(from until to).joinToString("\n"){i->(if(i+1==line)"▶ " else "  ")+(i+1)+": "+lines[i].take(200)}
                    sourceReceipt=EvidenceSourceReceipt(candidate,contentId(source.toByteArray()),line,excerpt)
                    "Loaded a fresh saved excerpt. Reported line is a candidate from report evidence, not proof this is the exact source revision."
                }
            }
            sourceReceipt?.let{receipt->
                Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    SelectionContainer{Text(receipt.excerpt,Modifier.fillMaxWidth().padding(10.dp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                }
                TextButton({
                    scope.launch{
                        if(ChatTool.READ !in run.enabled()){station.report="Project read is disabled.";return@launch}
                        val current=withContext(Dispatchers.IO){runCatching{projectText(run.storage,receipt.candidate.path)}.getOrNull()}
                        if(current!=null&&contentId(current.toByteArray())==receipt.digest)access.jump?.invoke(receipt.candidate.path,receipt.line)
                        else this@testEvidencePanel.report="Saved source changed; inspect it again before navigation."
                    }
                },enabled=idle&&access.jump!=null){Text("Open verified current source")}
                task("Review and rerun matched test target"){
                    check(!dirty()&&!pending){"Save editor drafts and recover pending work first"}
                    require(ChatTool.TERMINAL in enabled())
                    authorize(ChatTool.READ,"Verify selected test source and local build configuration")
                    val path=receipt.candidate.path
                    val targetContext=withContext(Dispatchers.IO){loadTestTargetContext(storage,path)}
                    check(contentId(targetContext.getValue(path).toByteArray())==receipt.digest){"Source changed; inspect again"}
                    val (target,script)=withContext(Dispatchers.Default){reportRerunTarget(path,targetContext)}
                    val before=withContext(Dispatchers.IO){storage.reportInventoryStamp()}
                    check(gate.review("Run matched local test target?",target.framework+" · "+target.name+"\n"+script+
                        "\nRuns the recognized class/file target, not necessarily one method. Local test code may modify files or interact with an authorized emulator. Gradle uses a pinned cached offline runtime. Disconnect external networking for untrusted project code.","Run target"))
                    check(!dirty()&&withContext(Dispatchers.IO){loadTestTargetContext(storage,path)==targetContext&&storage.reportInventoryStamp()==before}){"Project sources changed during review; inspect and approve again"}
                    val actual=command(script,privateOutput=true)
                    var reportNotice="No project-relative report selected; load the fresh result manually if available."
                    opened.path?.let{reportPath->
                        val currentReport=withContext(Dispatchers.IO){
                            try{loadLocalTestReport(storage,reportPath)}catch(e:CancellationException){throw e}catch(_:Exception){null}
                        }
                        reportNotice=when{
                            currentReport==null->"Report was not readable after the command; no fresh report evidence."
                            currentReport.digest==opened.report.digest->"Selected report bytes are unchanged. Exit status alone is not fresh report evidence."
                            else->{accept(currentReport,reportPath);"New report digest observed: "+currentReport.digest.take(12)+" · "+currentReport.cases.size+" actual testcase entries."}
                        }
                    }
                    rerun=TestRerunEvidence(target.name,actual.ok,cleaned(actual.text).takeLast(3600),reportNotice)
                    check(actual.ok){"Matched test command failed; inspect actual local output below."}
                    "Command completed successfully. "+reportNotice
                }
            }
        }
    }
    rerun?.let{result->
        XStudioCard("Actual rerun result",result.target,Icons.Outlined.Terminal){
            Text(if(result.okay)"Command exited successfully" else "Command failed",color=if(result.okay)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            Note(result.reportNotice)
            if(result.output.isNotBlank())SelectionContainer{Text(result.output,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
        }
    }
    XStudioCard("Local test history","Compare up to four selected report observations",Icons.Outlined.History){
        Note("Encrypted history retains only hashed case identities, outcomes, observed durations, digest and capture time. No test labels, failure text, stack trace, report contents or credentials are retained. Identical report bytes are not added twice.")
        if(historyError.isNotBlank())Note(historyError)
        task("Save current report summary",historyReady&&history.none{it.digest==report.digest}){
            val observed=report
            check(gate.review("Save local test outcome summary?",observed.cases.size.toString()+" observed testcase entries · "+observed.digest.take(12)+
                "\nStore hashed identities, outcomes and durations only.","Save summary"))
            history=withContext(Dispatchers.IO){
                val old=decodeTestEvidenceHistory(records.read(testEvidenceHistorySlot))
                val stamp=maxOf(System.currentTimeMillis(),(old.maxOfOrNull{it.capturedAt}?:0L)+1)
                val next=appendTestEvidenceHistory(old,TestEvidenceSnapshot.from(observed,stamp))
                records.save(testEvidenceHistorySlot,encodeTestEvidenceHistory(next))
                decodeTestEvidenceHistory(records.read(testEvidenceHistorySlot))
            }
            "Stored a metadata-only local report observation."
        }
        history.forEach{snapshot->
            Surface(onClick={compareDigest=snapshot.digest},enabled=idle&&snapshot.digest!=report.digest,shape=RoundedCornerShape(10.dp),color=if(compareDigest==snapshot.digest)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface){
                Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(DateFormat.getDateTimeInstance().format(Date(snapshot.capturedAt)),style=MaterialTheme.typography.titleSmall)
                        Text(snapshot.digest.take(12)+" · "+snapshot.total+" cases",style=MaterialTheme.typography.bodySmall)
                    }
                    Text(if(snapshot.digest==report.digest)"Current" else "Compare",style=MaterialTheme.typography.labelMedium)
                }
            }
        }
        val previous=history.firstOrNull{it.digest==compareDigest&&it.digest!=report.digest}?:history.firstOrNull{it.digest!=report.digest}
        if(previous!=null){
            val snapshot=remember(report){TestEvidenceSnapshot.from(report,maxOf(1L,System.currentTimeMillis()))}
            val delta=remember(previous,snapshot){compareTestEvidence(previous,snapshot)}
            Text("Compared with "+previous.digest.take(12),style=MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                listOf("Regressed" to delta.regressions.size,"Recovered" to delta.recovered.size,"Other changed" to delta.changed.size).forEach{pair->
                    Surface(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),color=if(pair.first=="Regressed")MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer){
                        Column(Modifier.padding(8.dp)){Text(pair.second.toString(),style=MaterialTheme.typography.titleLarge);Text(pair.first,style=MaterialTheme.typography.labelSmall)}
                    }
                }
            }
            Note("New unique tests: ${delta.new} · previous unique tests absent: ${delta.missing} · repeated identities omitted from comparisons: ${(previous.ambiguous+snapshot.ambiguous).size}")
            val labels=remember(report){report.cases.filter{it.identity !in report.ambiguousIdentities}.associate{it.identity to it.label}}
            (delta.regressions+delta.recovered+delta.changed).take(60).forEach{change->
                ListItem(headlineContent={Text(labels[change.identity]?:change.identity.take(10))},supportingContent={Text("${change.before?.title} → ${change.after?.title}")})
            }
            Note("Changes are comparisons of observed report entries only; they do not establish the cause or prove test freshness.")
        }else Note("Save one report and load a different report to compare outcomes.")
        task("Delete local test history",historyReady&&history.isNotEmpty()||historyError.isNotBlank()){
            check(gate.review("Delete saved report summaries?","Only the encrypted local test outcome metadata will be removed. Project source and XML reports remain unchanged.","Delete summaries"))
            withContext(Dispatchers.IO){records.save(testEvidenceHistorySlot,emptyMap());check(records.read(testEvidenceHistorySlot).isEmpty())}
            history=emptyList();compareDigest=null;historyReady=true;historyError=""
            "Removed local test report summaries."
        }
    }
}
