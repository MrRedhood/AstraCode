package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun ResolvedSbomPanel(run:DevelopmentRun,owner:CoroutineScope) {
    var opened by rememberSaveable(run.workspace) { mutableStateOf(false) }
    var module by rememberSaveable(run.workspace) { mutableStateOf("app") }
    var configuration by rememberSaveable(run.workspace) { mutableStateOf("releaseRuntimeClasspath") }
    var report by rememberSaveable(run.workspace) { mutableStateOf("") }
    ActionRow("Resolved dependency SBOM","Inspect one Gradle configuration from actual local dependency resolution",{opened=!opened})
    if(!opened)return
    val idle=run.loaded && !run.pending && !run.active
    OutlinedTextField(module,{module=it.take(60)},label={Text("Gradle module")},singleLine=true,enabled=idle)
    OutlinedTextField(configuration,{configuration=it.take(80)},label={Text("Configuration")},singleLine=true,enabled=idle)
    Note("Uses Gradle's offline dependency report and selected configuration, including supported resolved direct/transitive entries and project dependencies. Dependency cache must be present. Gradle still executes trusted build scripts and may run project code; --offline only limits Gradle dependency resolution. No entire-app SBOM or artifact-content guarantee.")
    Button({
        val selectedModule=module;val selectedConfig=configuration
        run.launch(owner,"Resolve Gradle dependency SBOM") {
            check(!dirty() && !pending) { "Save open drafts and finish pending review first." }
            val root=projectRoot()
            val path="astra-resolved-$selectedModule-$selectedConfig.cdx.json"
            val before=withContext(Dispatchers.IO) {
                require(!storage.exists(path)) { "An SBOM already exists. Move or rename it first." }
                sourceFingerprint(projectSources(storage))
            }
            val script=envScript(benchSettings)+resolvedSbomCommand(selectedModule,selectedConfig,File(root,"gradlew").isFile)
            check(gate.review("Inspect resolved dependencies?",script+"\nOnly run trusted build scripts. A local inventory is proposed, not automatically written.","Run offline report"))
            val result=command(script,privateOutput=true)
            require(result.ok) { "Gradle dependency report failed. Check trusted tooling and offline caches." }
            val inventory=withContext(Dispatchers.Default) { parseResolvedGradleInventory(result.text,selectedModule,selectedConfig) }
            val current=withContext(Dispatchers.IO) { sourceFingerprint(projectSources(storage)) }
            require(before==current) { "Supported project sources changed while resolving dependencies. No inventory generated." }
            val bom=withContext(Dispatchers.Default) { inventory.cycloneDx(selectedModule,selectedConfig,current) }
            require(bom.length<=524288) { "Inventory exceeds the bounded export size." }
            reviewMode=null
            preview=listOf(Revision(path,null,bom))
            report="Observed ${inventory.components.size} unique resolved dependencies and ${inventory.edges.values.sumOf { it.size }} links; ${inventory.constraints} version constraints skipped. Review the new CycloneDX file before saving."
        }
    },enabled=idle && module.matches(Regex("[A-Za-z0-9_-]{1,60}")) && configuration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}"))) {Text("Resolve and preview SBOM")}
    if(report.isNotBlank())Note(report)
}
