package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineTestToolsPanel(access:ChatAccess){
    var discovered by remember{mutableStateOf<List<LocalTestTarget>>(emptyList())}
    var selected by remember{mutableStateOf<LocalTestTarget?>(null)}
    var failedTest by remember{mutableStateOf<Pair<LocalTestTarget,String>?>(null)}
    var filter by remember{mutableStateOf("")}
    var coverage by remember{mutableStateOf<List<CoverageFile>>(emptyList())}
    var reportText by remember{mutableStateOf("")}
    var reportMessage by remember{mutableStateOf("")}
    var selectedCoverage by remember{mutableStateOf<CoverageFile?>(null)}
    var mutantPath by remember{mutableStateOf("")}
    var mutants by remember{mutableStateOf<List<MutantCandidate>>(emptyList())}
    var mutationSource by remember{mutableStateOf<Pair<String,String>?>(null)}
    var picks by remember{mutableStateOf<Set<MutantCandidate>>(emptySet())}
    var head by remember{mutableStateOf("")}
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var importJob by remember{mutableStateOf<Job?>(null)}
    val selectReport=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&importJob==null)importJob=scope.launch{
            coverage=emptyList();selectedCoverage=null;reportText=""
            try{
                reportText=withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                        val out=java.io.ByteArrayOutputStream();val block=ByteArray(8192)
                        while(true){
                            currentCoroutineContext().ensureActive()
                            val n=input.read(block);if(n<0)break
                            require(out.size()+n<=1_048_576){"Coverage report exceeds 1 MiB"}
                            out.write(block,0,n)
                        }
                        val decoder=Charsets.UTF_8.newDecoder()
                        decoder.decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
                    }
                }
                reportMessage="Loaded local report. Select parse to resolve saved project source paths."
            }catch(e:CancellationException){throw e}catch(e:Exception){reportMessage=cleaned(e.message.orEmpty()).take(150)}
            finally{importJob=null}
        }
    }
    SectionHeading("AstraDebug · Local test explorer")
    Note("Discover conventional saved Gradle, pytest and Node tests. Execute only an exact reviewed target with a compatible installed runtime and dependencies. Gradle uses --offline. Arbitrary project test code can still perform external operations; use offline mode or disconnect for a truly offline test.")
    if(!access.privateProject){Note("Choose a private project to run local tests.");return}
    task("Discover saved test targets"){
        val files=readSources()
        discovered=withContext(Dispatchers.Default){discoverLocalTests(files)};selected=null
        "Found "+discovered.size+" conventional test targets (bounded source scan)."
    }
    OutlinedTextField(filter,{filter=it.take(100)},label={Text("Filter test targets")},singleLine=true,modifier=Modifier.fillMaxWidth())
    discovered.filter{it.path.contains(filter,true)||it.name.contains(filter,true)}.take(20).forEach{target->
        TextButton({selected=target},enabled=idle){Text((if(selected==target)"✓ " else "")+target.framework+" · "+target.name)}
    }
    selected?.let{target->
        SelectionContainer{Note(target.command)}
        task("Review and run selected test"){
            val sources=readSources()
            val exact=resolvedLocalTestCommand(target,sources)
            check(selected==target&&target in withContext(Dispatchers.Default){discoverLocalTests(sources)}){"Test target changed; rescan"}
            require(ChatTool.TERMINAL in enabled())
            check(gate.review("Run selected local test?",target.path+"\n"+exact+"\nTest code executes locally and may modify files or interact with an authorized emulator.","Run"))
            require(readSources()==sources){"Saved sources changed during review"}
            failedTest=null
            val result=command(exact,privateOutput=true)
            if(!result.ok)failedTest=target to cleaned(result.text).take(1800)
            check(result.ok){"Test command failed; inspect local result."}
            "Selected command completed with successful exit: "+target.name+"\nFor exact test counts or coverage import the fresh local test report. Exit success alone does not prove every desired assertion ran.\n"+cleaned(result.text).take(1800)
        }
    }
    failedTest?.let{(target,output)->
        Note("Actual selected test command failed: "+target.name)
        SelectionContainer{Text(output)}
        val link=AstraLink.Test(target.path)
        TextButton({if(astraValidLink(link))access.jump?.invoke(link.path,link.line)},enabled=idle&&astraValidLink(link)&&access.jump!=null){Text("Open test source")}
    }
    SectionHeading("Coverage viewer")
    Note("Import a local LCOV or JaCoCo XML result. Shows measured reported executed/missed lines, not inferred coverage. Report freshness and source version are not independently certified.")
    button("Choose coverage report",importJob==null){selectReport.launch(arrayOf("*/*"))}
    if(reportMessage.isNotBlank())Note(reportMessage)
    task("Parse report and locate project files",reportText.isNotBlank()&&importJob==null){
        val input=reportText;val known=readSources().keys
        coverage=withContext(Dispatchers.Default){if(input.trimStart().startsWith("<"))parseJacocoCoverage(input,known) else parseLcovCoverage(input,known)}
        reportText="";selectedCoverage=null
        "Parsed "+coverage.size+" files, "+coverage.sumOf{it.covered}+" / "+coverage.sumOf{it.lines.size}+" reported lines exercised."
    }
    coverage.take(50).forEach{file->
        TextButton({selectedCoverage=file},enabled=idle){Text(file.reported.takeLast(100)+" · "+file.covered+"/"+file.lines.size)}
    }
    selectedCoverage?.let{file->
        Note(if(file.matches.size==1)file.matches.single() else if(file.matches.isEmpty())"No matching saved file" else "Ambiguous source; choose a candidate manually")
        file.lines.filter{it.hits==0}.take(60).forEach{line->
            TextButton({file.matches.singleOrNull()?.let{access.jump?.invoke(it,line.number)}},
                enabled=idle&&file.matches.size==1&&access.jump!=null){Text("Missed line "+line.number)}
        }
        Note(file.lines.size.toString()+" reported lines; missed display up to 60.")
    }
    SectionHeading("Controlled mutation testing")
    Note("Find literal return-value mutations in a saved production source. Run a baseline and two selected variants in independent detached Git worktrees, with exact patch and trusted test command review. Original files remain unchanged. Results distinguish rejection from a passing mutant; this is not arbitrary AST mutation or a complete mutation score.")
    OutlinedTextField(mutantPath,{mutantPath=it.take(220);mutationSource=null;mutants=emptyList();picks=emptySet()},label={Text("Saved production path")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=idle)
    input("droidMutationCommand","Trusted local test command",800)
    task("Find supported mutations",mutantPath.isNotBlank()){
        val path=mutantPath
        val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
        mutants=withContext(Dispatchers.Default){localMutationCandidates(path,source)}
        mutationSource=path to source;picks=emptySet();head=""
        mutants.size.toString()+" candidate return-value mutations; choose exactly two."
    }
    mutants.forEach{candidate->
        TextButton({picks=if(candidate in picks)picks-candidate else if(picks.size<2)picks+candidate else picks},enabled=idle){
            Text((if(candidate in picks)"✓ " else "")+"Line "+candidate.line+" · "+candidate.summary)
        }
    }
    task("Review clean local HEAD",picks.size==2){
        check(gate.review("Inspect local Git checkpoint?","Read exact HEAD only before mutation review. No network or source changes.","Inspect"))
        val response=command("git rev-parse HEAD",privateOutput=true)
        require(response.ok)
        head=response.text.lineSequence().map(String::trim).firstOrNull{it.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))}?:error("Could not verify local HEAD")
        "Local checkpoint "+head.take(12)
    }
    task("Review and run isolated mutations",picks.size==2&&head.isNotBlank()&&get("droidMutationCommand").isNotBlank()){
        val (path,original)=mutationSource?:error("Rescan source")
        val list=picks.sortedBy{it.line}
        require(list.size==2)
        check(withContext(Dispatchers.IO){projectText(storage,path)==original}){"Source changed; rescan"}
        val left=localMutationPatch(path,original,list[0]);val right=localMutationPatch(path,original,list[1])
        val test=get("droidMutationCommand");val exactHead=head
        val script=comparisonTestScript(exactHead,left,right,test)
        check(gate.review("Run two isolated mutation experiments?","HEAD "+exactHead+"\n"+left.text+"\n"+right.text+"\nTrusted test command:\n"+test+"\nRuns only in fresh Git worktrees. Commands are not a process sandbox; no external services are required by this feature.","Run"))
        val result=command(script,privateOutput=true)
        require(result.ok){"Mutation experiment failed or cleanup required; inspect local repository"}
        val evidence=requireNotNull(parseLocalComparisonTest(result.text,exactHead)){"Incomplete mutation evidence"}
        localMutationSummary(evidence)
    }
}
