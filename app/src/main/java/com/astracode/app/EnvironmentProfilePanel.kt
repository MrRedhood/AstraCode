package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun EnvironmentProfilePanel(run: DevelopmentRun,owner: CoroutineScope) {
    var opened by remember(run.workspace) { mutableStateOf(false) }
    var loaded by remember(run.workspace) { mutableStateOf(false) }
    var selected by remember(run.workspace) { mutableStateOf(FlagEnvironment.DEVELOPMENT) }
    var values by remember(run.workspace) { mutableStateOf<Map<FlagEnvironment,String>>(emptyMap()) }
    var refs by remember(run.workspace) { mutableStateOf<Map<FlagEnvironment,String>>(emptyMap()) }
    var previous by remember(run.workspace) { mutableStateOf<String?>(null) }
    var previousActive by remember(run.workspace) { mutableStateOf<String?>(null) }
    var result by remember(run.workspace) { mutableStateOf("") }
    val idle=run.loaded && !run.active && !run.pending
    OutlinedButton({opened=!opened},Modifier.fillMaxWidth()) { Text("Project environment configuration") }
    if(!opened) return
    Note("Save private per-project Development, Staging and Production profiles. Only ASTRA_CFG_ non-secret values are exported into mission and recorded build commands; tools and their logs may see these values. Secret references are names only, never stored secret values. They are not included in AI commands or automatic builds.")
    OutlinedButton({
        run.launch(owner,"Load environment profiles") {
            val settings=benchSettings
            val existing=EnvironmentProfiles.read(settings)
            selected=existing.active
            values=existing.profiles.mapValues { (_,config) -> config.values.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" } }
            refs=existing.profiles.mapValues { (_,config) -> config.references.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" } }
            previous=settings[ENV_PROFILE_KEY]; previousActive=settings[ENV_ACTIVE_KEY]
            loaded=true
            result="Loaded ${existing.active.name} active profile."
        }
    },enabled=idle) { Text("Load environment profiles") }
    if(result.isNotBlank()) Note(result)
    if(!loaded) return
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FlagEnvironment.entries.forEach { environment ->
            FilterChip(selected==environment,{selected=environment},{Text(environment.name)},enabled=idle)
        }
    }
    OutlinedTextField(values[selected].orEmpty(),{values=values+(selected to it.take(20000))},
        label={Text("Non-secret NAME=value lines")},placeholder={Text("ASTRA_CFG_API_ORIGIN=https://example.org")},
        modifier=Modifier.fillMaxWidth(),maxLines=6,enabled=idle)
    OutlinedTextField(refs[selected].orEmpty(),{refs=refs+(selected to it.take(4000))},
        label={Text("Secret reference TARGET=SOURCE names")},placeholder={Text("ASTRA_SECRET_API=ASTRA_SECRET_LOCAL_API")},
        modifier=Modifier.fillMaxWidth(),maxLines=5,enabled=idle)
    Note("Save activates the selected environment for compatible builds. Reference values must already exist in the command process environment; missing references stop the private run. Nothing is retrieved from a cloud vault.")
    OutlinedButton({
        val valueRows=values
        val refRows=refs
        val active=selected
        run.launch(owner,"Save project environment profiles") {
            val snapshot=EnvironmentProfiles(FlagEnvironment.entries.associateWith { env ->
                EnvironmentConfig(parseEnvironmentRows(valueRows[env].orEmpty()),parseEnvironmentRows(refRows[env].orEmpty()))
            },active)
            snapshot.validate()
            require(benchSettings[ENV_PROFILE_KEY]==previous && benchSettings[ENV_ACTIVE_KEY]==previousActive) {
                "Environment settings changed; load them again."
            }
            val encoded=snapshot.encode()
            configureBench(mapOf(ENV_PROFILE_KEY to encoded,ENV_ACTIVE_KEY to snapshot.active.name))
            previous=encoded; previousActive=snapshot.active.name
            result="Saved and activated ${snapshot.active.name}. Compatible mission and recorded build commands receive non-secret values only."
        }
    },enabled=idle) { Text("Save and activate selected environment") }
    OutlinedButton({
        run.launch(owner,"Private environment build and test") {
            val saved=EnvironmentProfiles.read(benchSettings)
            val configuration=saved.selected()
            require(configuration.references.isNotEmpty()) { "No secret references configured in the saved active profile." }
            require(build.isNotBlank() && tests.isNotBlank()) { "Set trusted build and test commands first." }
            val commandScript=envScript(benchSettings)+"set +x\nset -e\n"+configuration.privateReferencesScript()+
                build+"\n"+tests
            check(gate.review("Run trusted build and tests with secret references?",
                "Saved environment: ${saved.active.name}\nReferenced names only: ${configuration.references.keys.joinToString()}\n"+
                    "Build command:\n"+cleaned(build)+"\nTest command:\n"+cleaned(tests)+
                    "\nAny executed project code can read inherited secrets and may write or transmit them. Run only trusted code; command output is private and not added to model context.",
                "Run privately"))
            val outcome=command(commandScript,privateOutput=true)
            check(outcome.ok) { "Private build/test stopped or failed. Check that references exist and trusted commands are valid. Output was not saved to AI history." }
            result="Private build/test command exited successfully. Test count and artifacts were not verified."
        }
    },enabled=idle && previous!=null) { Text("Review private build/test with saved references") }
}
