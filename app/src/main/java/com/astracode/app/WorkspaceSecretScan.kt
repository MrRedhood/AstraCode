package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.AiSecretRedactor
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.channels.Channels

internal data class SecretScanFinding(val displayPath: String,val matches: Int)
internal data class WorkspaceSecretScan(val checked: Int,val skipped: Int,val findings: List<SecretScanFinding>) {
    fun report(): String = buildString {
        appendLine("Offline credential-pattern scan · $checked files inspected, $skipped eligible files not inspected.")
        appendLine("No secret values, source excerpts or network requests.")
        if (findings.isEmpty()) appendLine("No recognized patterns in scanned files. This does not establish that the project contains no secrets.")
        else {
            appendLine("${findings.size} files contain recognized credential-like patterns. Confirm locally; false positives are possible.")
            findings.take(100).forEach { appendLine(it.displayPath + " · " + it.matches + " match(es)") }
            if (findings.size > 100) appendLine("${findings.size-100} additional matching files not displayed.")
            appendLine("If an active credential was exposed, rotate it and remove the source reference; this scan does not edit or transmit files.")
        }
    }
}

private val textSuffixes = setOf("kt","java","kts","gradle","js","mjs","cjs","ts","tsx","jsx","py","rb","rs","go","c","cpp","h","hpp",
    "sh","bash","zsh","json","xml","yaml","yml","toml","properties","ini","cfg","conf","txt","md","sql","env","pem","key","html","css","dart","swift")
internal fun secretScanPath(path: String): Boolean {
    if (path.length !in 1..240 || path.any(Char::isISOControl) || isSigningMaterial(path)) return false
    if (runCatching { WorkspaceSafety.validatePath(path) }.isFailure) return false
    val parts = path.split('/')
    if (parts.dropLast(1).any { it in setOf(".git",".gradle",".idea",".astracode","node_modules","build","dist","vendor",".venv","target",".next","__pycache__") }) return false
    val name = parts.last().lowercase()
    return name == ".env" || name.startsWith(".env.") || name in setOf(".npmrc",".netrc","dockerfile","makefile") ||
        name.substringAfterLast('.',"") in textSuffixes
}

internal fun scanSecretCandidates(candidates: Map<String,Long>,read: (String)->String?): WorkspaceSecretScan {
    val eligible = candidates.filterKeys(::secretScanPath).toSortedMap(compareBy<String> {
        val name = it.substringAfterLast('/').lowercase()
        if (name == ".env" || name.startsWith(".env.") || name.endsWith(".properties") || name in setOf(".npmrc",".netrc")) 0 else 1
    }.thenBy { it })
    var checked = 0
    var attempted = 0
    var bytes = 0L
    val findings = mutableListOf<SecretScanFinding>()
    for ((path,size) in eligible) {
        if (attempted >= 400 || bytes >= 4_194_304L) break
        if (size !in 0L..98_304L || size > 4_194_304L-bytes) continue
        // Charge the declared size before attempting the read. Never retain source or redacted content.
        bytes += size
        attempted++
        val source = read(path) ?: continue
        val actual = source.toByteArray(Charsets.UTF_8).size.toLong()
        if (actual > size || actual > 98_304L) continue
        checked++
        val result = AiSecretRedactor.redact(source)
        if (result.wasRedacted) {
            val safePath = if (AiSecretRedactor.redact(path).wasRedacted) "[path withheld: credential-like name]" else path
            findings += SecretScanFinding(safePath,result.redactionCount)
        }
    }
    return WorkspaceSecretScan(checked,eligible.size-checked,findings)
}

internal fun scanWorkspaceSecrets(storage: FileManagementSystem, files: Map<String,FileEntry>): WorkspaceSecretScan {
    val root = storage.rootDirectory.toFile().canonicalFile
    return scanSecretCandidates(files.mapValues { it.value.sizeBytes }) { path ->
        runCatching {
            val entry = files.getValue(path)
            require(entry.readable)
            val target = File(root,WorkspaceSafety.validatePath(path))
            require(target.isFile && target.canonicalFile == target.absoluteFile && target.length() == entry.sizeBytes)
            val bytes = ByteArray(entry.sizeBytes.toInt())
            Files.newByteChannel(target.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use { channel ->
                Channels.newInputStream(channel).use { input ->
                    var at = 0
                    while (at < bytes.size) {
                        val n = input.read(bytes,at,bytes.size-at)
                        require(n > 0)
                        at += n
                    }
                    require(input.read() == -1)
                }
            }
            bytes.toString(Charsets.UTF_8)
        }.getOrNull()
    }
}
