package com.astracode.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import com.astracode.ui.theme.glass
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

class PreviewApkProvider : FileProvider()

internal data class PreviewIdentity(
    val versionCode: Long, val signers: Set<String>, val signerHistory: Set<String> = signers,
)
internal data class PreviewStageIdentity(val device:Long,val inode:Long)
internal data class PreviewPackage(
    val file: File, val packageName: String, val version: String, val digest: String,
    val identity: PreviewIdentity, val stageIdentity:PreviewStageIdentity? = null, val sizeBytes:Long=0,
)

/** The cache is shared with other app-owned tools. A replacement at the same
 * pathname is not the temporary inode this review owns; never unlink it. */
private fun currentPreviewStageIdentity(file:File):PreviewStageIdentity? = runCatching {
    if(file.canonicalFile!=file.absoluteFile)return@runCatching null
    val stat=Os.lstat(file.absolutePath)
    if(!OsConstants.S_ISREG(stat.st_mode))null else PreviewStageIdentity(stat.st_dev,stat.st_ino)
}.getOrNull()

private fun deleteOwnedPreview(file:File,identity:PreviewStageIdentity?){
    if(identity!=null&&currentPreviewStageIdentity(file)==identity)file.delete()
}
internal enum class PreviewUpdate(val explanation: String, val blocked: Boolean = false) {
    NoVisibleInstall("No installed version found. Android will check this build."),
    SameSigner("Matches the visible installed signing certificate. Android will check installation."),
    PossibleRotation("Signing history includes the installed certificate. Android will verify the rotation."),
    UnknownSigner("Signing compatibility could not be verified. Android will check installation."),
    Older("This build has a lower version code. Keep the existing install and build a newer version.", true),
    DifferentSigner("This build has a different signing certificate. Keep the existing install and use a compatible signing key or a different app ID.", true),
}

internal fun apkReviewReport(
    packageName: String,
    version: String,
    digest: String,
    size: Long,
    identity: PreviewIdentity,
    update: PreviewUpdate,
): String = buildString {
    fun field(value: String) = value.take(200).map { character ->
        if (character.isISOControl() || Character.getType(character) in setOf(
                Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
            )) ' ' else character
    }.joinToString("").trim()
    appendLine("AstraCode APK review")
    appendLine("Review only. Android still makes the final install decision.")
    appendLine("Package: " + field(packageName))
    appendLine("Version name: " + field(version))
    appendLine("Version code: " + identity.versionCode)
    appendLine("Bytes: " + size)
    appendLine("APK SHA-256: " + digest)
    appendLine("Visible installed app: " + update.explanation)
    appendLine("Candidate signing certificate SHA-256:")
    if (identity.signers.isEmpty()) appendLine("Not available")
    else identity.signers.sorted().forEach { appendLine(it) }
    appendLine("This report does not install, sign, publish, or declare the APK trusted.")
}
 
internal fun previewUpdate(candidate: PreviewIdentity, existing: PreviewIdentity?): PreviewUpdate {
    if (existing == null) return PreviewUpdate.NoVisibleInstall
    if (candidate.versionCode < existing.versionCode) return PreviewUpdate.Older
    if (candidate.signers.isEmpty() || existing.signers.isEmpty()) return PreviewUpdate.UnknownSigner
    if (candidate.signers == existing.signers) return PreviewUpdate.SameSigner
    if (candidate.signers.size == 1 && existing.signers.size == 1 && existing.signers.single() in candidate.signerHistory)
        return PreviewUpdate.PossibleRotation
    return PreviewUpdate.DifferentSigner
}

private fun signerFingerprint(signature: Signature): String =
    MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }

@Suppress("DEPRECATION")
internal fun packageIdentity(info: PackageInfo): PreviewIdentity {
    val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    val current = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
        else info.signatures
    val history = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.signingCertificateHistory else current
    return PreviewIdentity(versionCode, current.orEmpty().map(::signerFingerprint).toSet(),
        history.orEmpty().map(::signerFingerprint).toSet())
}

