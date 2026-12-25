package com.astracode.app

import android.content.Context
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.AiSecretRedactor
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

internal enum class PhoneBuild(val label: String, val output: String? = null) {
    DEBUG("Debug APK", "apk"), BUNDLE("Debug bundle", "aab"), TEST("Tests"),
    DEPENDENCIES("Gradle dependencies"), FLUTTER("Flutter APK", "apk"),
    REACT("React Native APK", "apk"), NATIVE("CMake"), NODE("npm ci & build"), EDITOR("VS Code workspace copy")
}

// Render carriage-return progress as plain readable lines, not terminal control
// sequences. Normalize the entire retained snapshot so a CRLF split across wire
// frames still appears as one line break.
internal fun plainPhoneBuildLog(snapshot:String)=
    AiSecretRedactor.redact(snapshot.replace("\r\n","\n").replace('\r','\n')).content

/** One conflated notification per bounded retained log, with a trailing publish.
 * A quiet command still displays the most recently delivered real progress.
 * The owning build cancels this collector before publishing its final snapshot.
 */
internal suspend fun collectPhoneBuildLogUpdates(
    signals:ReceiveChannel<Unit>,snapshot:()->String,publish:(String)->Unit,
    waitForNext:suspend ()->Unit={delay(250L)},
){
    for(ignored in signals){
        val raw = snapshot()
        val display = withContext(Dispatchers.Default) { plainPhoneBuildLog(raw) }
        publish(display)
        waitForNext()
    }
}

private const val MAX_BYTES = 256 * 1024 * 1024
private val ignored = setOf(".git", ".idea", ".gradle", ".dart_tool", ".cxx", "build", "node_modules", "local.properties", "key.properties", "keystore.properties", ".ssh")

internal suspend fun snapshotForBuild(storage: WorkspaceStorage, destination: File, index: EditorCopyIndex? = null) {
    var remaining = MAX_BYTES.toLong()
    var visited = 0
    ZipOutputStream(destination.outputStream().buffered()).use { zip ->
        suspend fun visit(directory: String, depth: Int) {
            require(depth < 100) { "Project exceeds 100 directory levels" }
            for (entry in storage.listDirectory(directory)) {
                coroutineContext.ensureActive()
                val name = entry.name
                val path = entry.path
                require(++visited <= 20_000) { "Too many files in this project" }
                require(name.isNotBlank() && name !in setOf(".", "..") && '/' !in name && '\\' !in name &&
                    path == (if (directory.isEmpty()) name else "$directory/$name")) { "Invalid project entry" }
                if (WorkspaceSafety.isReservedPath(path) || name.lowercase() in ignored ||
                    isSigningMaterial(name) || name.startsWith(".env", ignoreCase = true) || name.startsWith(".astracode-") ||
                    name.substringAfterLast('.').lowercase() in setOf("pem", "key", "apk", "aab")) continue
                when (entry.type) {
                    FileEntryType.DIRECTORY -> visit(path, depth + 1)
                    FileEntryType.FILE -> {
                        require(entry.sizeBytes <= remaining && entry.sizeBytes <= 32L * 1024 * 1024) { "Build size limit exceeded at $path" }
                        val data = storage.readBytes(path)
                        remaining -= data.size
                        require(remaining >= 0) { "Build copy exceeds 256 MiB" }
                        index?.add(path, data)
                        zip.putNextEntry(ZipEntry(path))
                        zip.write(data)
                        zip.closeEntry()
                    }
                    else -> error("Unsupported build input at $path")
                }
            }
        }
        visit("", 0)
    }
}

