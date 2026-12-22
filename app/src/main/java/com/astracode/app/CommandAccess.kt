package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiChangeOperation

internal enum class AccessLevel(val label: String) {
    MODERATE("Moderate"), FULL("Full Access"), CUSTOM("Custom")
}

internal enum class Grant(val label: String) {
    READ("Read files, drafts and logs"), WRITE("Create and edit files"),
    MOVE("Move and rename files"), DELETE("Delete files"), WEB("Search and browse the web"),
    LIBRARY("Save agents and install skills"),
    SANDBOX("Run isolated JavaScript"),
    COMMAND("Run commands and install packages")
}

internal val ChatTool.grant get() = when (this) {
    ChatTool.SEARCH, ChatTool.WEB -> Grant.WEB
    ChatTool.AGENT, ChatTool.DELEGATE, ChatTool.CATALOG, ChatTool.SKILL, ChatTool.FIND, ChatTool.MANIFESTS, ChatTool.INSPECT -> Grant.READ
    ChatTool.SAVE_AGENT, ChatTool.SAVE_SKILL, ChatTool.IMPORT_SKILLS -> Grant.LIBRARY
    ChatTool.RECALL, ChatTool.LIST, ChatTool.READ, ChatTool.EDITOR, ChatTool.BUILD -> Grant.READ
    ChatTool.CREATE, ChatTool.WRITE, ChatTool.REPLACE -> Grant.WRITE
    ChatTool.MOVE -> Grant.MOVE
    ChatTool.DELETE -> Grant.DELETE
    ChatTool.SANDBOX -> Grant.SANDBOX
    ChatTool.TERMINAL, ChatTool.INSTALL -> Grant.COMMAND
}

/** A capability can depend on more than one grant. This is shared by execution and inspection. */
internal val ChatTool.requiredGrants: Set<Grant>
    get() = if (this == ChatTool.IMPORT_SKILLS) setOf(grant, Grant.WEB) else setOf(grant)

internal enum class ToolAvailability(val label: String) {
    Disabled("Disabled"), Approval("Asks for permission"), Allowed("Allowed by project rules")
}

internal fun toolAvailability(
    tool: ChatTool, enabled: Set<ChatTool>, permissions: ChatPermissions, trustedRecipe: Boolean = true,
): ToolAvailability = when {
    tool !in enabled -> ToolAvailability.Disabled
    !trustedRecipe || !permissions.automatic(tool) -> ToolAvailability.Approval
    else -> ToolAvailability.Allowed
}

internal data class ChatPermissions(
    val level: AccessLevel = AccessLevel.MODERATE,
    val grants: Set<Grant> = emptySet(),
) {
    fun automatic(grant: Grant) = level == AccessLevel.FULL || level == AccessLevel.CUSTOM && grant in grants

    fun automatic(tool: ChatTool) = tool.requiredGrants.all { automatic(it) }

    fun canApply(changes: List<AiChangeOperation>) = changes.isNotEmpty() && changes.all {
        automatic(if (it == AiChangeOperation.DELETE) Grant.DELETE else Grant.WRITE)
    }

    fun save(prefs: SharedPreferences, workspace: String) {
        prefs.edit().putString("access-level-$workspace", level.name)
            .putStringSet("access-grants-$workspace", grants.map { it.name }.toSet()).apply()
    }

    companion object {
        fun read(prefs: SharedPreferences, workspace: String): ChatPermissions {
            val level = prefs.getString("access-level-$workspace", null)
            val names = prefs.getStringSet("access-grants-$workspace", null).orEmpty()
            return ChatPermissions(AccessLevel.entries.find { it.name == level } ?: AccessLevel.MODERATE,
                Grant.entries.filter { it.name in names }.toSet())
        }
    }
}

@Composable
internal fun PermissionDialog(current: ChatPermissions, close: () -> Unit, save: (ChatPermissions) -> Unit) {
    var pending by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest = close, title = { Text("AI permissions") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Note("Applies to all models in this project until you change it. Tool results go back to the active model automatically.")
            AccessLevel.entries.forEach { level ->
                Row(Modifier.fillMaxWidth().clickable { pending = pending.copy(level = level) }
                    .testTag("access-${level.name}"), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(level == pending.level, null, Modifier.padding(12.dp))
                    Text(level.label)
                }
            }
            when (pending.level) {
                AccessLevel.MODERATE -> Note("Ask before each tool action and before applying a file plan.")
                AccessLevel.FULL -> Note("Trust this project. Allow all tools and apply plans automatically, including file deletion and commands. Only select this for a trusted workspace.")
                AccessLevel.CUSTOM -> {
                    Note("Turn on automatic approval for each tool group. Other enabled tools ask first.")
                    Grant.entries.forEach { grant ->
                        val selected = grant in pending.grants
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(grant.label, Modifier.weight(1f))
                            Switch(selected, { checked ->
                                pending = pending.copy(grants = if (checked) pending.grants + grant else pending.grants - grant)
                            }, Modifier.testTag("grant-${grant.name}"))
                        }
                    }
                }
            }
            if (pending.automatic(Grant.COMMAND)) {
                Text("Commands can read, change or delete any file the app can access and use the network, even when other switches are off.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = { TextButton({ save(pending) }) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

// Retain hand-picked allowlists. Projects that enabled every 0.5 tool inherit the expanded menu.
internal fun availableTools(prefs: SharedPreferences, workspace: String, options: List<ChatTool>): Set<ChatTool> {
    val key = "chat-tools-$workspace"
    val saved = prefs.getStringSet(key,null)
    val legacy = ChatTool.entries.dropWhile { it != ChatTool.SEARCH }.filter { it != ChatTool.INSTALL && it != ChatTool.SANDBOX }
    val allPrevious = saved != null && !prefs.getBoolean("$key-v2",false) && legacy.all { it.name in saved }
    return options.filter { tool ->
        (saved == null || tool.name in saved || (allPrevious && tool.ordinal < ChatTool.SEARCH.ordinal)) &&
            (tool.grant != Grant.COMMAND || prefs.contains("access-level-$workspace") ||
                !prefs.getBoolean("chat-shell-disabled",false))
    }.toSet()
}