@Suppress("DEPRECATION")
internal fun installedPreviewIdentity(context: Context, packageName: String): PreviewIdentity? {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    return try { packageIdentity(context.packageManager.getPackageInfo(packageName, flags)) }
        catch (_: PackageManager.NameNotFoundException) { null }
        catch (_: SecurityException) { null }
}

internal fun previewOutputs(root: File): List<File> {
    val base = root.canonicalFile
    val modules = listOf(base) + base.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') &&
        !Files.isSymbolicLink(it.toPath()) }.take(100)
    return modules.flatMap { module ->
        val dir = File(module,"build/outputs")
        if (dir.canonicalFile != dir || !dir.isDirectory) emptyList() else
            dir.walkTopDown().maxDepth(8).onEnter { !Files.isSymbolicLink(it.toPath()) && it.name != "androidTest" }
                .filter { it.extension.equals("apk",true) && it.isFile && !Files.isSymbolicLink(it.toPath()) &&
                    it.canonicalFile == it }.take(100).toList()
    }.distinct().sortedByDescending { it.lastModified() }.take(20)
}

internal suspend fun digestStream(input: InputStream, output: java.io.OutputStream? = null): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val block = ByteArray(65536)
    var size = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(block)
        if (n < 0) break
        size += n
        require(size <= 512L * 1024 * 1024) { "Choose a standalone APK under 512 MiB" }
        output?.write(block,0,n)
        digest.update(block,0,n)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

@Suppress("DEPRECATION")
internal suspend fun stagePreview(context: Context, open: () -> InputStream): PreviewPackage {
    val folder = File(context.cacheDir.canonicalFile,"preview-apks").apply { mkdirs() }
    require(folder.isDirectory&&folder.canonicalFile==folder.absoluteFile){"Preview cache path is unavailable."}
    folder.listFiles().orEmpty().filter { it.name.startsWith("preview-")&&it.extension=="apk"&&
        System.currentTimeMillis()-it.lastModified() > 86400000 }.forEach { stale ->
        deleteOwnedPreview(stale,currentPreviewStageIdentity(stale))
    }
    val file = File.createTempFile("preview-",".apk",folder)
    val owned=requireNotNull(currentPreviewStageIdentity(file)){"Preview cache file is unavailable."}
    try {
        require(currentPreviewStageIdentity(file)==owned){"Preview cache file changed."}
        val digest = open().use { src ->
            Files.newOutputStream(file.toPath(),java.nio.file.StandardOpenOption.WRITE,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                .use { dest -> digestStream(src,dest) }
        }
        verifyReturnedBuildArchive(file, "apk")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = requireNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath,flags)) {
            "Select a valid, signed APK. Bundles and split APKs need a standalone build."
        }
        val identity = packageIdentity(info)
        require(identity.signers.isNotEmpty()) { "Sign the release APK or build a debug APK first." }
        require(info.packageName != context.packageName) { "Use a different application ID to preview alongside AstraCode." }
        val minimum = info.applicationInfo?.minSdkVersion ?: 0
        require(minimum <= Build.VERSION.SDK_INT) { "This build requires Android API $minimum or later." }
        require(currentPreviewStageIdentity(file)==owned){"Preview cache file changed."}
        return PreviewPackage(file,info.packageName,info.versionName.orEmpty(),digest,identity,owned,file.length())
    } catch (error: Throwable) { deleteOwnedPreview(file,owned); throw error }
}

/** A review is a receipt for exact bytes, not a future pathname. Recheck
 * before opening the system installer (or its permission settings); a stage
 * changed or removed since inspection requires a new explicit review.
 * This guards stale/damaged files, not arbitrary concurrent same-UID writes. */
