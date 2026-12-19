package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.security.MessageDigest

/** No command text is kept in preferences. Include the endpoint and directory in every grant. */
internal class CommandAccess(private val prefs: SharedPreferences) {
    val blocked get() = prefs.getBoolean("chat-shell-disabled",false)
    private val grants get() = prefs.getStringSet("chat-shell-allowed",emptySet()).orEmpty()
    val size get() = grants.size

    fun disable(value: Boolean) {
        val edit = prefs.edit().putBoolean("chat-shell-disabled",value)
        if (value) edit.remove("chat-shell-allowed")
        edit.apply()
    }
    fun clear() { prefs.edit().remove("chat-shell-allowed").apply() }

    fun signature(workspace: String, route: String, model: String, endpoint: String, directory: String, script: String): String {
        val text = listOf(workspace,route,model,endpoint,directory,script).joinToString("") { it.length.toString() + ":" + it }
        return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()),android.util.Base64.NO_WRAP)
    }
    fun allowed(signature: String) = !blocked && signature in grants
    fun remember(signature: String) {
        if (!blocked) prefs.edit().putStringSet("chat-shell-allowed",(grants + signature).takeLastSet()).apply()
    }
    private fun Set<String>.takeLastSet() = toList().takeLast(100).toSet()
}

@Composable
internal fun CommandSettings(prefs: SharedPreferences, close: () -> Unit) {
    val policy = remember(prefs) { CommandAccess(prefs) }
    var blocked by remember { mutableStateOf(policy.blocked) }
    var count by remember { mutableIntStateOf(policy.size) }
    AlertDialog(onDismissRequest = close,title = { Text("Command permissions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Note("These settings apply to AI requests in AstraCode chat across all models. Your own terminal input is separate.")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Allow command requests",Modifier.weight(1f))
                    Switch(!blocked,{ enabled ->
                        policy.disable(!enabled)
                        blocked = policy.blocked
                        count = policy.size
                    },Modifier.testTag("chat-command-switch"))
                }
                if (!blocked) {
                    Text("Ask before running",style = MaterialTheme.typography.titleSmall)
                    Note("Allow once runs a command one time. Always allow remembers the exact command for that workspace, folder, provider and model. Commands run with app permissions and can access files and the network. Scripts may change between runs.")
                    TextButton({ policy.clear(); count = 0 },enabled = count > 0) { Text("Forget saved commands ($count)") }
                }
            }
        },confirmButton = { TextButton(close) { Text("Done") } })
}

internal suspend fun ToolGate.command(policy: CommandAccess, signature: String, body: String): Boolean {
    if (policy.blocked) return false
    if (policy.allowed(signature)) return true
    return review("Run in terminal",body,"Allow once", { policy.remember(signature) }) && !policy.blocked
}
