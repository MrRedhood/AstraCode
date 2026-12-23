package com.astracode.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.app.storage.EncryptedProjectBackup
import kotlinx.coroutines.*
import java.io.IOException

@Composable
internal fun ProjectBackupControls(run: DevelopmentRun, owner: CoroutineScope) {
    var expanded by remember(run.workspace) { mutableStateOf(false) }
    var chosen by remember(run.workspace) { mutableStateOf<Uri?>(null) }
    var restoring by remember(run.workspace) { mutableStateOf(false) }
    var password by remember(run.workspace) { mutableStateOf("") }
    var repeated by remember(run.workspace) { mutableStateOf("") }
    var folder by remember(run.workspace) { mutableStateOf("restored-project") }
    var result by remember(run.workspace) { mutableStateOf("") }
    var pendingPicker by remember(run.workspace) { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (pendingPicker) { chosen = uri; restoring = false }
        pendingPicker = false
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (pendingPicker) { chosen = uri; restoring = true }
        pendingPicker = false
    }
    val idle = run.loaded && !run.active && !run.pending
    OutlinedButton({ expanded = !expanded }, Modifier.fillMaxWidth(), enabled = !pendingPicker) { Text("Encrypted project backup") }
    if (!expanded) return
    Note("Offline source and asset backup (16 MiB source, 5,000 entries). Excludes Git history, build/dependency caches, signing files, recovery data and machine settings. Chat, account credentials and app settings are not included. New captures omit common credential paths and recognized secret text; detection is not comprehensive. Review private project contents before sharing. Older archives may contain private files; restore only archives you trust. Save current edits and stop other writers first. No internet or AI key needed.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({
            result = ""; chosen = null; password = ""; repeated = ""; pendingPicker = true
            try { create.launch("AstraCode-project.astrabackup") }
            catch (_: Exception) { pendingPicker = false; result = "Could not open the save document picker." }
        }, enabled = idle && !pendingPicker && chosen == null) { Text("Create backup") }
        OutlinedButton({
            result = ""; chosen = null; password = ""; repeated = ""; pendingPicker = true
            try { open.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }
            catch (_: Exception) { pendingPicker = false; result = "Could not open the document picker." }
        }, enabled = idle && !pendingPicker && chosen == null) { Text("Restore backup") }
    }
    if (result.isNotBlank()) Note(result)
    val uri = chosen ?: return
    val clear = { chosen = null; password = ""; repeated = "" }
    LaunchedEffect(idle) { if (!idle) clear() }
    if (!idle) return
    AlertDialog(
        onDismissRequest = clear,
        title = { Text(if (restoring) "Restore encrypted backup" else "Encrypt selected project") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Note(if (restoring) "Authenticated files are restored into a new top-level folder only. Existing files are never intentionally replaced."
                    else "Choose a strong unique passphrase. It is not saved and cannot be recovered. The selected document provider receives encrypted bytes only. A failed operation can leave an incomplete document; use a new file.")
                OutlinedTextField(password, { password = it.take(256) }, label = { Text("Backup passphrase") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                if (!restoring) OutlinedTextField(repeated, { repeated = it.take(256) },
                    label = { Text("Repeat passphrase") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                else OutlinedTextField(folder, { folder = it.take(100) }, label = { Text("New folder") }, singleLine = true)
            }
        },
        confirmButton = {
            val validFolder = folder.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && folder != "." && folder != ".."
            TextButton({
                val secret = password
                val target = folder
                val restore = restoring
                clear()
                run.launch(owner, if (restore) "Restore encrypted project" else "Create encrypted project backup") {
                    result = withContext(Dispatchers.IO) {
                        checkResources()
                        val secretChars = secret.toCharArray()
                        val context = coroutineContext
                        try {
                            val resolver = app.contentResolver
                            if (restore) {
                                val bundle = resolver.openInputStream(uri)?.use(EncryptedProjectBackup::readBundle)
                                    ?: throw IOException("Cannot read selected backup document.")
                                val files = EncryptedProjectBackup.restore(storage, bundle, secretChars, target) { context.ensureActive() }
                                "Restored ${files.size} verified files into $target. Open that new project folder to use them."
                            } else {
                                val backup = EncryptedProjectBackup.create(storage, secretChars) { context.ensureActive() }
                                context.ensureActive()
                                resolver.openOutputStream(uri, "wt")?.use { it.write(backup.encrypted) }
                                    ?: throw IOException("Cannot write selected backup document.")
                                val verified = resolver.openInputStream(uri)?.use(EncryptedProjectBackup::readBundle)
                                    ?: throw IOException("Document written, but read-back verification was unavailable.")
                                require(verified.contentEquals(backup.encrypted)) { "Backup read-back failed. Do not rely on this document." }
                                "Verified encrypted backup: ${backup.files} files; ${backup.skipped} excluded entries."
                            }
                        } finally { secretChars.fill('\u0000') }
                    }
                }
            }, enabled = password.length >= 12 && (if (restoring) validFolder else password == repeated)) {
                Text(if (restoring) "Authenticate & restore" else "Encrypt & verify")
            }
        },
        dismissButton = { TextButton(clear) { Text("Cancel") } }
    )
}
