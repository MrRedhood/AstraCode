package com.astracode.app.ui.drawer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.app.Note

private data class Topic(val title: String, val action: DrawerAction, val button: String, val instructions: String)

private val topics = listOf(
    Topic("Start a project", DrawerAction.CreateWorkspace, "New project",
        "Choose Android for a Kotlin app, Web for a static site, C++ for CMake or Node.js for npm. The files go in a new private folder. Choose Empty for your own layout."),
    Topic("Build an APK", DrawerAction.Toolchains, "Toolchains",
        "Connect Termux and enable external commands as shown in Toolchains. Install the Python bridge, JDK 17, Android tools and a compatible Android SDK with platform 36. Save your edits and choose Build → Debug APK. Export the result before clearing the cache."),
    Topic("Switch models", DrawerAction.Chat, "Chat",
        "Tap the model above a chat or type /models. Search for a provider, CLI command or recent model. Connect a key for API access and choose a model or enter its ID. Switching keeps the draft and shares recent messages with the new provider when you send. To keep unsent text after restarting the app, enable Recover drafts in History. Turn it off to clear saved drafts for this project."),
    Topic("Use Antigravity", DrawerAction.Agents, "Agents & accounts",
        "Connect Termux first. For Debian, install Linux in Toolchains and enable Debian in Agents. Install Debian, then Antigravity. Complete Google sign-in in the CLI. Switch account signs out the current account before a new login. In chat, pick Antigravity under Models."),
    Topic("Coordinate agents", DrawerAction.Agents, "Agents & accounts",
        "Team in chat compares independent replies. To edit files, add API workers and choose Plan a workspace change. The planner schedules tasks by dependency. Pause stops new tasks from starting. Enable Save progress in Team before starting. Return to Task and select Resume for unfinished work or Review to reopen a finished proposal. Keep the same team, settings and files. Inspect the combined changes before applying them."),
    Topic("Add extensions", DrawerAction.Extensions, "Extensions & skills",
        "Import a snippets file or a snippet VSIX for the editor. Inspect a SKILL.md before enabling it. Chat → Attach → Skills lets you select up to three instructions for just this project. For executable extensions, install code-server and copy the project to Termux. To bring an edit back, open the saved original in AstraCode, choose Review edits and inspect the change. Only existing UTF-8 text files up to 32 KiB with unchanged originals are eligible. Normal autosave applies."),
    Topic("Preview a site", DrawerAction.Preview, "Preview",
        "Open an HTML file relative to your project. Save edits to refresh the preview. Scripts are optional. The preview loads local assets and blocks network requests."),
    Topic("Recover a file", DrawerAction.Recovery, "File recovery",
        "Restore a deleted workspace item at its original location or enter a different path. Choose another destination if a file already exists there."),
)

@Composable
internal fun WorkspaceGuide(onDismiss: () -> Unit, open: (DrawerAction) -> Unit) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var selected by remember { mutableStateOf<Topic?>(null) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(selected?.title ?: "AstraCode $version") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val article = selected
                if (article == null) {
                    Note("What’s new")
                    Text("Project starters, phone builds, chat teams and shared skills.", style = MaterialTheme.typography.bodyMedium)
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    topics.forEach { topic ->
                        TextButton({ selected = topic }, Modifier.fillMaxWidth()) {
                            Text(topic.title, Modifier.fillMaxWidth())
                        }
                    }
                } else {
                    Text(article.instructions)
                }
            }
        },
        confirmButton = {
            selected?.let { topic ->
                TextButton({ onDismiss(); open(topic.action) }) { Text(topic.button) }
            }
        },
        dismissButton = { TextButton({ if (selected == null) onDismiss() else selected = null }) {
            Text(if (selected == null) "Close" else "Topics")
        } })
}
