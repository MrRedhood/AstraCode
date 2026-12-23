package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

private suspend fun migrationWrapperJarDigest(root:File):String {
    val jar=File(root,"gradle/wrapper/gradle-wrapper.jar")
    require(jar.isFile && jar.canonicalFile==jar.absoluteFile && jar.length() in 1..2*1024*1024L) { "No supported local Gradle Wrapper JAR." }
    return jar.inputStream().use { digestStream(it) }
}

@Composable
internal fun GradleMigrationPanel(run:DevelopmentRun,owner:CoroutineScope) {
    var opened by rememberSaveable(run.workspace){mutableStateOf(false)}
    var mode by rememberSaveable(run.workspace){mutableStateOf("Plugin")}
    var plugin by rememberSaveable(run.workspace){mutableStateOf("com.android.application")}
    var version by rememberSaveable(run.workspace){mutableStateOf("")}
    var catalog by rememberSaveable(run.workspace){mutableStateOf("gradle/libs.versions.toml")}
    var keyName by rememberSaveable(run.workspace){mutableStateOf("agp")}
    var checksum by rememberSaveable(run.workspace){mutableStateOf("")}
    var jarExpected by rememberSaveable(run.workspace){mutableStateOf("")}
    var actualJar by remember(run.workspace){mutableStateOf("")}
    var feedback by remember(run.workspace){mutableStateOf("")}
    ActionRow("Gradle and plugin migration","Reviewed exact version updates, catalog and verified Wrapper distribution",{opened=!opened})
    if(!opened)return
    val idle=run.loaded && !run.active && !run.pending
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        listOf("Plugin","Catalog","Wrapper").forEach { item -> FilterChip(mode==item,{mode=item;feedback=""},{Text(item)},enabled=idle) }
    }
    @Composable fun input(value:String,label:String,limit:Int,change:(String)->Unit) {
        OutlinedTextField(value,{change(it.take(limit))},label={Text(label)},singleLine=true,enabled=idle)
    }
    input(version,"Target fixed version",90){version=it;checksum=""}
    when(mode) {
        "Plugin" -> {
            input(plugin,"Exact Gradle plugin ID",160){plugin=it}
            Note("Updates existing fixed literal versions in recognized plugins blocks, including Kotlin DSL shorthand where supported. Inherited or catalog versions require the corresponding mode. Review official AGP/Kotlin/framework compatibility first; no automatic latest-version guess.")
        }
        "Catalog" -> {
            input(catalog,"Version catalog path",180){catalog=it}
            input(keyName,"Exact [versions] key",80){keyName=it}
            Note("Changes one fixed literal version; every plugin/library referencing this key may be affected. Rich or computed versions remain manual.")
        }
        else -> {
            input(checksum,"Official target distribution SHA-256",64){checksum=it}
            input(jarExpected,"Published current Wrapper JAR SHA-256",64){jarExpected=it}
            if(actualJar.isNotBlank())Note("Current local JAR SHA-256: $actualJar")
            Note("Match the current JAR against Gradle's independently published checksums and use the official distribution checksum. The existing Wrapper JAR/scripts are not regenerated or executed by preview. See https://gradle.org/release-checksums/")
            OutlinedButton({
                run.launch(owner,"Inspect current Wrapper JAR") {
                    actualJar=withContext(Dispatchers.IO){migrationWrapperJarDigest(projectRoot())}
                }
            },enabled=idle){Text("Read current JAR checksum")}
            OutlinedButton({
                val chosen=version
                run.launch(owner,"Fetch official Gradle distribution checksum") {
                    val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,"gradle/wrapper/gradle-wrapper.properties"))}
                    val url=wrapperChecksumEndpoint(chosen,officialWrapperType(source))
                    require(ChatTool.WEB in enabled()) { "Enable Web access to fetch the official checksum, or paste it manually." }
                    check(gate.review("Fetch public Gradle checksum?",url+"\nNo project or credential data is sent.","Fetch checksum"))
                    val (status,body)=requestJson(url)
                    val value=body.trim()
                    require(status==200 && value.matches(Regex("[a-fA-F0-9]{64}"))) { "Official checksum not available. Paste a verified value manually." }
                    checksum=value.lowercase()
                }
            },enabled=idle && version.matches(Regex("\\d+(?:\\.\\d+){1,3}"))){Text("Fetch official distribution checksum")}
        }
    }
    Button({
        val selectedMode=mode;val target=version;val id=plugin;val catalogPath=catalog;val key=keyName
        val expectedJar=jarExpected;val distributionHash=checksum
        run.launch(owner,"Preview project migration") {
            check(!dirty() && !pending) { "Save open drafts and resolve pending changes first." }
            val changes=when(selectedMode) {
                "Plugin" -> withContext(Dispatchers.IO){previewGradlePluginMigration(projectSources(storage),id,target)}
                "Catalog" -> withContext(Dispatchers.IO){listOf(previewCatalogVersionMigration(catalogPath,requireNotNull(projectText(storage,catalogPath)),key,target))}
                else -> withContext(Dispatchers.IO){
                    require(expectedJar.matches(Regex("[a-fA-F0-9]{64}")) && migrationWrapperJarDigest(projectRoot()).equals(expectedJar,true)) {
                        "Current Wrapper JAR does not match the independently supplied expected checksum; no migration drafted."
                    }
                    listOf(previewWrapperDistributionMigration(requireNotNull(projectText(storage,"gradle/wrapper/gradle-wrapper.properties")),target,distributionHash))
                }
            }
            reviewMode=null;preview=changes
            feedback="Review ${changes.size} exact source change(s). Nothing applied or verified yet."
        }
    },enabled=idle && version.isNotBlank() && (mode!="Wrapper" || (checksum.length==64 && jarExpected.length==64))){Text("Preview migration")}
    if(feedback.isNotBlank())Note(feedback)
    OutlinedButton({
        run.launch(owner,"Verify selected project commands") {
            check(!dirty() && !pending && preview.isEmpty()) { "Apply or discard the migration preview and save open drafts first." }
            val buildCommand=envScript(benchSettings)+build
            val testCommand=envScript(benchSettings)+tests
            require(build.isNotBlank() && tests.isNotBlank() && cleaned(buildCommand)==buildCommand && cleaned(testCommand)==testCommand)
            check(gate.review("Run real build and tests?","Trusted project scripts can modify files and download required toolchains/dependencies. Review both commands:\n\n$buildCommand\n\n$testCommand","Run verification"))
            val built=command(buildCommand,privateOutput=true)
            if(!built.ok) { feedback="Build failed; no compatibility claim.\n"+cleaned(built.text).takeLast(1200);error("Migration build failed") }
            val tested=command(testCommand,privateOutput=true)
            feedback=if(tested.ok)"Configured build and tests exited 0. This is command evidence, not complete framework compatibility."
                else "Tests failed; migration not verified.\n"+cleaned(tested.text).takeLast(1200)
            check(tested.ok) { "Migration verification failed" }
        }
    },enabled=idle && run.preview.isEmpty()){Text("Verify configured build and tests")}
}
