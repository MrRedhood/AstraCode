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
        "Open New project and choose Framework, Language and Target device from the dropdowns. Compatible built-in combinations generate an offline starter in a new private folder. Other choices, including custom entries, create a documented blank project; add your own source and compatible toolchain. Choosing a target does not guarantee that this phone can build for it."),
    Topic("Build an APK", DrawerAction.Toolchains, "Toolchains",
        "Open Build → Toolchains. Use Android SDK 36 manager to download and restore pinned Google platform/build-tools archives. For in-app native JDK, AAPT2 and other authenticated packages use the owner-signed Direct Release in the primary Android profile. Standard supports bundled commands and compatible SDK archives, but cannot execute newly downloaded native tools; an explicitly authorized compatible external Termux runtime is another option. Save your edits, then choose Debug APK or Release APK; release uses your project's signing configuration. Offline builds need cached dependencies and compatible tools. Export the result before clearing the cache."),
    Topic("Switch models", DrawerAction.Chat, "Chat",
        "Tap the model above a chat or type /models. Search for a provider, CLI command or recent model. Connect a key for API access and choose a model or enter its ID. Switching keeps the draft and shares recent messages with the new provider when you send. To keep unsent text after restarting the app, enable Recover drafts in History. Turn it off to clear saved drafts for this project."),
    Topic("Use Antigravity", DrawerAction.Agents, "Agents & accounts",
        "Connect Termux first. For Debian, install Linux in Toolchains and enable Debian in Agents. Install Debian, then Antigravity. Complete Google sign-in in the CLI. Switch account signs out the current account before a new login. In chat, pick Antigravity under Models."),
    Topic("Coordinate agents", DrawerAction.Agents, "Agents & accounts",
        "Team in chat compares independent replies. Configure API workers in Settings → Agents. Use the chat Plan mode to review proposed project changes before applying them; ordinary chat file and terminal actions follow the current project permissions. Review the files and command results in chat."),
    Topic("Add extensions", DrawerAction.Extensions, "Extensions & skills",
        "Import snippets or a snippet VSIX under Settings → Plugins. Review a SKILL.md before enabling it. Chat → Attach → Skills lets you select individual instructions or Select all for this project; relevant instructions are prioritized and large selections are listed for the Read skill tool. Executable extension hosting needs a compatible external code-server environment. Review any returned edits before applying them in the editor."),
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
                    Text("Create projects, edit files, use AI chat, run terminal commands and build on supported devices.", style = MaterialTheme.typography.bodyMedium)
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
