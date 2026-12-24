package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.ui.screens.FileOrder

internal data class AstraWorkspaceOptions(
    val tabSpaces: Int = 0,
    val compactMinimap: Boolean = false,
    val miniEditorMascot: Boolean = false,
    val localSyntaxChecks: Boolean = false,
    val explorerSort: FileOrder = FileOrder.DEFAULT,
    val explorerDotfiles: Boolean = true,
    val terminalFont: Int = 14,
    val terminalScrollback: Int = 3_000,
    val terminalQuickKeys: Boolean = true,
    val chatTokens: Boolean = true,
    val parallelComparisonLimit: Int = 3,
    val shareArchitectureMemory: Boolean = false,
    val idleGestures: Boolean = true,
    val mascotAccent: RobotAccent = RobotAccent.Mint,
    val mascotAccessory: RobotAccessory = RobotAccessory.None,
    val idleSequence: List<IdlePoseBeat> = defaultIdlePoseSequence,
    val terminalMascot:Boolean=true,
)

internal class AstraWorkspaceSettings(private val prefs: SharedPreferences, private val workspace: String) {
    private val key = "astra-workspace-ui:$workspace:"
    private val accentKey = "chat-robot-accent-$workspace"
    var options by mutableStateOf(AstraWorkspaceOptions(
        tabSpaces = prefs.getInt(key + "tab",0).takeIf { it in listOf(0,2,4,8) } ?: 0,
        compactMinimap = prefs.getBoolean(key + "compact-minimap",false),
        miniEditorMascot = prefs.getBoolean(key + "mini-editor-mascot",false),
        localSyntaxChecks = prefs.getBoolean(key + "local-syntax",false),
        explorerSort = FileOrder.entries.firstOrNull { it.name == prefs.getString(key + "sort",null) } ?: FileOrder.DEFAULT,
        explorerDotfiles = prefs.getBoolean(key + "dotfiles",true),
        terminalFont = prefs.getInt(key + "font",14).coerceIn(10,24),
        terminalScrollback = prefs.getInt(key + "scrollback",3000).takeIf { it in listOf(1000,3000,5000) } ?: 3000,
        terminalQuickKeys = prefs.getBoolean(key + "keys",true),
        terminalMascot=prefs.getBoolean(key+"terminal-mascot",true),
        chatTokens = prefs.getBoolean(key + "tokens",true),
        parallelComparisonLimit = prefs.getInt(key + "comparison-limit",3).coerceIn(1,3),
        shareArchitectureMemory = prefs.getBoolean(key + "share-architecture",false),
        idleGestures = prefs.getBoolean(key + "idle",true),
        mascotAccent = RobotAccent.read(prefs.getString(accentKey,null)),
        mascotAccessory = RobotAccessory.read(prefs.getString(key + "accessory",null)),
        idleSequence = idlePoseSequenceDecode(prefs.getString(key + "idle-sequence",null)),
    ))
        private set

    fun pocketLowMode()=pocketLowMemoryEnabled(prefs,workspace)
    fun savePocketLowMode(value:Boolean){prefs.edit().putBoolean(pocketLowMemoryPreference(workspace),value).apply()}

    fun save(value: AstraWorkspaceOptions) {
        require(value.tabSpaces in listOf(0,2,4,8) && value.terminalFont in 10..24 &&
            value.terminalScrollback in listOf(1000,3000,5000) && value.parallelComparisonLimit in 1..3)
        prefs.edit().putBoolean(key + "compact-minimap",value.compactMinimap)
            .putBoolean(key + "mini-editor-mascot",value.miniEditorMascot)
            .putBoolean(key + "local-syntax",value.localSyntaxChecks)
            .putInt(key + "tab",value.tabSpaces).putString(key + "sort",value.explorerSort.name)
            .putBoolean(key + "dotfiles",value.explorerDotfiles).putInt(key + "font",value.terminalFont)
            .putInt(key + "scrollback",value.terminalScrollback).putBoolean(key + "keys",value.terminalQuickKeys)
            .putBoolean(key+"terminal-mascot",value.terminalMascot)
            .putBoolean(key + "tokens",value.chatTokens).putBoolean(key + "idle",value.idleGestures)
            .putString(key + "idle-sequence",idlePoseSequenceEncode(value.idleSequence))
            .putString(accentKey,value.mascotAccent.name)
            .putString(key + "accessory",value.mascotAccessory.name)
            .putBoolean(key + "share-architecture",value.shareArchitectureMemory)
            .putInt(key + "comparison-limit",value.parallelComparisonLimit).apply()
        options = value
    }
}

