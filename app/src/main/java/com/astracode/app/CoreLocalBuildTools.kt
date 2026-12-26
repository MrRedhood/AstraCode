package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope

/**
 * The ordinary Build and Toolchains screens own these essential local workflows.
 * They share the same permissioned execution, saved configurations and result journal
 * as before; no separate workstation, agent mission or advanced directory is opened.
 */
@Composable
internal fun CoreLocalBuildTools(run:DevelopmentRun,owner:CoroutineScope,access:ChatAccess,
    toolchain:Boolean,onRecovery:()->Unit) {
    CoreFrameworkInitializer(run,owner,access)
    var expanded by remember(run.workspace,toolchain){mutableStateOf(false)}
    val b=remember(run,toolchain){Bench(run,owner)}
    val saved=run.benchSettings.filterKeys{it in pocketToolKeys}
    var staged by remember(run.workspace,saved){mutableStateOf(saved)}
    var sdkExpanded by remember(run.workspace){mutableStateOf(false)}
    if(toolchain){
        OutlinedButton({sdkExpanded=!sdkExpanded},enabled=!run.active&&!run.pending,
            shape=MaterialTheme.shapes.large,
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
                .semantics{stateDescription=if(sdkExpanded)"Expanded" else "Collapsed"}
                .testTag("core-toolchain-sdk")){
            Icon(Icons.Outlined.Build,null,Modifier.size(20.dp))
            Text(if(sdkExpanded)"Hide Android SDK 36 manager" else "Android SDK 36 manager",
                Modifier.weight(1f).padding(horizontal=10.dp),style=MaterialTheme.typography.titleSmall)
            Icon(if(sdkExpanded)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
        }
        if(sdkExpanded&&!run.pending){
            b.pocketSdkPanel({path->staged=staged+("sdk" to path)},showTransfer=false)
        }
        if(staged!=saved){
            Note("Selected tool locations are a draft until saved. They will be checked before use.")
            b.task("Save selected local tool paths"){
                configureBench(staged)
                "Saved tool locations for this project. Verify readiness before building."
            }
        }
    }
    val title=if(toolchain)"Offline toolchains" else "Offline builds and tests"
    OutlinedButton({expanded=!expanded},enabled=!run.active,shape=MaterialTheme.shapes.large,
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
            .semantics{stateDescription=if(expanded)"Expanded" else "Collapsed"}
            .testTag(if(toolchain)"core-toolchain-offline" else "core-build-offline")){
        Icon(if(toolchain)Icons.Outlined.Terminal else Icons.Outlined.Build,null,Modifier.size(20.dp))
        Text(if(expanded)"Hide "+title.lowercase() else title,Modifier.weight(1f).padding(horizontal=10.dp),
            style=MaterialTheme.typography.titleSmall)
        Icon(if(expanded)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
    }
    if(!expanded&&!sdkExpanded)return
    if(run.pending){
        Note("Recover interrupted changes before running another task.")
        OutlinedButton(onRecovery,enabled=!run.active){Text("Open project recovery")}
        return
    }
    if(run.active){
        BlueprintActivityStrip(true,"Local task in progress")
        if(!toolchain)TextButton(run::cancel){Text("Stop local task")}
    }
    if(toolchain){
        if(expanded){
            b.pocketToolchainPanel(staged,{path->staged=staged+("gradle" to path)},
                {path->staged=staged+("sdk" to path)},includeSdk=false)
            b.offlinePackPanel()
        }
    }else{
        b.pocketOfflineBuildPanel(saved)
        var diagnostics by remember(run.workspace){mutableStateOf("")}
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilterChip(diagnostics=="tests",{diagnostics=if(diagnostics=="tests")"" else "tests"},{Text("Test reports")},enabled=!run.active)
            FilterChip(diagnostics=="problems",{diagnostics=if(diagnostics=="problems")"" else "problems"},{Text("Problems")},enabled=!run.active)
        }
        if(diagnostics=="tests")b.testEvidencePanel(access)
        if(diagnostics=="problems")b.workspaceProblemsPanel(access)
    }
    if(b.report.isNotBlank()){
        SectionHeading("Local task result")
        Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,shape=MaterialTheme.shapes.medium){
            SelectionContainer{
                Text(b.report,Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState()).padding(10.dp),
                    style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
