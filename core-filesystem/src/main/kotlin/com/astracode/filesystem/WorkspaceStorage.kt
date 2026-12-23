package com.astracode.filesystem

/**
 * Storage-neutral contract consumed by the editor and file-browser UI.
 *
 * Paths are relative to the selected workspace root, never absolute host paths.
 * Implementations may use a private filesystem directory or a user-granted
 * Android document tree. Providers may offer different guarantees; callers
 * should rely only on the behavior promised by each implementation.
 */
enum class WorkspaceStorageType { PRIVATE, DOCUMENT_TREE }

interface WorkspaceStorage : AutoCloseable {
    val displayName: String
    val storageType: WorkspaceStorageType

    fun addChangeListener(listener: (FileChangeEvent) -> Unit): AutoCloseable
    fun exists(relativePath: String): Boolean
    fun listDirectory(relativePath: String = ""): List<FileEntry>
    fun createDirectory(relativePath: String): FileEntry
    fun readText(relativePath: String): TextFileSnapshot

    /** Fresh source bytes for integrity, transaction and credential guards. */
    fun readTextFresh(relativePath: String): TextFileSnapshot = readText(relativePath)
    fun writeText(relativePath: String, text: String): TextFileWriteResult

    /** Read the exact bytes of a regular file without text decoding. */
    fun readBytes(relativePath: String): ByteArray {
        throw UnsupportedOperationException("Binary reads are not supported by this storage adapter.")
    }

    /** Write exact bytes to a regular file without text encoding. */
    fun writeBytes(relativePath: String, bytes: ByteArray) {
        throw UnsupportedOperationException("Binary writes are not supported by this storage adapter.")
    }
    fun move(sourcePath: String, targetPath: String, replaceExisting: Boolean = false): FileEntry
    fun delete(relativePath: String, recursive: Boolean = false)

    fun scanTree(maxDepth: Int = Int.MAX_VALUE): List<FileEntry> {
        require(maxDepth >= 0) { "maxDepth must be zero or greater" }
        val output = mutableListOf<FileEntry>()
        fun visit(directory: String, depth: Int) {
            if (depth >= maxDepth) return
            for (entry in listDirectory(directory)) {
                output += entry
                if (entry.type == FileEntryType.DIRECTORY) visit(entry.path, depth + 1)
            }
        }
        visit("", 0)
        return output
    }

    override fun close()
}
