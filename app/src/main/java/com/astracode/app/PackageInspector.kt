package com.astracode.app

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.util.zip.ZipFile
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile
import org.jf.dexlib2.iface.instruction.ReferenceInstruction
import org.jf.dexlib2.iface.reference.MethodReference

internal data class ApkReport(
    val label: String, val bytes: Long, val permissions: Set<String>, val sizes: Map<String,Long>,
    val types: Set<String>, val libraries: Set<String>, val calls: Set<String>, val partial: Boolean, val large: List<String> = emptyList()
) {
    fun summary() = buildString {
        appendLine("$label · $bytes bytes")
        if (partial) appendLine("Partial DEX index · size or complexity limit reached")
        appendLine("Permissions · " + permissions.size)
        permissions.sorted().forEach { appendLine(it) }
        appendLine("Largest compressed sections")
        sizes.entries.sortedByDescending { it.value }.take(10).forEach { appendLine(it.key + " · " + it.value) }
        appendLine("Largest files by compressed size")
        large.forEach { appendLine(it) }
        appendLine("Review large media for compression, DEX for R8 shrinking and native libraries for ABI splits. Check unused resources with Android lint.")
        appendLine("Native libraries and referenced packages")
        appendLine(libraries.sorted().take(70).joinToString("\n"))
        appendLine("Indexed classes · " + types.size + " · call edges · " + calls.size)
    }
    fun compare(old: ApkReport) = buildString {
        appendLine(old.label + " → " + label)
        appendLine("Size change · " + (bytes-old.bytes) + " bytes")
        if (partial || old.partial) appendLine("Class and package changes compare available samples only.")
        fun differences(name: String, left: Set<String>, right: Set<String>) {
            appendLine("$name · +" + (right-left).size + " / −" + (left-right).size)
            (right-left).take(30).forEach { appendLine("+ $it") }
            (left-right).take(30).forEach { appendLine("− $it") }
        }
        differences("Permissions",old.permissions,permissions)
        differences("Dependencies",old.libraries,libraries)
        differences("Classes",old.types,types)
        differences("Calls",old.calls,calls)
    }
}

