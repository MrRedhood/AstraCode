package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun GradleDependencyInsightPanel(run:DevelopmentRun,owner:CoroutineScope) {
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var module by rememberSaveable(run.workspace){mutableStateOf("app")}
    var configuration by rememberSaveable(run.workspace){mutableStateOf("releaseRuntimeClasspath")}
    var artifact by rememberSaveable(run.workspace){mutableStateOf("")}
    var constraintConfiguration by rememberSaveable(run.workspace){mutableStateOf("implementation")}
    var scriptPath by rememberSaveable(run.workspace){mutableStateOf("app/build.gradle.kts")}
    var selectedVersion by rememberSaveable(run.workspace){mutableStateOf("")}
    var evidence by remember(run.workspace){mutableStateOf<DependencyInsightEvidence?>(null)}
    var report by remember(run.workspace){mutableStateOf("")}
    ActionRow("Resolved dependency conflicts","Inspect actual Gradle selection reasons and review a strict transitive constraint",{open=!open})
    if(!open)return
    val idle=run.loaded && !run.pending && !run.active
    @Composable fun input(value:String,label:String,limit:Int,change:(String)->Unit) {
        OutlinedTextField(value,{change(it.take(limit))},label={Text(label)},singleLine=true,enabled=idle)
    }
    input(module,"Module",60){module=it}
    input(configuration,"Resolvable configuration",80){configuration=it}
    input(artifact,"Maven group:artifact",201){artifact=it}
    Note("Runs Gradle dependencyInsight offline using the current cache, with explicit review; Gradle still executes trusted build scripts. It observes why a version was selected or failed, not library compatibility.")
    val valid=runCatching { dependencyInsightCommand(module,configuration,artifact,true) }.isSuccess
    Button({
        val m=module;val config=configuration;val target=artifact
        evidence=null;report="";selectedVersion=""
        run.launch(owner,"Inspect Gradle dependency") {
            check(!dirty() && !pending) { "Save open drafts and resolve pending transactions first." }
            val root=projectRoot()
            val hash=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
            val script=envScript(benchSettings)+dependencyInsightCommand(m,config,target,File(root,"gradlew").isFile)
            check(gate.review("Inspect actual dependency selection?",script+"\nPrivate local output. Only run trusted build scripts.","Inspect"))
            val output=command(script,privateOutput=true)
            require(output.ok) { "Dependency insight failed. Check offline caches and trusted Gradle configuration." }
            val observed=withContext(Dispatchers.Default){parseDependencyInsight(output.text,m,config,target,hash)}
            require(hash==withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}) { "Project sources changed during inspection." }
            evidence=observed
            selectedVersion=observed.selected.singleOrNull().orEmpty()
            scriptPath="$m/build.gradle.kts"
            if(!storage.exists(scriptPath) && storage.exists("$m/build.gradle"))scriptPath="$m/build.gradle"
            report=when {
                !observed.found->"Selected dependency not found in this report."
                observed.unresolved->"Resolution is incomplete, unresolved or ambiguous. Review actual report; no automated constraint proposal."
                observed.conflict->"Observed version selection conflict. Selected ${observed.selected.joinToString()}, requested fixed versions ${observed.requested.joinToString()}."
                else->"No mixed fixed versions observed in this selected configuration."
            }
        }
    },enabled=idle && valid){Text("Inspect resolved dependency")}
    val current=evidence?.takeIf { it.module==module && it.configuration==configuration && it.artifact==artifact }
    if(report.isNotBlank())Note(if(current==null && evidence!=null)"Input changed; run a fresh insight report." else report)
    current?.let { item ->
        if(item.selectionReasons.isNotEmpty())Note(item.selectionReasons.joinToString("\n"))
        SelectionContainer{Text(item.report,Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)}
        if(item.conflict && !item.unresolved && item.observedVersions.isNotEmpty()) {
            Note("Preview a strict constraint only for an already observed version of this transitive dependency. If it already appears in the script, use literal alignment or manual review. Strict versions can create a new resolution failure; rerun dependency insight and your real tests after applying.")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                item.observedVersions.forEach { version -> FilterChip(selectedVersion==version,{selectedVersion=version},{Text(version)},enabled=idle) }
            }
            input(constraintConfiguration,"Constraint configuration",80){constraintConfiguration=it}
            input(scriptPath,"Module Gradle build script",100){scriptPath=it}
            OutlinedButton({
                val m=module;val path=scriptPath;val version=selectedVersion;val config=constraintConfiguration
                run.launch(owner,"Preview strict dependency constraint") {
                    require(path in setOf("$m/build.gradle","$m/build.gradle.kts") && version in item.observedVersions)
                    val revised=withContext(Dispatchers.IO) {
                        require(item.sourceHash==sourceFingerprint(projectSources(storage))) { "Project changed. Inspect again before editing." }
                        previewGradleResolutionConstraint(path,requireNotNull(projectText(storage,path)),config,item.artifact,version)
                    }
                    reviewMode=null
                    preview=listOf(revised)
                    report="Review the proposed source constraint. No code changed or resolution verified yet."
                }
            },enabled=idle && selectedVersion in item.observedVersions){Text("Preview reviewed constraint")}
        }
    }
}
