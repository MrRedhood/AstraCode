package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import android.os.Build
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope

internal data class BinaryArchitecture(val abi: String?, val description: String, val match: Boolean?) {
    fun report() = description + when (match) {
        true -> " · CPU ABI family advertised by this device; loader, CPU flags and dependencies are not verified."
        false -> " · CPU ABI family not advertised by this device."
        null -> " · ABI compatibility undetermined."
    }
}

/** Inspect only the bounded ELF header. Never execute or interpret code. */
internal fun inspectBinaryArchitecture(header: ByteArray, supportedAbis: Set<String>): BinaryArchitecture {
    fun byte(i: Int) = header[i].toInt() and 255
    if (header.size < 4) return BinaryArchitecture(null,"Truncated header",null)
    if (byte(0) == 77 && byte(1) == 90) return BinaryArchitecture(null,"Windows/DOS MZ format, not Android ELF",null)
    if (byte(0) == 35 && byte(1) == 33) return BinaryArchitecture(null,"Interpreter script, not an ELF executable",null)
    if (byte(0) != 127 || byte(1) != 69 || byte(2) != 76 || byte(3) != 70)
        return BinaryArchitecture(null,"Not a recognized ELF header",null)
    if (header.size < 16) return BinaryArchitecture(null,"Truncated ELF identification",null)
    val bits = when (byte(4)) { 1 -> 32; 2 -> 64; else -> return BinaryArchitecture(null,"Invalid ELF class",null) }
    val little = when (byte(5)) { 1 -> true; 2 -> false; else -> return BinaryArchitecture(null,"Invalid ELF byte order",null) }
    val expected = if (bits == 32) 52 else 64
    if (header.size < expected || byte(6) != 1) return BinaryArchitecture(null,"Truncated or invalid ELF header",null)
    fun number(offset: Int, size: Int): Long {
        var value = 0L
        repeat(size) { index -> value = (value shl 8) or byte(offset + if (little) size-1-index else index).toLong() }
        return value
    }
    if (number(20,4) != 1L || number(if (bits == 32) 40 else 52,2) != expected.toLong())
        return BinaryArchitecture(null,"Invalid ELF version or header size",null)
    val type = number(16,2).toInt()
    val machine = number(18,2).toInt()
    val abi = when (machine to bits) {
        3 to 32 -> "x86"
        40 to 32 -> "armeabi-v7a"
        62 to 64 -> "x86_64"
        183 to 64 -> "arm64-v8a"
        243 to 64 -> "riscv64"
        else -> null
    }
    val kind = when (type) { 2 -> "executable"; 3 -> "shared object or PIE"; 1 -> "relocatable object"; else -> "type $type" }
    val detail = "ELF$bits " + (if (little) "little-endian" else "big-endian") + " $kind · " + (abi ?: "machine $machine")
    if (type !in setOf(2,3)) return BinaryArchitecture(abi,detail + " (not a standalone executable)",null)
    return BinaryArchitecture(abi,detail,abi != null && little && abi in supportedAbis)
}

internal fun inspectWorkspaceBinary(root: File, path: String, supported: Set<String>): BinaryArchitecture {
    val safe = WorkspaceSafety.validatePath(path)
    require(safe == path && path.length <= 256 && !isSigningMaterial(path)) { "Choose a safe workspace binary path." }
    val directory = root.canonicalFile
    val target = File(directory,safe)
    require(target.canonicalFile == target.absoluteFile && target.isFile) { "Choose an existing regular binary inside the workspace, not a symbolic link." }
    val bytes = target.inputStream().use { input ->
        val header = ByteArray(64)
        var at = 0
        while (at < header.size) {
            val read = input.read(header,at,header.size-at)
            if (read <= 0) break
            at += read
        }
        header.copyOf(at)
    }
    return inspectBinaryArchitecture(bytes,supported)
}

@Composable
internal fun NativeBinaryScanner(run: DevelopmentRun, owner: CoroutineScope) {
    var open by remember(run.workspace) { mutableStateOf(false) }
    var paths by remember(run.workspace) { mutableStateOf("") }
    var report by remember(run.workspace) { mutableStateOf("") }
    OutlinedButton(onClick = { open = !open }) { Text("Native binary compatibility scanner") }
    if (!open) return
    Column {
        Note("Offline, read-only. Check up to eight saved private-workspace binary paths. ABI matching cannot guarantee a Linux binary runs on Android.")
        val idle = run.loaded && !run.active
        OutlinedTextField(paths,{ paths = it.take(2056); report = "" },label = { Text("Relative binary paths, one per line") },
            enabled = idle,modifier = Modifier.fillMaxWidth(),maxLines = 5)
        OutlinedButton(onClick = {
            val chosen = paths.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
            report = ""
            run.launch(owner,"Inspect native binaries") {
                require(chosen.size in 1..8) { "Enter one to eight binary paths." }
                val root = (storage as? FileManagementSystem)?.rootDirectory?.toFile()
                    ?: error("Choose a private workspace for native binary inspection.")
                val abis = Build.SUPPORTED_ABIS.toSet()
                report = withContext(Dispatchers.IO) {
                    chosen.joinToString("\n\n") { path ->
                        cleaned(path).take(256) + "\n" + runCatching { inspectWorkspaceBinary(root,path,abis).report() }
                            .getOrElse { "Cannot inspect this path." }
                    }
                }
                event("Read native headers only; no binaries executed")
            }
        },enabled = idle && paths.isNotBlank()) { Text("Inspect binary headers") }
        if (report.isNotBlank()) Text(report)
    }
}