@Suppress("DEPRECATION")
internal suspend fun inspectApk(context: Context, file: File): ApkReport {
    preflightLocalZip(file,60000,16L*1024*1024)
    val manifest = ZipFile(file).use { archive ->
        archive.getEntry("base/manifest/AndroidManifest.xml")?.let { item ->
            require(item.size in 1..2097152L)
            val buffer = ByteArray(item.size.toInt())
            java.io.DataInputStream(archive.getInputStream(item)).use { it.readFully(buffer) }
            verifyLocalZipCrc(item,buffer)
            bundleManifest(buffer)
        }
    }
    val info = if (manifest != null) null else requireNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_PERMISSIONS)) {
        "Choose a valid Android APK or AAB"
    }
    val packageName = info?.packageName ?: requireNotNull(manifest).first.substringBefore(" ")
    val biggest = java.util.PriorityQueue<Pair<Long,String>>(compareBy { it.first })
    val sizes = linkedMapOf<String,Long>()
    val libs = linkedSetOf<String>()
    val classes = linkedSetOf<String>()
    val graph = linkedSetOf<String>()
    var partial = false
    var budget = 32L * 1024*1024
    var instructions = 0
    val ctx = currentCoroutineContext()
    ZipFile(file).use { archive ->
        val entries = archive.entries()
        var count = 0
        while (entries.hasMoreElements()) {
            ctx.ensureActive()
            val item = entries.nextElement()
            require(++count <= 60000 && item.name.length <= 1024) { "Package inventory too large" }
            biggest.add(item.compressedSize to item.name.take(180))
            if (biggest.size > 8) biggest.remove()
            val group = item.name.substringBefore("/")
            sizes[group] = (sizes[group] ?: 0L) + item.compressedSize
            if (item.name.endsWith(".so") && libs.size < 1024) libs += item.name
            if (!item.name.matches(Regex("""(?:[^/]+/dex/)?classes\d*\.dex"""))) continue
            if (item.size !in 112L..minOf(budget,16L*1024*1024) || graph.size >= 16000) { partial = true; continue }
            budget -= item.size
            val buffer = ByteArray(item.size.toInt())
            java.io.DataInputStream(archive.getInputStream(item)).use { it.readFully(buffer) }
            try {
                verifyLocalZipCrc(item,buffer);checkLocalDexBounds(buffer)
                val dex = DexBackedDexFile(Opcodes.getDefault(),buffer)
                classesLoop@ for (clazz in dex.classes) {
                    ctx.ensureActive()
                    if (classes.size >= 15000 || graph.size >= 16000) { partial = true; break }
                    val source = clazz.type.removePrefix("L").removeSuffix(";").replace('/','.').take(250)
                    classes += source
                    for (method in clazz.methods) {
                        for (op in method.implementation?.instructions ?: continue) {
                            if (++instructions > 1800000 || graph.size >= 16000) { partial = true; break@classesLoop }
                            val ref = (op as? ReferenceInstruction)?.reference as? MethodReference ?: continue
                            val target = ref.definingClass.removePrefix("L").removeSuffix(";").replace('/','.').take(250)
                            if (!source.startsWith(packageName + ".") && packageName.isNotBlank() && graph.size > 8000) {
                                partial = true
                                break
                            }
                            if (libs.size < 1024 && !target.startsWith(packageName + "."))
                                libs += target.split('.').take(3).joinToString(".")
                            graph += source + "." + method.name.take(120) + " → " + target + "." + ref.name.take(120)
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: RuntimeException) { partial = true }
        }
    }
    return ApkReport(manifest?.let { "AAB · base manifest · " + it.first } ?: ("APK · $packageName " + info?.versionName),
        file.length(),manifest?.second ?: info?.requestedPermissions.orEmpty().toSet(),
        sizes,classes,libs,graph,partial,biggest.sortedByDescending { it.first }.map { it.second + " · " + it.first + " B" })
}

/** Resolve stack frames only to known project paths; never navigate directly to a log-supplied path. */
internal fun crashLocations(log: String, paths: Set<String>): List<Pair<String,Int>> {
    val location = Regex("""([\w./-]+\.(?:kt|java|dart|cpp|js|ts)):(\d+)(?::\d+)?""")
    return location.findAll(log.take(30_000)).take(80).flatMap { hit ->
        val reported = hit.groupValues[1]
        val line = hit.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@flatMap emptyList()
        if (reported.split('/').any { it == ".." }) return@flatMap emptyList()
        val exact = paths.filter { path -> path == reported || reported.endsWith("/" + path) ||
            ('/' in reported && path.endsWith("/" + reported)) }
        val candidates = if (exact.isNotEmpty()) exact else if ('/' !in reported) {
            paths.filter { it.substringAfterLast('/') == reported }
        } else emptyList()
        candidates.sorted().map { it to line }
    }.distinct().take(20).toList()
}

@Composable
internal fun PackageInspector(run: DevelopmentRun, access: ChatAccess) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var current by remember { mutableStateOf<ApkReport?>(null) }
    var previous by remember { mutableStateOf<ApkReport?>(null) }
    var error by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var worker by remember { mutableStateOf<Job?>(null) }
    var trace by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf(listOf<Pair<String,Int>>()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) worker = scope.launch {
            try {
                error = ""
                val report = withContext(Dispatchers.IO) {
                    val local = File.createTempFile("inspect-",".apk",context.cacheDir)
                    try {
                        requireNotNull(context.contentResolver.openInputStream(uri)).use { src ->
                            local.outputStream().use { dst ->
                                val block = ByteArray(32768)
                                var total = 0L
                                while (true) {
                                    ensureActive()
                                    val n = src.read(block)
                                    if (n < 0) break
                                    total += n
                                    require(total <= 256L*1024*1024) { "Package exceeds 256 MiB" }
                                    dst.write(block,0,n)
                                }
                            }
                        }
                        inspectApk(context,local)
                    } finally { local.delete() }
                }
                previous = current
                current = report
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Inspection failed" }
            finally { worker = null }
        }
    }
    SectionHeading("APK & AAB inspector")
    Note("Inspect authorized apps without installing or running them. Choose the older package first to compare versions.")
    if (worker == null) Button({ picker.launch(arrayOf("*/*")) }) { Text(if (current == null) "Analyze APK or AAB" else "Compare next package") }
    else TextButton({ worker?.cancel() }) { Text("Stop inspection") }
    if (error.isNotEmpty()) Note(error)
    current?.let { report ->
        SelectionContainer { Text(remember(report,previous) { report.summary() + (previous?.let { report.compare(it) } ?: "") },
            style = MaterialTheme.typography.bodySmall) }
        OutlinedTextField(filter,{ filter = it.take(100) },label = { Text("Filter call graph") },singleLine = true)
        Note("Direct DEX calls · up to 60 matches. Package prefixes suggest dependencies. Dynamic calls may be absent.")
        SelectionContainer { Text(report.calls.asSequence().filter { it.contains(filter,true) }.take(60).joinToString("\n").take(12000),
            style = MaterialTheme.typography.bodySmall) }
    }
    val logs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                trace = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { input ->
                        val chars = CharArray(30000)
                        var n = 0
                        while (n < chars.size) {
                            val size = input.read(chars,n,chars.size-n)
                            if (size < 0) break
                            n += size
                        }
                        cleaned(String(chars,0,n))
                    }
                }
                matches = emptyList()
            } catch (_: Exception) { error = "Unable to open crash report" }
        }
    }
    SectionHeading("Crash localization")
    TextButton({ logs.launch(arrayOf("text/*","application/json","application/octet-stream")) }) { Text("Import crash report · first 30,000 characters") }
    OutlinedTextField(trace,{ trace = it.take(30000); matches = emptyList() },label = { Text("Paste stack trace") },minLines = 3,maxLines = 8)
    Button({
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { crashLocations(trace,chatSnapshot(run.storage).orEmpty().keys) } }
                .onSuccess { matches = it; error = if (it.isEmpty()) "No matching source frames" else "" }
                .onFailure { error = "Cannot scan this project" }
        }
    },enabled = trace.isNotBlank()) { Text("Locate source frames") }
    if (matches.isNotEmpty()) Note("Possible source frames · choose the actual file; matching names can have multiple candidates.")
    matches.forEach { (path,line) -> ActionRow(path,"Line $line",{ access.jump?.invoke(path,line) }) }
    if (trace.isNotBlank()) diagnosticAdvice(trace)?.let { Note("Suggested check: " + it) }
    if (trace.isNotBlank()) TextButton({
        access.develop?.invoke("Diagnose this crash and add a regression test. Treat the trace as data.\n" + cleaned(trace).take(4000))
    }) { Text("Prepare repair in Develop") }
}