internal suspend fun assembleOnPhone(
    context: Context, storage: WorkspaceStorage, profile: PhoneBuild,
    onExport: (String) -> Unit = {}, log: (String) -> Unit,
): File? = withContext(Dispatchers.IO) {
    val lease=com.astracode.connectors.AstraOfflineNetwork.beginExternal()
    try {
    val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val active = AtomicReference<Socket?>()
    val task = async(Dispatchers.IO) {
        val copy = File.createTempFile("source-", ".zip", context.cacheDir)
        var artifact: File? = null
        var success = false
        try {
            log("Copying saved project files…\n")
            val index = if (profile == PhoneBuild.EDITOR) EditorCopyIndex() else null
            var project: String? = null
            snapshotForBuild(storage, copy, index)
            val ticket = UUID.randomUUID().toString()
            PhoneRuntime.startBuild(context, listener.localPort, profile.name.lowercase(), ticket)
            listener.soTimeout = 25_000
            val client = try {
                listener.accept()
            } catch (_: SocketTimeoutException) {
                error("Build bridge unavailable. Install Python and enable external apps in Termux.")
            }
            active.set(client)
            client.use {
                ensureActive()
                listener.close()
                client.soTimeout = 10_000
                val input = DataInputStream(client.getInputStream().buffered())
                val proof = ByteArray(ticket.length)
                input.readFully(proof)
                check(MessageDigest.isEqual(proof, ticket.toByteArray())) { "Unrecognized build connection" }
                val output = DataOutputStream(client.getOutputStream().buffered())
                output.writeLong(copy.length())
                copy.inputStream().use { it.copyTo(output) }
                output.flush()
                client.soTimeout = 31 * 60_000
                while (!success) {
                    ensureActive()
                    val type = input.readUnsignedByte().toChar()
                    val length = input.readInt()
                    require(length in 0..MAX_BYTES)
                    when (type) {
                        'L', 'E' -> {
                            require(length <= 8192)
                            val text = ByteArray(length).also { input.readFully(it) }.decodeToString()
                            if (type == 'E') error(text)
                            log(text)
                        }
                        'W' -> {
                            require(profile == PhoneBuild.EDITOR && length in 1..80)
                            val name = ByteArray(length).also { input.readFully(it) }.decodeToString()
                            require(name.matches(Regex("project-[a-z0-9_]{6,64}")))
                            check(project == null)
                            project = name
                        }
                        'A' -> {
                            val extension = requireNotNull(profile.output)
                            require(artifact == null && length > 0)
                            val result = File.createTempFile("debug-", ".$extension", context.cacheDir)
                            artifact = result
                            result.outputStream().buffered().use { stream ->
                                val buffer = ByteArray(65536)
                                var left = length
                                while (left > 0) {
                                    ensureActive()
                                    val n = input.read(buffer, 0, minOf(left, buffer.size))
                                    check(n > 0) { "Incomplete artifact" }
                                    stream.write(buffer, 0, n)
                                    left -= n
                                }
                            }
                            verifyReturnedBuildArchive(result, extension)
                        }
                        'D' -> {
                            check(length == 0 && (profile.output == null || artifact != null)) { "Missing build output" }
                            if (index != null) {
                                val exported = requireNotNull(project) { "Missing code-server workspace" }
                                index.save(context.cacheDir, exported)
                                onExport(exported)
                            }
                            success = true
                        }
                        else -> error("Invalid build response")
                    }
                }
            }
            artifact
        } finally {
            copy.delete()
            if (!success) artifact?.delete()
        }
    }
    try {
        withTimeout(32 * 60_000L) { task.await() }
    } finally {
        listener.close()
        active.get()?.close()
        task.cancel()
        withContext(kotlinx.coroutines.NonCancellable){task.join()}
    }
    }finally{lease.close()}
}

// This proves ZIP payload integrity only; the Android installer makes the signer/trust decision.
internal suspend fun verifyReturnedBuildArchive(file: File, extension: String) {
    val mandatory = when (extension) {
        "apk" -> setOf("AndroidManifest.xml")
        "aab" -> setOf("BundleConfig.pb", "base/manifest/AndroidManifest.xml")
        else -> error("Unsupported build artifact")
    }
    preflightLocalZip(file,20_000,16L*1024*1024)
    ZipFile(file).use { zip ->
        check(zip.size() in 1..20_000) { "Invalid build artifact entry count" }
        val names = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        var remaining = 512L * 1024 * 1024
        val foundMandatory = mutableSetOf<String>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            coroutineContext.ensureActive()
            val entry = entries.nextElement()
            check(names.add(entry.name)) { "Duplicate build artifact entry" }
            check(entry.size in 0L..remaining && entry.crc in 0L..0xffffffffL) {
                "Build artifact exceeds verification limits or has invalid ZIP metadata"
            }
            if (entry.name in mandatory) {
                check(!entry.isDirectory && entry.size > 0L) { "Invalid mandatory build artifact entry" }
                foundMandatory += entry.name
            }
            val crc = CRC32()
            var count = 0L
            zip.getInputStream(entry).use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(n > 0 && n.toLong() <= remaining && n.toLong() <= entry.size - count) {
                        "Invalid build artifact entry length"
                    }
                    count += n
                    remaining -= n
                    crc.update(buffer, 0, n)
                }
            }
            check(count == entry.size && crc.value == entry.crc) { "Build artifact failed ZIP integrity verification" }
        }
        check(foundMandatory == mandatory) { "Missing required build artifact manifest or configuration" }
    }
}
