package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ProjectFlagPanel(run: DevelopmentRun, owner: CoroutineScope) {
    var opened by remember(run.workspace) { mutableStateOf(false) }
    var loaded by remember(run.workspace) { mutableStateOf(false) }
    var baseline by remember(run.workspace) { mutableStateOf<String?>(null) }
    var draft by remember(run.workspace) { mutableStateOf(ProjectFlags()) }
    var name by remember(run.workspace) { mutableStateOf("") }
    var result by remember(run.workspace) { mutableStateOf("") }
    val idle=run.loaded && !run.active && !run.pending
    OutlinedButton({opened=!opened},Modifier.fillMaxWidth()) { Text("Project feature flags") }
    if (!opened) return
    Note("Manage compile-time flags for supported Kotlin, JavaScript (ES modules) and Python projects. Each environment has independent booleans. Generated module is real project source; the app must import and use it, then rebuild. No remote feature service, API key or internet. Removing a flag used by source can break callers, so prefer switching it off and test changes.")
    OutlinedButton({
        run.launch(owner,"Load project flags") {
            val raw=withContext(Dispatchers.IO) { projectText(storage,FLAG_MANIFEST) }
            val value=raw?.let { ProjectFlags.decode(it) } ?: ProjectFlags()
            baseline=raw
            draft=value
            name=""
            loaded=true
            result=if(raw==null) "No managed flag manifest; make a new one." else "Loaded saved flag manifest."
        }
    },enabled=idle) { Text("Load saved flags") }
    if(result.isNotBlank()) Note(result)
    if(!loaded) return
    if (baseline == null) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            FlagLanguage.entries.forEach { language ->
                FilterChip(draft.language==language,{
                    draft=draft.copy(language=language,output=when(language) {
                        FlagLanguage.KOTLIN -> "app/src/main/java/astraflags/AstraFlags.kt"
                        FlagLanguage.JAVASCRIPT -> "AstraFlags.js"
                        FlagLanguage.PYTHON -> "AstraFlags.py"
                    })
                },{Text(language.name)},enabled=idle)
            }
        }
        OutlinedTextField(draft.output,{draft=draft.copy(output=it.take(240))},label={Text("Generated source path")},enabled=idle,
            modifier=Modifier.fillMaxWidth(),singleLine=true)
        if(draft.language==FlagLanguage.KOTLIN) OutlinedTextField(draft.kotlinPackage,{draft=draft.copy(kotlinPackage=it.take(120))},
            label={Text("Kotlin package")},enabled=idle,modifier=Modifier.fillMaxWidth(),singleLine=true)
    } else Note("Managed source · ${draft.output}")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FlagEnvironment.entries.forEach { env ->
            FilterChip(draft.environment==env,{draft=draft.copy(environment=env)},{Text(env.name)},enabled=idle)
        }
    }
    OutlinedTextField(name,{name=it.take(50).uppercase(java.util.Locale.ROOT)},label={Text("New flag · uppercase name")},enabled=idle,singleLine=true)
    OutlinedButton({
        draft=draft.copy(flags=draft.flags+(name to FlagValues()))
        name=""
    },enabled=idle && validFlagName(name) && name !in draft.flags && draft.flags.size<50) { Text("Add feature flag") }
    draft.flags.toSortedMap().forEach { (flag,values) ->
        Text(flag,style=MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
            FlagEnvironment.entries.forEach { env ->
                Checkbox(values.enabled(env),{
                    draft=draft.copy(flags=draft.flags+(flag to values.toggle(env)))
                },enabled=idle)
                Text(env.name.take(4))
            }
            TextButton({draft=draft.copy(flags=draft.flags-flag)},enabled=idle) { Text("Remove") }
        }
    }
    OutlinedButton({
        val next=draft
        val expected=baseline
        run.launch(owner,"Apply feature flag configuration") {
            val changes=withContext(Dispatchers.IO) {
                val current=projectText(storage,FLAG_MANIFEST)
                require(current==expected) { "Flag manifest changed. Load it again before applying." }
                val source=projectText(storage,next.output)
                flagRevisions(current,source,next)
            }
            if(changes.isEmpty()) {
                result="No flag changes needed."
                return@launch
            }
            val diff=changes.joinToString("\n\n") { it.diff() }
            require(diff.length<=24000) { "Flag diff too large for review; reduce the change." }
            check(gate.review("Apply project feature flags?",diff+"\nGenerated source requires a rebuild; no remote deployment.","Apply"))
            checkpoint()
            applyBatch(changes,false)
            baseline=next.encode()
            result="Applied ${next.environment.name} flag values to ${next.output}. Build and test your project to verify callers."
        }
    },enabled=idle) { Text("Review & apply selected environment") }
    Note(when(draft.language) {
        FlagLanguage.KOTLIN -> "Use ${draft.kotlinPackage}.AstraFlags.enabled(\"NEW_HOME\") or AstraFlags.FLAG_NEW_HOME."
        FlagLanguage.JAVASCRIPT -> "Import { flagEnabled } from your generated module; flagEnabled('NEW_HOME')."
        FlagLanguage.PYTHON -> "from AstraFlags import flag_enabled; flag_enabled('NEW_HOME')."
    })
}
