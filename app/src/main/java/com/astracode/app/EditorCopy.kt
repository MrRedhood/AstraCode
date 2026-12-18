package com.astracode.app

import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64

private const val EDIT_LIMIT = 32 * 1024
private fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

/** The cache stores pairs of SHA-256 hashes, never file names or source text. */
internal class EditorCopyIndex {
    private val bytes = ByteArrayOutputStream()
    fun add(path: String, data: ByteArray) {
        if (data.size > EDIT_LIMIT || data.any { it == 0.toByte() }) return
        bytes.write(digest(path.toByteArray()))
        bytes.write(digest(data))
    }

    fun save(cache: File, project: String) {
        indexFile(cache, project).outputStream().buffered().use { bytes.writeTo(it) }
    }

    companion object {
        fun indexFile(cache: File, project: String): File {
            require(project.matches(Regex("project-[a-z0-9_]{6,64}"))) { "Invalid editor copy" }
            return File(cache, "copy-$project.idx")
        }

        private fun find(index: File, path: String, expected: String): Long {
            val stale = "This file changed or is missing from the export. Make a fresh copy first."
            require(index.isFile && index.length() in 64L..1_280_000L && index.length() % 64L == 0L) { stale }
            require(expected.length <= EDIT_LIMIT && expected.toByteArray().size <= EDIT_LIMIT) { "Select a file up to 32 KiB" }
            val key = digest(path.toByteArray())
            val records = index.readBytes()
            for (start in records.indices step 64) {
                if (key.indices.all { records[start + it] == key[it] }) {
                    val offset = start + 32
                    require(records.copyOfRange(offset, offset + 32).contentEquals(digest(expected.toByteArray()))) { stale }
                    return offset.toLong()
                }
            }
            error(stale)
        }

        fun verify(cache: File, project: String, file: CopyTarget, storage: WorkspaceStorage) {
            find(indexFile(cache, project), file.path, file.text)
            file.checkDisk(storage)
        }

        fun advance(cache: File, change: CopyChange) {
            val index = indexFile(cache, change.project)
            val offset = find(index, change.original.path, change.original.text)
            RandomAccessFile(index, "rw").use {
                it.seek(offset)
                it.write(digest(change.edited.toByteArray()))
            }
        }

        fun decode(raw: String): String {
            val packet = raw.trim()
            require(packet.length in 65..44_000 && packet[64] == ':') { "Incomplete editor response" }
            val data = Base64.getDecoder().decode(packet.substring(65))
            require(data.size <= EDIT_LIMIT && data.none { it == 0.toByte() }) { "Select a text file up to 32 KiB" }
            val sum = digest(data).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            check(sum == packet.substring(0, 64)) { "Transfer interrupted. Try again." }
            return data.decodeToString(throwOnInvalidSequence = true)
        }
    }
}

internal data class CopyTarget(val path: String, val text: String) {
    fun checkDisk(storage: WorkspaceStorage) {
        val data = text.toByteArray()
        val entry = storage.listDirectory(path.substringBeforeLast('/', "")).firstOrNull { it.path == path }
        check(entry != null && entry.writable && entry.type == FileEntryType.FILE && entry.sizeBytes == data.size.toLong() &&
            data.contentEquals(storage.readBytes(path))) { "The file changed or is read-only. Reopen it before importing edits." }
    }
}

internal data class CopyChange(val project: String, val original: CopyTarget, val edited: String) {
    /** Keep all of the changed span and collapse just the identical prefix and suffix. */
    fun review(): Pair<String, String> {
        val before = original.text.split('\n')
        val after = edited.split('\n')
        val count = minOf(before.size, after.size)
        var prefix = 0
        while (prefix < count && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < count - prefix && before[before.lastIndex - suffix] == after[after.lastIndex - suffix]) suffix++
        fun span(lines: List<String>) = (prefix until lines.size - suffix).joinToString("\n") { i ->
            "${i + 1}  " + lines[i].replace("\r", "␍")
        }.ifEmpty { "—" }
        return span(before) to span(after)
    }
}