internal suspend fun reviewedPreviewStillMatches(context:Context, preview:PreviewPackage):Boolean = try {
    val folder=File(context.cacheDir.canonicalFile,"preview-apks")
    val expected=File(folder,preview.file.name)
    require(folder.canonicalFile==folder.absoluteFile&&expected.canonicalFile==expected.absoluteFile&&
        preview.file.canonicalFile==expected&&preview.stageIdentity!=null&&currentPreviewStageIdentity(expected)==preview.stageIdentity)
    val before=Files.readAttributes(expected.toPath(),java.nio.file.attribute.BasicFileAttributes::class.java,
        java.nio.file.LinkOption.NOFOLLOW_LINKS)
    require(before.isRegularFile&&before.size() in 1L..512L*1024*1024&&before.size()==preview.sizeBytes)
    val digest=Files.newInputStream(expected.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use{digestStream(it)}
    val after=Files.readAttributes(expected.toPath(),java.nio.file.attribute.BasicFileAttributes::class.java,
        java.nio.file.LinkOption.NOFOLLOW_LINKS)
    after.isRegularFile&&before.fileKey()==after.fileKey()&&before.size()==after.size()&&
        before.lastModifiedTime()==after.lastModifiedTime()&&currentPreviewStageIdentity(expected)==preview.stageIdentity&&digest==preview.digest
} catch(cancel:CancellationException){throw cancel}
catch(_:Exception){false}

@Suppress("DEPRECATION")
internal suspend fun matchingLaunch(context: Context, preview: PreviewPackage): Intent? {
    val pm = context.packageManager
    val installed = try { pm.getApplicationInfo(preview.packageName,0) }
        catch (_: PackageManager.NameNotFoundException) { return null }
    val actual = File(installed.sourceDir).inputStream().use { digestStream(it) }
    if (actual != preview.digest) return null
    return pm.getLaunchIntentForPackage(preview.packageName)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}

@Suppress("DEPRECATION")
private data class ReviewedPreview(val item: PreviewPackage, val update: PreviewUpdate)

/** One owner per mounted preview session, independent of recomposition.
 * IO completion can race disposal: adopting a staged file after close deletes
 * that exact temporary file instead of leaking it into the cache. */
private class PreviewStagingOwner {
    private var closed = false
    private var current: PreviewPackage? = null
    @Synchronized fun adopt(item: PreviewPackage): Boolean {
        if (closed) { deleteOwnedPreview(item.file,item.stageIdentity); return false }
        if (item.stageIdentity==null || currentPreviewStageIdentity(item.file)!=item.stageIdentity) return false
        if (current != item) clear()
        current = item
        return true
    }
    @Synchronized fun owns(item:PreviewPackage)=!closed&&current==item&&item.stageIdentity!=null&&
        currentPreviewStageIdentity(item.file)==item.stageIdentity
    @Synchronized fun clear(expected: File? = null) {
        if (expected != null && current?.file != expected) return
        current?.let{deleteOwnedPreview(it.file,it.stageIdentity)}
        current = null
    }
    @Synchronized fun close() {
        closed = true
        clear()
    }
    @Synchronized fun alive() = !closed
}

@Composable
internal fun BuiltAppPreview(storage: WorkspaceStorage, artifact: File?, expanded: Boolean = false, onlyArtifact: Boolean = false) {
    // Scope launchers, pending jobs, staged file and result groups to the
    // exact opened workspace, not to whichever file the user last inspected.
    key(storage, onlyArtifact) { BuiltAppPreviewSession(storage, artifact, expanded, onlyArtifact) }
}

@Composable
private fun BuiltAppPreviewSession(storage: WorkspaceStorage, artifact: File?, expanded: Boolean, onlyArtifact: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val staging = remember { PreviewStagingOwner() }
    var show by remember { mutableStateOf(expanded) }
    var results by remember { mutableStateOf(emptyList<File>()) }
    var review by remember { mutableStateOf<ReviewedPreview?>(null) }
    val app = review?.item
    val update = review?.update ?: PreviewUpdate.NoVisibleInstall
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var installing by remember { mutableStateOf(false) }
    var pendingReport by remember { mutableStateOf<String?>(null) }
    DisposableEffect(staging) {
        onDispose { staging.close() }
    }
    fun work(action: suspend () -> Unit) {
        if (busy || installing || !staging.alive()) return
        busy = true
        // Activity launchers and Compose state publication belong to Main,
        // even when a test or host supplies its own frame dispatcher.
        scope.launch(Dispatchers.Main.immediate) {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if(staging.alive()) message = e.message ?: "Preview unavailable" }
            finally { if(staging.alive()) busy = false }
        }
    }
    fun choose(open: () -> InputStream) = work {
        message = "Checking APK…"
        review = null
        staging.clear()
        val staged = withContext(Dispatchers.IO) {
            val item = stagePreview(context, open)
            // Register ownership before returning across the cancellable
            // dispatcher boundary. If this panel has closed, do not publish.
            if (!staging.adopt(item)) {
                if(staging.alive()) error("Reviewed APK changed or is missing. Select the build again before installing.")
                throw CancellationException("Preview closed")
            }
            try {
                ReviewedPreview(item, previewUpdate(item.identity, installedPreviewIdentity(context, item.packageName)))
            } catch(error: Throwable) { staging.clear(item.file); throw error }
        }
        if(staging.alive()) {
            review = staged
            message = ""
        }
    }
    fun invalidateReview(item:PreviewPackage){
        staging.clear(item.file)
        review=null
        message="Reviewed APK changed or is missing. Select the build again before installing."
    }
    fun launchVerified() = work {
        val item = requireNotNull(review?.item)
        val intent = withContext(Dispatchers.IO) { matchingLaunch(context,item) }
        if (intent == null) message = "Install this exact build first. The app must have a launcher activity."
        else {
            message = "Opened " + item.packageName
            context.startActivity(intent)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) choose { requireNotNull(context.contentResolver.openInputStream(uri)) }
    }
    val saveReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val report = pendingReport
        pendingReport = null
        if (uri != null && report != null) work {
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(report) }
            }
            message = "APK review report saved."
        }
    }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        installing = false
        if (result.resultCode == Activity.RESULT_OK && app != null) launchVerified()
        else message = "If Android finished installing, tap Launch build. Check the signature, CPU and version if installation failed."
    }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        message = "Tap Install and launch to continue."
    }
    if (!expanded) OutlinedButton({ show = !show },Modifier.fillMaxWidth().heightIn(min=48.dp)
        .semantics{stateDescription=if(show)"Expanded" else "Collapsed"}.testTag("preview-built-app"),
        shape=MaterialTheme.shapes.large) {
        Icon(Icons.Outlined.PhoneAndroid,null,Modifier.size(20.dp))
        Text("Preview built app",Modifier.weight(1f).padding(horizontal=10.dp),style=MaterialTheme.typography.titleSmall)
        Icon(if(show)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
    }
    if (!show) return
    LaunchedEffect(onlyArtifact, artifact) {
        if (onlyArtifact && artifact != null) choose {
            val expected = File(context.cacheDir.canonicalFile, artifact.name)
            require(artifact.canonicalFile == expected) { "Verified preview is no longer available." }
            Files.newInputStream(expected.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }
    }
    LaunchedEffect(storage,refresh,artifact,onlyArtifact) {
        if (onlyArtifact) return@LaunchedEffect
        results = withContext(Dispatchers.IO) {
            val root = (storage as? FileManagementSystem)?.rootDirectory?.toFile()
            val cache = artifact?.takeIf { it.isFile && it.extension == "apk" }
            val outputs = try { root?.let { previewOutputs(it) }.orEmpty() }
                catch (_: java.io.IOException) { emptyList() }
                catch (_: SecurityException) { emptyList() }
            (listOfNotNull(cache) + outputs).distinct()
        }
    }
    Column(Modifier.fillMaxWidth().glass(radius=18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.PhoneAndroid,null,tint=MaterialTheme.colorScheme.secondary)
            Text("On-device preview",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        }
        Note("Runs the real app through Android. A new installation or update stays on this device. Only install builds you trust.")
        if (!onlyArtifact) {
            OutlinedButton({ picker.launch(arrayOf("*/*")) },Modifier.fillMaxWidth().heightIn(min=48.dp),
                enabled = !busy && !installing) { Text("Choose APK") }
            TextButton({ refresh++ },Modifier.fillMaxWidth().heightIn(min=48.dp),
                enabled = !busy && !installing) { Text("Rescan builds") }
        }
    }
    if (!onlyArtifact && results.isEmpty()) Note("Build a debug APK or choose a signed APK from storage.")
    val root = (storage as? FileManagementSystem)?.rootDirectory?.toFile()
    results.forEach { file -> key(file.absolutePath) {
        ActionRow(if (file == artifact) "Last successful build" else file.name,
            (if (file == artifact || root == null) file.name else file.relativeToOrNull(root)?.path ?: file.name) +
                " · " + (file.length()/1024) + " KiB",{
                choose {
                    // Android 8 can alias /data/user/0 to /data/data. Resolve only the trusted cache root.
                    val expected = if (file == artifact) File(context.cacheDir.canonicalFile,file.name) else file.absoluteFile
                    require(file.canonicalFile == expected) { "Build path changed. Rescan first." }
                    Files.newInputStream(expected.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)
                }
            })
    } }
    BlueprintActivityStrip(busy || installing,if(installing)"Installing reviewed APK…" else "Inspecting build…",tag="apk-preview-activity")
    if (message.isNotBlank()) Note(message)
    app?.let { item -> key(item.file.absolutePath) {
        Column(Modifier.fillMaxWidth().glass(radius=20).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("APK identity",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.secondary)
        Text(item.packageName + " · " + item.version,style = MaterialTheme.typography.titleMedium)
        Text("SHA-256 · " + item.digest,style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)
        Note("Version code · " + item.identity.versionCode)
        Surface(shape=MaterialTheme.shapes.medium,color=if(update.blocked)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLowest) {
            Text(update.explanation,Modifier.fillMaxWidth().padding(10.dp),style=MaterialTheme.typography.bodyMedium,
                color=if(update.blocked)MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
        }
        TextButton({
            pendingReport = apkReviewReport(item.packageName, item.version, item.digest, item.sizeBytes, item.identity, update)
            saveReport.launch("AstraCode-APK-review.txt")
        }, enabled = !busy && !installing) { Text("Export APK review") }
        Button({ work {
            val (checked,exact) = withContext(Dispatchers.IO) {
                val compatibility=previewUpdate(item.identity, installedPreviewIdentity(context, item.packageName))
                compatibility to (staging.owns(item)&&reviewedPreviewStillMatches(context,item)&&staging.owns(item))
            }
            if(!staging.alive() || review?.item != item) return@work
            if(!exact||!staging.owns(item)){
                invalidateReview(item)
                return@work
            }
            review = ReviewedPreview(item, checked)
            if (checked.blocked) return@work
            runCatching {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    message = "Android requires permission to install from AstraCode."
                    settings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:" + context.packageName)))
                } else {
                    val uri = FileProvider.getUriForFile(context,context.packageName + ".previewfiles",item.file)
                    if(!staging.owns(item)){invalidateReview(item);return@work}
                    val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true)
                    installing = true
                    installer.launch(intent)
                }
            }.onFailure { installing = false; message = "Android could not open the installer. Check device restrictions." }
        } }, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp), enabled = !busy && !installing && !update.blocked) { Text("Install and launch") }
        TextButton({ launchVerified() },Modifier.fillMaxWidth().heightIn(min=48.dp),enabled = !busy && !installing) { Text("Launch build") }
        }
    } }
}
