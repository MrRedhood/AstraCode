package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun Bench.deploymentPipelinePage() {
    var name by remember(run.workspace){mutableStateOf("internal-release")}
    var environment by remember(run.workspace){mutableStateOf(FlagEnvironment.DEVELOPMENT)}
    var target by remember(run.workspace){mutableStateOf("")}
    var build by remember(run.workspace){mutableStateOf(cfg["compile"].orEmpty())}
    var test by remember(run.workspace){mutableStateOf(cfg["verify"].orEmpty())}
    var artifact by remember(run.workspace){mutableStateOf(cfg["output"].orEmpty())}
    var deploy by remember(run.workspace){mutableStateOf("")}
    var smoke by remember(run.workspace){mutableStateOf("")}
    var edges by remember(run.workspace){mutableStateOf(defaultDeployEdges)}
    var saved by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var savedReady by remember(run.workspace){mutableStateOf(false)}
    var chosen by remember(run.workspace){mutableStateOf("")}
    var issue by remember(run.workspace){mutableStateOf("")}
    val draft=DeploymentPipeline(name,environment,target,build,test,artifact,deploy,smoke,edges)
    val valid=runCatching{draft.validate()}.isSuccess
    fun load(value:DeploymentPipeline) {
        name=value.name;environment=value.environment;target=value.target;build=value.build;test=value.test;artifact=value.artifact
        deploy=value.deploy;smoke=value.smoke;edges=value.dependencies;issue=""
    }
    LaunchedEffect(run.loaded){if(run.loaded)try {saved=withContext(Dispatchers.IO){run.records.read("deployment-pipelines")};savedReady=true}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){issue="Saved templates unavailable; check private workspace storage."}}
    SectionHeading("Deployment pipeline designer")
    Note("Saved per-workspace build/test/artifact/deploy/smoke pipeline. Configure trusted commands and environment first; no auto-deploy. Build and tests must pass and artifact/source must match before a separate exact external deployment approval. A failed or interrupted deployment may have external effects; no automatic retry or rollback.")
    OutlinedTextField(name,{name=it.take(50)},label={Text("Pipeline name")},singleLine=true,enabled=idle)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        FlagEnvironment.entries.forEach{env->FilterChip(environment==env,{environment=env},{Text(env.name)},enabled=idle)}
    }
    OutlinedTextField(target,{target=it.take(150)},label={Text("Expected deployment target label")},enabled=idle)
    OutlinedTextField(build,{build=it.take(1800)},label={Text("Build command")},enabled=idle)
    OutlinedTextField(test,{test=it.take(1800)},label={Text("Test command")},enabled=idle)
    OutlinedTextField(artifact,{artifact=it.take(240)},label={Text("Fresh artifact project path")},singleLine=true,enabled=idle)
    OutlinedTextField(deploy,{deploy=it.take(1800)},label={Text("External deploy command")},enabled=idle)
    OutlinedTextField(smoke,{smoke=it.take(1800)},label={Text("Verification/smoke command")},enabled=idle)
    WorkflowGraphDesigner(draft.graph(),idle){nodes->
        val proposed=nodes.map{it.after}
        // Graph must retain mandatory safety dependency paths even while other draft fields are incomplete.
        val trial=draft.copy(name="graph",target="graph",build="true",test="true",artifact="build/result.bin",deploy="true",smoke="true",dependencies=proposed)
        if(runCatching{trial.validate()}.isSuccess){edges=proposed;issue=""}
        else issue="Deployment cannot bypass required build, tests, fresh artifact or smoke dependencies."
    }
    TextButton({edges=defaultDeployEdges;issue=""},enabled=idle){Text("Reset required graph")}
    if(issue.isNotBlank())Note(issue)
    if(!valid)Note("Complete a valid pipeline draft before saving or running.")
    if(saved.isNotEmpty()) {
        choices(saved.keys.sorted(),chosen){chosen=it}
        Row {
            TextButton({
                val exact=chosen
                action("Load deployment pipeline draft") {
                    val raw=requireNotNull(saved[exact]);val candidate=DeploymentPipeline.decode(raw)
                    if(gate.review("Replace current pipeline draft?","Load saved "+exact+". No project or deployment changes.","Load draft")) {load(candidate);"Loaded saved pipeline draft."}
                    else "Current draft unchanged."
                }
            },enabled=idle && chosen in saved){Text("Load")}
            TextButton({
                val exact=chosen
                action("Remove deployment pipeline template") {
                    check(gate.review("Remove saved pipeline?","Only workspace template "+exact+" is removed. No external deployment changed.","Remove template"))
                    val next=saved-exact;withContext(Dispatchers.IO){records.save("deployment-pipelines",next)};saved=next;chosen=""
                    "Saved pipeline removed."
                }
            },enabled=idle && chosen in saved){Text("Remove")}
        }
    }
    Row {
        TextButton({
            val exact=draft
            action("Save deployment pipeline template") {
                exact.validate()
                require(exact.name in saved || saved.size<10)
                if(exact.name in saved)check(gate.review("Replace saved pipeline template?",exact.name+" only; no deployment performed.","Replace"))
                val next=saved+(exact.name to exact.encode());withContext(Dispatchers.IO){records.save("deployment-pipelines",next)}
                saved=next;chosen=exact.name
                "Pipeline template saved."
            }
        },enabled=idle && valid && savedReady){Text("Save template")}
        TextButton({
            action("Read last deployment receipt") {
                val receipt=withContext(Dispatchers.IO){records.read("deployment-run")}
                if(receipt.isEmpty())"No pipeline receipt." else JSONObject(receipt).toString(2)
            }
        },enabled=idle){Text("Last receipt")}
    }
    Button({
        val exact=draft
        action("Run reviewed deployment pipeline"){executeDeploymentPipeline(exact)}
    },enabled=idle && valid){Text("Review and run pipeline")}
}
