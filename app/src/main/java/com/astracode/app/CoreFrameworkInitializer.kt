package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Same reviewed external generator formerly offered by the optional Runtime panel.
 * The displayed plan is an evidence snapshot, never an authorization to run.
 */
internal suspend fun DevelopmentRun.initializeFrameworkStarter(
    profile: DevProfile,
    settings: Map<String,String>,
    expectedPlan: FrameworkStarterGuard? = null,
): String {
    require(profile == DevProfile.FLUTTER || profile == DevProfile.REACT)
    val starterRoot = projectRoot()
    val files = storage as FileManagementSystem
    check(!dirty() && !pending) { "Save drafts and finish interrupted changes before initialization." }
    check(ChatTool.TERMINAL in enabled()) { "Enable Terminal access in chat tools before initialization." }
    AstraOfflineNetwork.requireOnline()
    val guard = withContext(Dispatchers.IO) { frameworkStarterGuard(files, profile) }
        ?: error("Choose an empty private project or an unchanged matching Android framework plan.")
    check(expectedPlan == null || guard == expectedPlan) {
        "Project plan changed before approval; reopen Build or Toolchains and review again."
    }
    val cmd = if (profile == DevProfile.FLUTTER) "flutter create --project-name astrademo ." else
        "npx @react-native-community/cli init AstraDemo --directory . --pm npm"
    val retained = if (guard.expected.isEmpty()) "" else
        "\nThis folder contains only the original generated project plan and optional default ignore file. The generator may update the generated README or ignore file. No other file is approved for overwrite."
    check(gate.review("Generate from external tooling?", cmd +
        "\nDownloads and runs packages in this folder. Review the command; compatible tools are required." + retained, "Generate")) {
        "Framework initialization declined. No generator ran."
    }
    check(!dirty() && !pending && ChatTool.TERMINAL in enabled() && projectRoot() == starterRoot &&
        withContext(Dispatchers.IO) { frameworkStarterGuard(files, profile) } == guard) {
        "Project, permissions or framework plan changed during approval; review again."
    }
    // Recheck exact canonical cwd and guarded inventory in the actual terminal
    // process as well, after any additional command permission prompt.
    val response = commandOnline(envScript(settings) + "test \"\$(pwd -P)\" = " +
        shellQuote(starterRoot.canonicalPath) + " || exit 29\n" + guard.shellPrelude() + cmd)
    require(response.ok) { response.text.takeLast(400) }
    return "Framework generator completed · " + profile.title +
        ". Inspect the generated files and install compatible dependencies before building."
}

private data class FrameworkInitializerReadiness(val plan: SelectedFrameworkPlan, val rootReady: Boolean)

/** Reachable directly from ordinary Build and Toolchains; no optional workstation. */
@Composable
internal fun CoreFrameworkInitializer(run: DevelopmentRun, owner: CoroutineScope, access: ChatAccess) {
    val files = run.storage as? FileManagementSystem ?: return
    val readiness by produceState<FrameworkInitializerReadiness?>(null, run.workspace, run.active,
        run.loaded, run.pending, access.directory, access.privateProject) {
        value = withContext(Dispatchers.IO) {
            val selected = runCatching { selectedFrameworkPlan(files) }.getOrNull() ?: return@withContext null
            val correctRoot = access.privateProject && runCatching {
                java.io.File(access.directory).canonicalFile == files.rootDirectory.toFile().canonicalFile
            }.getOrDefault(false)
            FrameworkInitializerReadiness(selected, correctRoot)
        }
    }
    var outcome by remember(run.workspace) { mutableStateOf("") }
    var attempted by remember(run.workspace) { mutableStateOf(false) }
    val current = readiness
    if (current == null && !attempted) return
    SectionHeading("Initialize selected framework")
    if (current != null) {
        val plan = current.plan
        Note(plan.profile.title + " · " + plan.setup.targetLabel)
        val offline = AstraOfflineNetwork.enabled
        val terminalAllowed = ChatTool.TERMINAL in run.enabled()
        val dirty = run.dirty()
        val problem = when {
            plan.guard == null -> "This plan already contains modified or additional files. Review those files; automatic initialization will not overwrite them."
            !current.rootReady -> "Return the terminal to the selected private project root."
            run.pending -> "Finish project recovery before initializing."
            !run.loaded -> "Reading project state…"
            dirty -> "Save drafts and finish current project operations before initializing."
            !terminalAllowed -> "Enable Terminal access in chat tools before initializing."
            offline -> "AstraOffline is on. External framework initialization needs internet; keep working locally or turn it off before reviewing the command."
            else -> "Original planning files verified. Requires a compatible installed " +
                (if (plan.profile == DevProfile.FLUTTER) "Flutter SDK" else "Node.js and npm") +
                ". The reviewed generator may download dependencies; no download starts automatically."
        }
        Note(problem)
        val guard = plan.guard
        OutlinedButton(onClick = {
            if (guard != null) {
                attempted = true
                outcome = ""
                val snapshot = run.benchSettings.toMap()
                run.launchSystem(owner, "Initialize selected framework", AstraSystem.CORE) {
                    try { outcome = initializeFrameworkStarter(plan.profile, snapshot, guard) }
                    catch (cancelled: CancellationException) {
                        outcome = "Framework initialization stopped. Inspect any generated files before retrying."
                        throw cancelled
                    } catch (failure: Exception) {
                        outcome = "Framework initialization stopped: " + cleaned(failure.message ?: "Task failed").take(500)
                        throw failure
                    }
                }
            }
        }, enabled = guard != null && current.rootReady && run.loaded && !run.pending && !run.active && !dirty &&
            terminalAllowed && !offline, modifier = Modifier.testTag("core-framework-initialize")) {
            Text("Initialize selected framework")
        }
    }
    if (attempted) {
        if (run.active && outcome.isBlank()) {
            BlueprintActivityStrip(true, "Framework initialization in progress")
            TextButton(run::cancel) { Text("Stop framework initialization") }
        }
        Text(outcome.ifBlank { run.status }, Modifier.fillMaxWidth().testTag("core-framework-result"),
            style = MaterialTheme.typography.bodySmall)
    }
}
