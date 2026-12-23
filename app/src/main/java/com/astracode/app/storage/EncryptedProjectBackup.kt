package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned, authenticated offline source backup. No plaintext archive is written to storage. */
internal object EncryptedProjectBackup {
    private val magic = byteArrayOf(65, 83, 84, 82, 65, 66, 75, 1)
    private const val SALT = 16
    private const val IV = 12
    private const val TAG = 16
    private const val HEADER = 8 + SALT + IV
    private const val ITERATIONS = 600_000
    internal const val MAX_SOURCE_BYTES = 16 * 1024 * 1024
    private const val MAX_ZIP_BYTES = 20 * 1024 * 1024
    internal const val MAX_BUNDLE_BYTES = MAX_ZIP_BYTES + HEADER + TAG
    private const val MAX_ENTRIES = 5000
    private val random = SecureRandom()
    private val excluded = setOf(".git", ".gradle", ".idea", ".dart_tool", "node_modules", "build", "dist",
        ".next", ".venv", "__pycache__", "target", "key.properties", "local.properties")
    data class Result(val encrypted: ByteArray, val files: Int, val skipped: Int)

    // Source only: exclude known generated/developer machine state and signing material.
    private fun omit(path: String): Boolean {
        val parts = path.lowercase(Locale.ROOT).split('/')
        return WorkspaceSafety.isReservedPath(path) || parts.any { it in excluded } ||
            parts.last().let { it.endsWith(".jks") || it.endsWith(".keystore") || it.endsWith(".p12") ||
                it.endsWith(".pfx") || it.endsWith(".astrabackup") }
    }

    private fun validatePassphrase(passphrase: CharArray) {
        require(passphrase.size in 12..256) { "Use a passphrase of 12–256 characters." }
    }

    fun create(storage: WorkspaceStorage, passphrase: CharArray, checkActive: () -> Unit = {}): Result =
        WorkspaceSafety.withPathLocks(storage, listOf("")) { createLocked(storage, passphrase, checkActive) }

    private fun createLocked(storage: WorkspaceStorage, passphrase: CharArray, checkActive: () -> Unit): Result {
        validatePassphrase(passphrase)
        val output = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                require(len <= MAX_ZIP_BYTES - count) { "Backup ZIP exceeds 20 MiB." }
                super.write(b, off, len)
            }
            override fun write(b: Int) {
                require(count < MAX_ZIP_BYTES) { "Backup ZIP exceeds 20 MiB." }
                super.write(b)
            }
        }
        var files = 0
        var skipped = 0
        var visited = 0
        var total = 0L
        val seen = HashSet<String>()
        ZipOutputStream(output).use { zip ->
            fun visit(parent: String, depth: Int) {
                require(depth <= 128) { "Backup path is too deep." }
                checkActive()
                val before = storage.listDirectory(parent).sortedBy { it.name }
                before.forEach { item ->
                    checkActive()
                    require(++visited <= MAX_ENTRIES) { "Backup exceeds 5,000 entries." }
                    val path = if (parent.isEmpty()) item.name else "$parent/${item.name}"
                    require(item.path == path && item.name.isNotBlank() && item.name != "." && item.name != ".." &&
                        '/' !in item.name && '\\' !in item.name && '\u0000' !in item.name &&
                        path.length <= 4096 && !Regex("^[A-Za-z]:").containsMatchIn(path) && seen.add(path)) {
                        "Unsafe or duplicate project path."
                    }
                    if (omit(path) || item.type !in setOf(FileEntryType.FILE, FileEntryType.DIRECTORY)) {
                        skipped++
                    } else if (item.type == FileEntryType.DIRECTORY) {
                        zip.putNextEntry(ZipEntry("$path/"))
                        zip.closeEntry()
                        visit(path, depth + 1)
                    } else {
                        require(item.sizeBytes in 0..(MAX_SOURCE_BYTES - total)) { "Backup source exceeds 16 MiB." }
                        val bytes = storage.readBytes(path)
                        try {
                            require(bytes.size.toLong() == item.sizeBytes &&
                                bytes.size <= MAX_SOURCE_BYTES - total) { "A file changed or backup exceeds 16 MiB. Retry with editing stopped." }
                            total += bytes.size
                            zip.putNextEntry(ZipEntry(path))
                            zip.write(bytes)
                            zip.closeEntry()
                            files++
                        } finally { bytes.fill(0) }
                    }
                }
                val after = storage.listDirectory(parent).sortedBy { it.name }
                fun stable(entries: List<com.astracode.filesystem.FileEntry>) = entries.filterNot { omit(it.path) }
                    .map { listOf(it.path, it.type, it.sizeBytes, it.modifiedAt) }
                require(stable(before) == stable(after)) { "Project contents changed during backup. Retry with editing stopped." }
            }
            visit("", 1)
        }
        require(files > 0) { "No eligible source files to back up." }
        checkActive()
        val archive = output.toByteArray()
        try {
            return Result(seal(archive, passphrase), files, skipped)
        } finally { archive.fill(0) }
    }

    private fun cipher(mode: Int, passphrase: CharArray, header: ByteArray): Cipher {
        validatePassphrase(passphrase)
        val salt = header.copyOfRange(magic.size, magic.size + SALT)
        val nonce = header.copyOfRange(magic.size + SALT, HEADER)
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
                updateAAD(header)
            }
        } finally { key.fill(0) }
    }

    internal fun seal(archive: ByteArray, passphrase: CharArray): ByteArray {
        require(archive.size <= MAX_ZIP_BYTES)
        val header = magic + ByteArray(SALT + IV).also(random::nextBytes)
        return header + cipher(Cipher.ENCRYPT_MODE, passphrase, header).doFinal(archive)
    }

    fun restore(storage: WorkspaceStorage, bundle: ByteArray, passphrase: CharArray,
                destination: String, checkActive: () -> Unit = {}): List<String> {
        validatePassphrase(passphrase)
        require(bundle.size in (HEADER + TAG + 4)..MAX_BUNDLE_BYTES &&
            bundle.copyOfRange(0, magic.size).contentEquals(magic)) { "Unsupported or incomplete Astra backup." }
        require(!storage.exists(destination)) { "Restore requires a new folder." }
        val header = bundle.copyOfRange(0, HEADER)
        // doFinal verifies the tag before any decrypted bytes are used.
        val archive = try { cipher(Cipher.DECRYPT_MODE, passphrase, header).doFinal(bundle, HEADER, bundle.size - HEADER) }
            catch (_: java.security.GeneralSecurityException) {
                throw IOException("Backup authentication failed. Check passphrase and file integrity.")
            }
        return try {
            checkActive()
            require(archive.size >= 4 && archive[0] == 80.toByte() && archive[1] == 75.toByte() &&
                archive[2] == 3.toByte() && archive[3] == 4.toByte()) { "Invalid authenticated backup archive." }
            WorkspaceSafety.withPathLocks(storage, listOf(destination)) {
                checkActive()
                WorkspaceArchive.extractZipBytes(storage, archive, destination, MAX_SOURCE_BYTES.toLong(), maxEntries = MAX_ENTRIES,
                    requireFiles = true, checkActive = checkActive, entryAllowed = { !omit(it) })
            }
        } finally { archive.fill(0) }
    }

    fun readBundle(input: InputStream): ByteArray {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) throw IOException("Backup document returned no data.")
            require(n <= MAX_BUNDLE_BYTES - bytes.size()) { "Encrypted backup exceeds size limit." }
            bytes.write(buffer, 0, n)
        }
        return bytes.toByteArray()
    }
}
