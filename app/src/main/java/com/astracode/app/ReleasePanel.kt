package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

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
    var releaseNotes by remember { mutableStateOf("") }
    var releasePackage by remember { mutableStateOf<File?>(null) }
    var releasePackageHash by remember { mutableStateOf("") }
    var releasePackageReceipt by remember { mutableStateOf<ReleaseHandoffReceipt?>(null) }
    var export by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var base64Warning by remember { mutableStateOf(false) }
    val idle = run.loaded && !run.active
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) run.launchSystem(owner,"Export $export",AstraSystem.DEPLOY) {
            withContext(Dispatchers.IO) {
                requireNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { stream ->
                    when (export) {
                        "upload.p12" -> stream.write(requireNotNull(store))
                        "upload.base64.txt" -> stream.write(Base64.getEncoder().encode(requireNotNull(store)))
                        "certificate.base64.txt" -> stream.write(Base64.getEncoder().encode(requireNotNull(cert)))
                        "certificate.der" -> stream.write(requireNotNull(cert))
                        "release-handoff.zip" -> requireNotNull(releasePackage).let{file->
                            check(file.inputStream().use{cacheDigest(it)}==releasePackageHash){"Release handoff archive changed."}
                            file.inputStream().use{check(it.copyTo(stream)==file.length())}
                        }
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
        if (uri != null) run.launchSystem(owner,"Load key",AstraSystem.DEPLOY) {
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
    DisposableEffect(Unit) { onDispose { store?.fill(0); output?.delete();releasePackage?.delete() } }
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
                run.launchSystem(owner,"Build $kind",AstraSystem.DEPLOY) {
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
            run.launchSystem(owner,"Open project vault",AstraSystem.DEPLOY) {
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
            run.launchSystem(owner,"Generate upload key",AstraSystem.DEPLOY) {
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
            run.launchSystem(owner,"Save key to project vault",AstraSystem.DEPLOY) {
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
                run.launchSystem(owner,"Sign and verify $ext",AstraSystem.DEPLOY) {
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
        if(root!=null && access.privateProject){
            var offlineRelease by remember(run.workspace){mutableStateOf(true)}
            var requireWorkflow by remember(run.workspace){mutableStateOf(false)}
            SectionHeading("Autonomous release assistant / AstraPocket CI")
            Row{Checkbox(offlineRelease,{offlineRelease=it},enabled=idle);Text("Use cached local Gradle only (offline)")}
            if(offlineRelease)Row{Checkbox(requireWorkflow,{requireWorkflow=it},enabled=idle);Text("Require matching verified local workflow (AstraPocket CI)")}
            if(offlineRelease)Note("Requires exact installed wrapper-version Gradle and cached dependencies. Invokes the existing Gradle distribution directly, not gradlew bootstrap. Project scripts themselves are trusted code; enable airplane mode for a hard offline build.")
            Note("Prepare a local release handoff from one clean committed project: reviewed release notes, actual release build, fresh passing release unit tests and lint, unchanged checked input digest, compatible loaded signing key and verified artifact. Export artifact, notes and checksum receipt together; no publishing or automatic installation.")
            TextButton({
                run.launchSystem(owner,"Draft local changelog",AstraSystem.DEPLOY) {
                    val result=command("git --no-pager log -12 --format=%h%x09%s",privateOutput=true)
                    check(result.ok)
                    releaseNotes=localReleaseNotes(result.text)
                }
            },enabled=idle){Text("Draft local changelog from Git")}
            OutlinedTextField(releaseNotes,{releaseNotes=it.take(12000)},label={Text("Reviewed release notes")},modifier=Modifier.fillMaxWidth(),enabled=idle,maxLines=8)
            for(bundle in listOf(false,true)){
                val extension=if(bundle)"aab" else "apk"
                Button({
                    val selectedModule=module;val selectedVariant=variant;val exactNotes=releaseNotes
                    val cachedOnly=offlineRelease
                    val requireReceipt=cachedOnly&&requireWorkflow
                    val expected=requireNotNull(cert).copyOf();val certificateId=contentId(expected)
                    val key=requireNotNull(store)
                    val pass=password
                    run.launchSystem(owner,"Prepare signed release handoff",AstraSystem.DEPLOY) {
                        require(File(access.directory).canonicalFile==root && !dirty() && !pending)
                        require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
                        require(exactNotes.isNotBlank() && cleaned(exactNotes)==exactNotes && ExternalInstructionGuard.detect(exactNotes).isEmpty())
                        authorize(ChatTool.READ,"Inspect saved eligible project source for local release checks")
                        val localSources=readSources()
                        val offlineVersion=if(cachedOnly) pocketGradleVersion(localSources["gradle/wrapper/gradle-wrapper.properties"].orEmpty())?:error("Exact supported Gradle wrapper version required for offline release readiness.") else null
                        if(cachedOnly){
                            val markers=offlineMergeMarkers(localSources.filterKeys{it.substringAfterLast('.') in setOf("kt","kts","java","xml","gradle")})
                            require(markers.isEmpty()){"Unresolved source markers: "+markers.take(10).joinToString()}
                        }
                        val commands=releaseAssistantCommands(selectedModule,selectedVariant,bundle,offlineVersion)
                        val identity=command("test -z \"$(git status --porcelain --untracked-files=normal)\" && git rev-parse HEAD",privateOutput=true)
                        check(identity.ok){"Clean committed source required."}
                        val commit=identity.text.lines().map{it.trim()}.filter{it.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))}.singleOrNull() ?:error("Missing exact Git HEAD.")
                        val source=withContext(Dispatchers.IO){artifactInputFingerprint(root)}
                        if(requireReceipt)require(verifiedOfflineReleaseWorkflow(withContext(Dispatchers.IO){records.read("offline-flow-last")},commit,source.digest)){
                            "Run the local Git checkpoint → static check → Gradle test → debug build workflow against this exact committed source. Commit any approved repair/format changes, then rerun."
                        }
                        check(gate.review("Build, test and sign local release?",
                            "Clean HEAD "+commit+" · checked source "+source.digest+"\nCertificate SHA-256 "+certificateId+"\nBuild: "+commands.first+"\nTests and lint: "+commands.second+"\nRelease notes:\n"+exactNotes+
                                "\nUses loaded key privately; password never passed to Gradle. No store upload or installation.","Prepare local release"))
                        val prior=withContext(Dispatchers.IO){runCatching{releaseOutput(root,selectedModule,selectedVariant,bundle)}.getOrNull()?.let{require(it.length()<=128L*1024*1024);it.lastModified() to it.inputStream().use{stream->cacheDigest(stream)}}}
                        val start=System.currentTimeMillis()
                        check(command(commands.first).ok){"Release build failed."}
                        val testsSince=System.currentTimeMillis()
                        check(command(commands.second).ok){"Release tests or lint failed."}
                        val testCount=withContext(Dispatchers.IO){releaseUnitTestCount(root,selectedModule,selectedVariant,testsSince)}
                        val after=command("test -z \"$(git status --porcelain --untracked-files=normal)\" && git rev-parse HEAD",privateOutput=true)
                        check(after.ok && commit in after.text.lines().map{it.trim()}){"Git source changed during release."}
                        check(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==source){"Checked source inputs changed."}
                        var signed:File?=null;var zip:File?=null
                        try{
                            val unsigned=withContext(Dispatchers.IO){releaseOutput(root,selectedModule,selectedVariant,bundle)}
                            require(unsigned.lastModified()>=start-1500 && unsigned.length() in 1..128L*1024*1024)
                            val unsignedHash=withContext(Dispatchers.IO){unsigned.inputStream().use{cacheDigest(it)}}
                            require(prior==null || prior.first!=unsigned.lastModified() || prior.second!=unsignedHash){"Previous release output was not refreshed."}
                            val result=withContext(Dispatchers.IO){
                                val file=File.createTempFile("signed-assistant-","."+extension,app.cacheDir)
                                signed=file
                                signer(app,alias).use{tool->
                                    check(tool.load(key,pass).contentEquals(expected))
                                    tool.sign(unsigned,file,pass,bundle)
                                }
                                verifyReturnedBuildArchive(file,extension)
                                val compatibility=if(bundle)"Verified AAB upload certificate. Play app signing certificate may differ; device compatibility not inferred."
                                else {
                                    @Suppress("DEPRECATION")
                                    val flags=if(android.os.Build.VERSION.SDK_INT>=28)android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else android.content.pm.PackageManager.GET_SIGNATURES
                                    @Suppress("DEPRECATION")
                                    val info=requireNotNull(app.packageManager.getPackageArchiveInfo(file.absolutePath,flags))
                                    val actual=packageIdentity(info)
                                    require(actual.signers==setOf(certificateId)){"Signed APK certificate differs from loaded key."}
                                    val update=previewUpdate(actual,installedPreviewIdentity(app,info.packageName))
                                    require(!update.blocked){"Visible installed version/signing is incompatible. "+update.explanation}
                                    info.packageName+" · version "+info.versionName.orEmpty()+" ("+actual.versionCode+"). "+update.explanation
                                }
                                val receipt=ReleaseHandoffReceipt(commit,source.digest,"app-release."+extension,file.inputStream().use{cacheDigest(it)},file.length(),certificateId,
                                    commands.first,commands.second,System.currentTimeMillis(),testCount,compatibility)
                                val archive=File.createTempFile("release-handoff-",".zip",app.cacheDir);zip=archive
                                buildReleaseHandoff(file,archive,receipt,exactNotes)
                                Triple(file,archive,receipt)
                            }
                            val archiveHash=withContext(Dispatchers.IO){result.second.inputStream().use{cacheDigest(it)}}
                            output?.delete();releasePackage?.delete()
                            output=result.first;releasePackage=result.second;releasePackageReceipt=result.third
                            releasePackageHash=archiveHash
                            signed=null;zip=null
                            event("Local signed release handoff ready · "+testCount+" fresh release unit tests · SHA "+result.third.artifactHash)
                        }finally{signed?.delete();zip?.delete();expected.fill(0)}
                    }
                },enabled=idle && saved && releaseNotes.isNotBlank() && cert!=null){Text("Review build and prepare "+extension.uppercase()+" handoff")}
            }
            releasePackageReceipt?.let{receipt->
                Note("Verified artifact "+receipt.artifactName+" · "+receipt.unitTests+" passing release tests · SHA "+receipt.artifactHash)
                Note(receipt.apkCompatibility)
                Button({export("release-handoff.zip")},enabled=idle && releasePackage!=null){Text("Export signed release handoff ZIP")}
            }
        }

        TextButton({
            store?.fill(0); store = null; cert = null; password = ""; confirm = ""
            output?.delete(); output = null
            releasePackage?.delete();releasePackage=null;releasePackageReceipt=null;releasePackageHash=""
        },enabled = idle && saved) { Text("Clear key from session") }
    }
    PlayApiPanel(run,owner,output?.takeIf{it.extension=="aab"},cert)
}