@Composable
internal fun AstraWorkspaceOptionsPanel(settings: AstraWorkspaceSettings, openDesigner: () -> Unit) {
    val options = settings.options
    fun save(value: AstraWorkspaceOptions) = settings.save(value)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Editor", style = MaterialTheme.typography.titleSmall)
        Text("Editor toolbar Tab inserts", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(0,2,4,8).forEach { count ->
                FilterChip(options.tabSpaces == count, { save(options.copy(tabSpaces = count)) },
                    { Text(if (count == 0) "Tab" else "$count spaces") })
            }
        }
        WorkspaceOptionToggle("Local JSON and XML syntax checks", options.localSyntaxChecks, "settings-local-syntax") {
            save(options.copy(localSyntaxChecks = it))
        }
        WorkspaceOptionToggle("Mini AstraBot in editor", options.miniEditorMascot, "settings-mini-editor-mascot") {
            save(options.copy(miniEditorMascot = it))
        }
        WorkspaceOptionToggle("Show minimap on phones", options.compactMinimap, "settings-compact-minimap") {
            save(options.copy(compactMinimap = it))
        }
        Text("File explorer", style = MaterialTheme.typography.titleSmall)
        Text("Default sort", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FileOrder.entries.forEach { sort ->
                FilterChip(options.explorerSort == sort, { save(options.copy(explorerSort = sort)) }, { Text(sort.label) })
            }
        }
        WorkspaceOptionToggle("Show dotfiles in Explorer", options.explorerDotfiles, "settings-dotfiles") {
            save(options.copy(explorerDotfiles = it))
        }
        Text("Terminal", style = MaterialTheme.typography.titleSmall)
        Text("Interactive terminal font: ${options.terminalFont} sp", style = MaterialTheme.typography.bodySmall)
        Row {
            TextButton(enabled = options.terminalFont > 10, onClick = { save(options.copy(terminalFont = options.terminalFont - 1)) }) { Text("Smaller") }
            TextButton(enabled = options.terminalFont < 24, onClick = { save(options.copy(terminalFont = options.terminalFont + 1)) }) { Text("Larger") }
        }
        Text("Scrollback for new sessions", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(1000,3000,5000).forEach { count ->
                FilterChip(options.terminalScrollback == count, { save(options.copy(terminalScrollback = count)) }, { Text("$count lines") })
            }
        }
        WorkspaceOptionToggle("Interactive terminal quick keys", options.terminalQuickKeys, "settings-terminal-keys") {
            save(options.copy(terminalQuickKeys = it))
        }
        WorkspaceOptionToggle("AstraBot in terminal",options.terminalMascot,"settings-terminal-mascot"){save(options.copy(terminalMascot=it))}
        Text("Chat and AstraBot", style = MaterialTheme.typography.titleSmall)
        WorkspaceOptionToggle("Show reply token counts", options.chatTokens, "settings-chat-tokens") { save(options.copy(chatTokens = it)) }
        Text("Parallel requests in model comparisons",style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..3).forEach { limit ->
                FilterChip(options.parallelComparisonLimit == limit,{ save(options.copy(parallelComparisonLimit = limit)) },{ Text(limit.toString()) })
            }
        }
        Note("Battery Saver and low memory use one request at a time.")
        WorkspaceOptionToggle("AstraBot idle gestures", options.idleGestures, "settings-bot-idle") { save(options.copy(idleGestures = it)) }
        BotExperienceSettingsPanel()
        Text("Accessibility and layout", style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = openDesigner) { Text("AstraBot UI Designer") }
    }
}

@Composable
private fun WorkspaceOptionToggle(title: String, checked: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, Modifier.testTag(tag))
    }
}
