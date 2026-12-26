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

    /** Create only at a new path. Reject observed occupied destinations and
     * confirm the exact requested display name; a normalized alias is not
     * success. The native adapter publishes atomically without replacing a
     * competing writer. Document providers verify identity/bytes but cannot
     * promise an OS-level no-replace race guarantee. Unsupported adapters fail
     * closed rather than falling back to the ordinary overwrite method. */
    fun writeTextIfAbsent(relativePath:String,text:String):TextFileWriteResult =
        throw UnsupportedOperationException("This storage cannot safely create a file without replacing existing data.")

    /** Replace existing text only if its exact bytes still match the loaded
     * baseline. Concrete private/SAF adapters recheck near actual publication;
     * a custom adapter without a raw-byte receipt must fail closed. */
    fun writeTextIfUnchanged(relativePath:String,text:String,expectedSourceSha256:String):TextFileWriteResult{
        require(expectedSourceSha256.matches(Regex("[a-f0-9]{64}")))
        val current=try{readTextFresh(relativePath)}catch(error:Exception){
            if(error is InterruptedException||error is java.util.concurrent.CancellationException)throw error
            throw WorkspaceTextConflictException(relativePath,"could not be verified before saving",error)
        }
        if(current.sourceSha256!=expectedSourceSha256)throw WorkspaceTextConflictException(relativePath)
        return writeText(relativePath,text)
    }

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
