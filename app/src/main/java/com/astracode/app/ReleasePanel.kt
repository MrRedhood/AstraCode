package com.astracode.app

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import java.io.File
import java.util.Base64

private fun signer(context: Context, alias: String): ReleaseSigner {
    val shell = TermuxShell.get(context)
    val prefix = File("/data/data/com.astracode/tx/usr")
    val jdk = listOf(21,17,25).map { File(prefix,"lib/jvm/java-$it-openjdk") }
        .firstOrNull { File(it,"bin/jarsigner").canExecute() } ?: error("Install a JDK under Toolchains → Local environments")
    val apk = File(shell.home,"android-sdk/build-tools/36.0.0/lib/apksigner.jar")
    val env = shell.environment(shell.home).minus("BASH_ENV") + mapOf(
        "PREFIX" to prefix.path,"LD_LIBRARY_PATH" to "$prefix/lib:${shell.prefix}/lib",
        "PATH" to "$jdk/bin:$prefix/bin:/system/bin","TMPDIR" to "$prefix/tmp")
    return ReleaseSigner(context.cacheDir,jdk,apk,env,alias)
}

internal fun releaseOutput(root: File, module: String, variant: String, bundle: Boolean): File {
    require(module.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")))
    require(variant.matches(Regex("[a-z][a-zA-Z0-9]*Release|release")))
    val folder = if (bundle) "bundle/$variant" else "apk/" +
        (if (variant == "release") "release" else variant.removeSuffix("Release") + "/release")
    val location = File(root,"$module/build/outputs/$folder")
    val options = location.listFiles().orEmpty().filter {
        it.isFile && it.canonicalFile == it.absoluteFile && it.length() > 0 &&
            (if (bundle) it.extension == "aab" else it.name.endsWith("-unsigned.apk"))
    }
    return options.singleOrNull() ?: error("Expected one unsigned release in $folder. Check your module, variant and signing settings.")
}

@Composable
internal fun ReleasePanel(run: DevelopmentRun, owner: CoroutineScope, access: ChatAccess) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = !open },Modifier.fillMaxWidth()) { Text("Release signing · AAB & APK") }
    if (!open) return
    val context = LocalContext.current
    val root = (run.storage as? FileManagementSystem)?.rootDirectory?.toFile()?.canonicalFile
    var alias by remember { mutableStateOf("upload") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var module by remember { mutableStateOf("app") }
    var variant by remember { mutableStateOf("release") }
    var store by remember { mutableStateOf<ByteArray?>(null) }
    var cert by remember { mutableStateOf<ByteArray?>(null) }
    var output by remember { mutableStateOf<File?>(null) }
    var export by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var base64Warning by remember { mutableStateOf(false) }
    val idle = run.loaded && !run.active
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) run.launch(owner,"Export $export") {
            withContext(Dispatchers.IO) {
                requireNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { stream ->
                    when (export) {
                        "upload.p12" -> stream.write(requireNotNull(store))
                        "upload.base64.txt" -> stream.write(Base64.getEncoder().encode(requireNotNull(store)))
                        "certificate.base64.txt" -> stream.write(Base64.getEncoder().encode(requireNotNull(cert)))
                        "certificate.der" -> stream.write(requireNotNull(cert))
                        else -> requireNotNull(output).let { file ->
                            file.inputStream().use { check(it.copyTo(stream) == file.length()) }
                        }
                    }
                }
            }
            if (export == "upload.p12") saved = true
        }
    }
    fun export(name: String) { export = name; save.launch(name) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run.launch(owner,"Load key") {
            val bytes = withContext(Dispatchers.IO) {
                requireNotNull(app.contentResolver.openInputStream(uri)).use { stream ->
                    val data = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buf)
                        if (n < 0) break
                        require(data.size()+n <= 1500000) { "Select a keystore under 1 MiB" }
                        data.write(buf,0,n)
                    }
                    ReleaseSigner.decodeBackup(data.toByteArray())
                }
            }
            cert = withContext(Dispatchers.IO) { signer(app,alias).use { it.load(bytes,password) } }
            store = bytes
            saved = true
        }
    }
    DisposableEffect(Unit) { onDispose { store?.fill(0); output?.delete() } }
    Note("Install the JDK and SDK first. Build trusted projects only. Reuse your upload key for updates. Save the encrypted keystore and password separately before leaving this page.")
    Note(run.status)
    if (!idle) TextButton(run::cancel) { Text("Stop") }
    if (root != null && access.privateProject) {
        OutlinedTextField(module,{ module = it },label = { Text("Module path") },enabled = idle,singleLine = true)
        OutlinedTextField(variant,{ variant = it },label = { Text("Variant · release or freeRelease") },enabled = idle,singleLine = true)
        val valid = module.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")) &&
            variant.matches(Regex("[a-z][a-zA-Z0-9]*Release|release"))
        for (bundle in listOf(true,false)) {
            val kind = if (bundle) "AAB" else "APK"
            val task = ":" + module.replace('/',':') + ":" + (if (bundle) "bundle" else "assemble") + variant.replaceFirstChar { it.uppercase() }
            OutlinedButton({
                run.launch(owner,"Build $kind") {
                    require(File(access.directory).canonicalFile == root) { "Return the terminal to the project root first" }
                    val flags = "--build-cache --max-workers=2 -Pandroid.aapt2FromMavenOverride=\"\$PREFIX/bin/aapt2\""
                    check(command("sh gradlew $flags $task").ok) { "Build failed. See Develop for logs." }
                    val file = withContext(Dispatchers.IO) { releaseOutput(root,module,variant,bundle) }
                    event("Ready to sign " + file.name)
                }
            },enabled = idle && valid) { Text("Build $kind · $task") }
        }
    } else Note("Open a private Android project for local Gradle builds.")
    SectionHeading("Upload key")
    val vaultSlot = "signing-" + contentId(alias.toByteArray())
    if (store == null) {
        OutlinedTextField(alias,{ alias = it.take(64) },label = { Text("Key alias") },enabled = idle,singleLine = true)
        OutlinedTextField(password,{ password = it.take(256) },label = { Text("Keystore and key password") },
            visualTransformation = PasswordVisualTransformation(),enabled = idle,singleLine = true)
        TextButton({ choose.launch(arrayOf("*/*")) },enabled = idle && password.length >= 6) { Text("Open keystore or Base64 backup") }
        TextButton({
            run.launch(owner,"Open project vault") {
                val loaded = withContext(Dispatchers.IO) {
                    val backup = requireNotNull(records.read(vaultSlot)["p12"]) { "No key saved for this project and alias" }
                    val bytes = Base64.getDecoder().decode(backup)
                    bytes to signer(app,alias).use { it.load(bytes,password) }
                }
                cert = loaded.second
                store = loaded.first
                saved = true
            }
        },enabled = idle && password.length >= 6) { Text("Unlock project vault") }
        OutlinedTextField(confirm,{ confirm = it.take(256) },label = { Text("Repeat new password · 12+ characters") },
            visualTransformation = PasswordVisualTransformation(),enabled = idle,singleLine = true)
        Button({
            run.launch(owner,"Generate upload key") {
                val pair = withContext(Dispatchers.IO) {
                    signer(app,alias).use { tool ->
                        val key = tool.create(password)
                        key to tool.load(key,password)
                    }
                }
                cert = pair.second
                store = pair.first
                saved = false
                confirm = ""
            }
        },enabled = idle && password == confirm && password.length >= 12) { Text("Generate PKCS12 key") }
    } else {
        Note("Alias · $alias")
        if (!saved) Note("Save upload.p12 before signing. Closing this screen discards the in-memory copy.")
        Note("The encrypted project vault is device-local. Export a separate backup. Passwords are never stored.")
        TextButton({
            run.launch(owner,"Save key to project vault") {
                val key = requireNotNull(store)
                withContext(Dispatchers.IO) {
                    val value = Base64.getEncoder().encodeToString(key)
                    val existing = records.read(vaultSlot)["p12"]
                    require(existing == null || existing == value) { "A different key already uses this alias. Choose another alias." }
                    records.save(vaultSlot,mapOf("p12" to value))
                    check(records.read(vaultSlot)["p12"] == value)
                }
            }
        },enabled = idle) { Text("Save encrypted key to vault") }
        Button({ export("upload.p12") },enabled = idle) { Text("Save keystore") }
        TextButton({ base64Warning = true },enabled = idle) { Text("Export private keystore as Base64") }
        if (base64Warning) AlertDialog(onDismissRequest = { base64Warning = false },
            title = { Text("Private backup") },text = { Text("Base64 adds no protection. Store it privately, outside your project. Never share it in chat or commit it.") },
            confirmButton = { TextButton({ base64Warning = false; export("upload.base64.txt") }) { Text("Export") } },
            dismissButton = { TextButton({ base64Warning = false }) { Text("Cancel") } })
        cert?.let { der ->
            SelectionContainer { Note(ReleaseSigner.identity(der)) }
            Note("For sign-in on Google Play installs, register the Play app signing certificate if it differs from your upload certificate.")
            TextButton({ export("certificate.der") },enabled = idle) { Text("Export public certificate") }
            TextButton({ export("certificate.base64.txt") },enabled = idle) { Text("Export public certificate as Base64") }
        }
        if (root != null) for (bundle in listOf(true,false)) {
            val ext = if (bundle) "aab" else "apk"
            OutlinedButton({
                run.launch(owner,"Sign and verify $ext") {
                    val signed = withContext(Dispatchers.IO) {
                        val file = releaseOutput(root,module,variant,bundle)
                        val temp = File.createTempFile("signed-",".$ext",app.cacheDir)
                        try {
                            signer(app,alias).use { tool ->
                                check(tool.load(requireNotNull(store),password).contentEquals(cert))
                                tool.sign(file,temp,password,bundle)
                            }
                            temp
                        } catch (e: Throwable) { temp.delete(); throw e }
                    }
                    output?.delete()
                    output = signed
                }
            },enabled = idle && saved) { Text("Sign and verify " + ext.uppercase()) }
        }
        output?.let { signed ->
            Button({ export("app-release." + signed.extension) },enabled = idle) { Text("Export signed " + signed.extension.uppercase()) }
        }
        TextButton({
            store?.fill(0); store = null; cert = null; password = ""; confirm = ""
            output?.delete(); output = null
        },enabled = idle && saved) { Text("Clear key from session") }
    }
    PlayApiPanel(run,owner,output?.takeIf{it.extension=="aab"},cert)
}
