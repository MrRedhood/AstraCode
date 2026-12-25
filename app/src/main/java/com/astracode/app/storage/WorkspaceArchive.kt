package com.astracode.app.storage

import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.UUID

/**
 * ZIP handling over WorkspaceStorage, so private workspaces and Android document
 * trees share one implementation. Contents are copied as raw bytes, not decoded
 * as text, so DOCX, source code, images, and other formats are preserved.
 *
 * WorkspaceStorage exposes bounded byte-array I/O, so each ZIP is capped at 32 MiB.
 * Extraction has an additional total expanded-data limit to reduce ZIP-bomb risk.
 */
internal object WorkspaceArchive {
    private const val MAX_ARCHIVE_BYTES = 32 * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_EXTRACTED_BYTES = 256L * 1024L * 1024L
    private const val MAX_ENTRIES = 10_000
    private const val MAX_PATH_DEPTH = 128
    private const val MAX_PATH_LENGTH = 4096

    fun createZip(
        storage: WorkspaceStorage,
        sourcePaths: List<String>,
        archivePath: String,
        archiveBasePath: String = "",
    ): String {
        val outputPath = validatePath(archivePath)
        if (sourcePaths.isEmpty()) throw IOException("Select at least one item to archive.")
        if (storage.exists(outputPath)) throw IOException("Destination already exists: $outputPath")
        requireDirectory(storage, parentPath(outputPath))

        val basePath = if (archiveBasePath.isBlank()) "" else validatePath(archiveBasePath)
        requireDirectory(storage, basePath)
        val sourceItems = normalizeSources(storage, sourcePaths)
        if (basePath.isNotEmpty() && sourceItems.any { !isSameOrChild(it.path, basePath) || it.path == basePath }) {
            throw IOException("All selected items must be inside the current folder.")
        }
        if (sourceItems.any { item ->
                outputPath == item.path ||
                    (item.type == FileEntryType.DIRECTORY && isSameOrChild(outputPath, item.path))
            }) {
            throw IOException("The archive cannot be created inside one of its selected folders.")
        }

        val output = BoundedByteArrayOutputStream(MAX_ARCHIVE_BYTES)
        ZipOutputStream(output).use { zip ->
            val seen = HashSet<String>()
            var entryCount = 0

            fun addItem(path: String, relativePath: String) {
                val item = findWorkspaceEntry(storage, path)
                    ?: throw IOException("Selected item no longer exists: $path")
                if (relativePath.isBlank() || relativePath.length > MAX_PATH_LENGTH ||
                    relativePath.split('/').size > MAX_PATH_DEPTH || relativePath == "." || relativePath.startsWith("/") ||
                    relativePath.split('/').any { it.isBlank() || it == "." || it == ".." } ||
                    WorkspaceSafety.isReservedPath(relativePath)) {
                    throw IOException("Invalid archive entry path.")
                }
                if (item.type == FileEntryType.SYMBOLIC_LINK || item.type == FileEntryType.OTHER) {
                    throw IOException("This item type cannot be archived safely: $path")
                }
                if (!seen.add(relativePath)) throw IOException("Duplicate archive entry: $relativePath")

                when (item.type) {
                    FileEntryType.DIRECTORY -> {
                        zip.putNextEntry(ZipEntry("$relativePath/"))
                        zip.closeEntry()
                        entryCount++
                        if (entryCount > MAX_ENTRIES) throw IOException("The archive has too many entries.")
                        storage.listDirectory(path).sortedBy { it.name }.forEach { child ->
                            addItem(child.path, "$relativePath/${child.name}")
                        }
                    }
                    FileEntryType.FILE -> {
                        val bytes = storage.readBytes(path)
                        if (bytes.size > MAX_ENTRY_BYTES) throw IOException("File exceeds the ZIP size limit: $path")
                        zip.putNextEntry(ZipEntry(relativePath))
                        zip.write(bytes)
                        zip.closeEntry()
                        entryCount++
                        if (entryCount > MAX_ENTRIES) throw IOException("The archive has too many entries.")
                    }
                    else -> throw IOException("This item type cannot be archived safely: $path")
                }
            }

            sourceItems.forEach { item ->
                val relativePath = relativeToBase(item.path, basePath)
                addItem(item.path, relativePath)
            }
        }

        val temporaryPath = joinPath(parentPath(outputPath), ".astracode-tmp-${UUID.randomUUID()}")
        val expectedSize = output.size()
        val archiveBytes = output.toByteArray()
        val expectedDigest = MessageDigest.getInstance("SHA-256").digest(archiveBytes)
        // A provider may report a successful move without preserving the bytes
        // or the requested filename. The caller may delete originals only once
        // a complete, exact archive is independently read back.
        var stageWritten = false
        val moved = try {
            if (storage.exists(temporaryPath)) throw IOException("ZIP staging name already exists.")
            storage.writeBytes(temporaryPath, archiveBytes)
            stageWritten = true
            storage.move(temporaryPath, outputPath, replaceExisting = false)
        } catch (error: Exception) {
            // Do not remove an unconfirmed, changed, or provider-owned stage.
            // Only a private regular file with our exact bytes can be cleaned,
            // and only by nonrecursive deletion.
            if (stageWritten && storage.storageType == com.astracode.filesystem.WorkspaceStorageType.PRIVATE) {
                runCatching {
                    val stage = storage.listDirectory(parentPath(temporaryPath))
                        .singleOrNull { it.path == temporaryPath && it.type == FileEntryType.FILE }
                    if (stage != null) {
                        val bytes = if (storage is FileManagementSystem)
                            storage.readBytesBounded(temporaryPath, expectedSize.toLong())
                        else storage.readBytes(temporaryPath)
                        if (bytes.size == expectedSize &&
                            MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(expectedDigest)) {
                            storage.delete(temporaryPath, recursive = false)
                        }
                    }
                }
            }
            if (error is InterruptedException || error is java.util.concurrent.CancellationException) throw error
            if (runCatching { storage.exists(temporaryPath) }.getOrDefault(true))
                throw IOException("ZIP publication failed. Original items were retained; staging data may remain at $temporaryPath.", error)
            throw error
        }
        try {
            val destination = findWorkspaceEntry(storage, outputPath)
            if (moved.path != outputPath || moved.type != FileEntryType.FILE ||
                destination == null || destination.path != outputPath || destination.type != FileEntryType.FILE ||
                storage.exists(temporaryPath)) {
                throw IOException("The storage provider did not confirm the exact ZIP destination.")
            }
            val bytes = if (storage is FileManagementSystem)
                storage.readBytesBounded(outputPath, expectedSize.toLong())
            else storage.readBytes(outputPath)
            if (bytes.size != expectedSize ||
                !MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(expectedDigest)) {
                throw IOException("The published ZIP bytes did not match the generated archive.")
            }
        } catch (error: Exception) {
            if (error is InterruptedException || error is java.util.concurrent.CancellationException) throw error
            // The visible destination may now belong to another writer.
            // Preserve it for inspection; never remove or overwrite it here.
            throw IOException("ZIP publication could not be verified. Original items were retained; inspect the archive destination before retrying.", error)
        }
        return outputPath
    }

    /**
     * Creates the ZIP first, then removes the selected source items. If archiving fails,
     * originals remain untouched. If a provider refuses deletion afterward, the completed
     * ZIP is retained and the caller receives a clear partial-move error.
     */
    fun moveToZip(
        storage: WorkspaceStorage,
        sourcePaths: List<String>,
        archivePath: String,
        archiveBasePath: String = "",
    ): String {
        val sources = normalizeSources(storage, sourcePaths)
        val outputPath = createZip(storage, sources.map { it.path }, archivePath, archiveBasePath)
        sources.forEach { item ->
            if (!storage.exists(item.path)) return@forEach
            try {
                storage.delete(item.path, recursive = item.type == FileEntryType.DIRECTORY)
            } catch (error: Exception) {
                throw IOException(
                    "Created $outputPath, but could not remove the original item ${item.path}. The ZIP was kept; check for remaining originals.",
                    error,
                )
            }
        }
        return outputPath
    }

    fun extractZip(
        storage: WorkspaceStorage,
        archivePath: String,
        destinationPath: String,
    ): List<String> {
        val sourcePath = validatePath(archivePath)
        val archiveEntry = findWorkspaceEntry(storage, sourcePath)
            ?: throw IOException("The ZIP archive does not exist: $sourcePath")
        if (archiveEntry.type != FileEntryType.FILE) throw IOException("The ZIP archive must be a regular file.")

        return extractZipBytes(storage, storage.readBytes(sourcePath), destinationPath)
    }

    /** Authenticate encrypted bundles before supplying their in-memory ZIP here. */
    internal fun extractZipBytes(
        storage: WorkspaceStorage,
        archiveBytes: ByteArray,
        destinationPath: String,
        maxExtractedBytes: Long = MAX_EXTRACTED_BYTES,
        maxEntries: Int = MAX_ENTRIES,
        requireFiles: Boolean = false,
        checkActive: () -> Unit = {},
        entryAllowed: (String) -> Boolean = { true },
    ): List<String> {
        val destination = validatePath(destinationPath)
        if (archiveBytes.size > MAX_ARCHIVE_BYTES) throw IOException("The ZIP archive exceeds the 32 MiB limit.")
        if (storage.exists(destination)) throw IOException("Destination already exists: $destination")
        requireDirectory(storage, parentPath(destination))

        // Never extract directly into the public destination. An outside
        // writer can create it after the initial check; rollback must not
        // recursively delete that writer's bytes.
        val stagePath = joinPath(parentPath(destination), ".astracode-extract-${UUID.randomUUID()}")
        val stage = ExtractionStage(storage,stagePath,maxEntries)
        val seen = HashSet<String>()
        var expandedBytes = 0L
        var entryCount = 0
        var publicationAttempted = false
        var publicationReturned = false
        try {
            checkActive()
            stage.createRoot()
            ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zip ->
                while (true) {
                    checkActive()
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    if (entryCount > maxEntries) throw IOException("The ZIP has too many entries.")
                    val relative = validateArchiveEntry(entry.name, entry.isDirectory)
                    if (!entryAllowed(relative)) throw SecurityException("The backup contains an excluded path.")
                    if (relative.split('/').size > MAX_PATH_DEPTH) throw IOException("The ZIP path is too deep.")
                    if (!seen.add(relative)) throw IOException("The ZIP contains a duplicate path: $relative")

                    if (entry.isDirectory) {
                        // ZIP names ending in "/" can still carry compressed data.
                        // closeEntry() would silently drain that data without the
                        // expanded-byte limit or cancellation checks. Directories
                        // must have no payload; reject on the very first byte.
                        checkActive()
                        if (zip.read() != -1) throw IOException("The ZIP directory contains file data: $relative")
                        stage.ensureDirectory(relative)
                    } else {
                        stage.ensureDirectory(parentPath(relative))
                        val entryBytes = BoundedByteArrayOutputStream(MAX_ENTRY_BYTES)
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            checkActive()
                            val read = zip.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            expandedBytes += read
                            if (expandedBytes > maxExtractedBytes) {
                                throw IOException("The ZIP expands beyond the allowed safety limit.")
                            }
                            entryBytes.write(buffer, 0, read)
                        }
                        stage.writeNewFile(relative,entryBytes.toByteArray(),checkActive)
                    }
                    zip.closeEntry()
                }
            }
            if (requireFiles && stage.fileCount == 0) throw IOException("The backup contains no files.")
            // Check exact membership, regular entry types and all recorded bytes
            // before publication. The provider receives a no-replace move only.
            stage.verifyTree(stagePath,checkActive)
            checkActive()
            if(storage.exists(destination))throw IOException("Destination already exists: $destination")
            publicationAttempted=true
            val moved=storage.move(stagePath,destination,replaceExisting=false)
            publicationReturned=true
            if(moved.path!=destination||moved.type!=FileEntryType.DIRECTORY||storage.exists(stagePath))
                throw IOException("The storage provider did not confirm the exact archive destination.")
            // After publication, cancellation or a provider error must never
            // cause a recursive deletion of the newly visible destination.
            stage.verifyTree(destination){}
        } catch (error: Exception) {
            val stagePresentBeforeCleanup=runCatching{storage.exists(stagePath)}.getOrNull()
            val publicationUncertain=publicationAttempted&&(publicationReturned||stagePresentBeforeCleanup!=true||
                storage.storageType==com.astracode.filesystem.WorkspaceStorageType.DOCUMENT_TREE)
            val retained=stage.cleanupOwned()
            val note=buildList {
                if(retained)add(if(storage.storageType==com.astracode.filesystem.WorkspaceStorageType.DOCUMENT_TREE)
                    "Extraction staging data was preserved at $stagePath because document-provider rollback cannot be guaranteed safe."
                    else "Unexpected or changed staging data was preserved at $stagePath.")
                if(publicationUncertain)add("Archive publication could not be verified. The destination was not deleted; inspect it before retrying.")
                if((publicationAttempted||retained)&&storage.storageType==com.astracode.filesystem.WorkspaceStorageType.DOCUMENT_TREE)
                    add("If your document provider cannot safely rename the staged entries, extract in a private project instead.")
            }.joinToString(" ")
            if(note.isEmpty())throw error
            if(error is java.util.concurrent.CancellationException){
                error.addSuppressed(IOException(note));throw error
            }
            val message=(error.message?:"Archive extraction failed.")+" "+note
            if(error is SecurityException)throw SecurityException(message,error)
            throw IOException(message,error)
        }
        return stage.publishedPaths(destination)
    }

    private data class ExtractionReceipt(val bytes:Int,val digest:ByteArray)

    /** The stage's paths are internal, reserved and generated here; archive
     * member names and the public destination were validated independently.
     * Only confirmed, exact byte receipts are eligible for rollback deletion. */
    private class ExtractionStage(
        private val storage:WorkspaceStorage,
        private val root:String,
        maxEntries:Int,
    ){
        private val directories=linkedSetOf<String>()
        private val files=linkedMapOf<String,ExtractionReceipt>()
        private val temporary=linkedMapOf<String,ExtractionReceipt>()
        // Count implicit parents too; an entry list containing thousands of deep
        // disjoint paths must not allocate an unbounded extraction tree.
        private val maxNodes=(maxEntries.coerceIn(1,MAX_ENTRIES)*2)+1
        val fileCount:Int get()=files.size

        private fun full(relative:String,base:String=root)=if(relative.isEmpty())base else joinPath(base,relative)

        private fun exactEntry(path:String):FileEntry?{
            val matches=storage.listDirectory(parentPath(path)).filter{it.name==fileName(path)}
            if(matches.size>1)throw IOException("Ambiguous archive path: $path")
            return matches.singleOrNull()?.also{
                if(it.path!=path)throw IOException("Provider returned a different archive path: $path")
            }
        }

        private fun checkNodeLimit(){
            if(directories.size+files.size>=maxNodes)throw IOException("The ZIP has too many files and implicit folders.")
        }

        fun createRoot(){
            if(storage.exists(root))throw IOException("Extraction staging name already exists.")
            val entry=storage.createDirectory(root)
            if(entry.path!=root||entry.type!=FileEntryType.DIRECTORY)
                throw IOException("The storage provider did not create the exact extraction staging directory.")
            directories+=""
            requireDirectoryExact(root)
        }

        private fun requireDirectoryExact(path:String){
            if(exactEntry(path)?.type!=FileEntryType.DIRECTORY)
                throw IOException("Extraction folder changed or is not a regular directory: $path")
        }

        fun ensureDirectory(relative:String){
            requireDirectoryExact(root)
            if(relative.isEmpty())return
            var current=""
            for(part in relative.split('/')){
                current=joinPath(current,part)
                val path=full(current)
                if(current !in directories){
                    checkNodeLimit()
                    if(storage.exists(path))throw IOException("Extraction folder has a conflicting item: $current")
                    val entry=storage.createDirectory(path)
                    if(entry.path!=path||entry.type!=FileEntryType.DIRECTORY)
                        throw IOException("The storage provider did not create the exact extraction folder: $current")
                    directories+=current
                }
                requireDirectoryExact(path)
            }
        }

        private fun receipt(bytes:ByteArray)=ExtractionReceipt(bytes.size,MessageDigest.getInstance("SHA-256").digest(bytes))

        private fun matches(path:String,expected:ExtractionReceipt,entry:FileEntry?=null,checkActive:()->Unit={}):Boolean{
            checkActive()
            val item=entry?:exactEntry(path)?:return false
            if(item.path!=path||item.type!=FileEntryType.FILE)return false
            val bytes=if(storage is FileManagementSystem)storage.readBytesBounded(path,expected.bytes.toLong(),checkActive)
                else storage.readBytes(path)
            return bytes.size==expected.bytes&&MessageDigest.getInstance("SHA-256").digest(bytes).contentEquals(expected.digest)
        }

        fun writeNewFile(relative:String,bytes:ByteArray,checkActive:()->Unit){
            checkNodeLimit()
            val target=full(relative)
            requireDirectoryExact(parentPath(target))
            if(storage.exists(target))throw IOException("The ZIP contains a conflicting path: $relative")
            // A competing process could populate even the hidden stage during
            // expansion. Publish each file from a random part with no replace.
            val part=joinPath(parentPath(target),".astracode-extract-part-${UUID.randomUUID()}")
            if(storage.exists(part))throw IOException("Extraction staging part already exists.")
            val expected=receipt(bytes)
            checkActive()
            storage.writeBytes(part,bytes)
            temporary[part]=expected
            if(!matches(part,expected,checkActive=checkActive))throw IOException("Extraction staging part did not match the ZIP bytes.")
            checkActive()
            if(storage.exists(target))throw IOException("The ZIP contains a conflicting path: $relative")
            val moved=storage.move(part,target,replaceExisting=false)
            if(moved.path!=target||moved.type!=FileEntryType.FILE)
                throw IOException("The storage provider did not confirm the staged file: $relative")
            files[relative]=expected
            if(storage.exists(part))throw IOException("The storage provider did not finish the staged file move: $relative")
            temporary.remove(part)
            // The exact target bytes are verified together with all other
            // staged entries before the completed tree can be published.
        }

        fun verifyTree(base:String,checkActive:()->Unit){
            if(temporary.isNotEmpty())throw IOException("Archive staging has unfinished files.")
            requireDirectoryExact(base)
            val expected=directories.associateWith{linkedMapOf<String,FileEntryType>()}
            directories.filter{it.isNotEmpty()}.forEach{relative->
                expected.getValue(parentPath(relative))[fileName(relative)]=FileEntryType.DIRECTORY
            }
            files.keys.forEach{relative->
                expected.getValue(parentPath(relative))[fileName(relative)]=FileEntryType.FILE
            }
            for((relative,children) in expected){
                checkActive()
                val directory=full(relative,base)
                requireDirectoryExact(directory)
                val actual=storage.listDirectory(directory)
                if(actual.size!=children.size||actual.map{it.name}.toSet()!=children.keys)
                    throw IOException("The archive staging or destination contains unexpected entries: $directory")
                for(item in actual){
                    checkActive()
                    val path=joinPath(directory,item.name)
                    val child=joinPath(relative,item.name)
                    if(item.path!=path||item.type!=children[item.name])
                        throw IOException("The archive contains a changed, linked or unsupported entry: $child")
                    if(item.type==FileEntryType.FILE&&!matches(path,files.getValue(child),item,checkActive))
                        throw IOException("Archive file bytes changed before verification: $child")
                }
            }
        }

        fun publishedPaths(destination:String):List<String> = files.keys.map{full(it,destination)}

        /** Cleanup cannot delete the destination, unknown children, symlinks,
         * changed files or nonempty directories, even after provider failure. */
        fun cleanupOwned():Boolean{
            if(!runCatching{storage.exists(root)}.getOrDefault(true))return false
            // A document provider may recursively delete a folder after an
            // emptiness check, or change a file after digest verification.
            // Without conditional deletion, retain the exact staging area.
            if(storage.storageType==com.astracode.filesystem.WorkspaceStorageType.DOCUMENT_TREE)return true
            if("" !in directories||runCatching{exactEntry(root)?.type}.getOrNull()!=FileEntryType.DIRECTORY)return true
            val owned=temporary.toList()+files.map{(relative,expected)->full(relative) to expected}
            for((path,expected) in owned.asReversed()){
                runCatching{
                    if(storage.exists(path)&&matches(path,expected))storage.delete(path,recursive=false)
                }
            }
            for(relative in directories.toList().asReversed()){
                val path=full(relative)
                runCatching{
                    // Never recurse: a foreign file added to a created folder
                    // remains untouched and prevents removal of that folder.
                    if(storage.exists(path)&&exactEntry(path)?.type==FileEntryType.DIRECTORY&&
                        storage.listDirectory(path).isEmpty())storage.delete(path,recursive=false)
                }
            }
            return runCatching{storage.exists(root)}.getOrDefault(true)
        }
    }

    private fun normalizeSources(storage: WorkspaceStorage, paths: List<String>): List<FileEntry> {
        val items = paths.distinct().map { path ->
            findWorkspaceEntry(storage, validatePath(path))
                ?: throw IOException("Selected item no longer exists: $path")
        }
        items.forEach { item ->
            if (item.type != FileEntryType.FILE && item.type != FileEntryType.DIRECTORY) {
                throw IOException("This item type cannot be archived safely: ${item.path}")
            }
        }
        val sorted = items.sortedBy { it.path.count { ch -> ch == '/' } }
        val retained = mutableListOf<FileEntry>()
        sorted.forEach { item ->
            if (retained.none { parent ->
                    item.path == parent.path ||
                        (parent.type == FileEntryType.DIRECTORY && isSameOrChild(item.path, parent.path))
                }) retained += item
        }
        return retained
    }

    private fun findWorkspaceEntry(storage: WorkspaceStorage, path: String): FileEntry? {
        val relative = validatePath(path)
        if (!storage.exists(relative)) return null
        val parts = relative.split('/')
        var parent = ""
        var found: FileEntry? = null
        parts.forEachIndexed { index, segment ->
            val entry = storage.listDirectory(parent).firstOrNull { it.name == segment } ?: return null
            if (index < parts.lastIndex && entry.type != FileEntryType.DIRECTORY) {
                throw IOException("Not a folder: $parent")
            }
            found = entry
            parent = joinPath(parent, segment)
        }
        return found
    }

    private fun requireDirectory(storage: WorkspaceStorage, path: String) {
        if (path.isBlank()) {
            storage.listDirectory("")
            return
        }
        val item = findWorkspaceEntry(storage, path)
            ?: throw IOException("Folder does not exist: $path")
        if (item.type != FileEntryType.DIRECTORY) throw IOException("Not a folder: $path")
    }

    private fun validatePath(rawPath: String): String {
        if (rawPath.isBlank() || rawPath.length > MAX_PATH_LENGTH || rawPath.startsWith("/") || rawPath.contains('\\') ||
            rawPath.indexOf('\u0000') >= 0) {
            throw SecurityException("Only workspace-relative paths are allowed.")
        }
        val segments = rawPath.split('/')
        if (segments.size > MAX_PATH_DEPTH ||
            segments.any { it.isBlank() || it == "." || it == ".." } ||
            WorkspaceSafety.isReservedPath(rawPath)) {
            throw SecurityException("Invalid, reserved, or excessively deep workspace path.")
        }
        return segments.joinToString("/")
    }

    private fun validateArchiveEntry(rawName: String, directory: Boolean): String {
        if (rawName.isBlank() || rawName.length > MAX_PATH_LENGTH || rawName.startsWith("/") || rawName.contains('\\') ||
            rawName.indexOf('\u0000') >= 0 || Regex("^[A-Za-z]:").containsMatchIn(rawName)) {
            throw SecurityException("The ZIP contains an unsafe path.")
        }
        val relative = if (directory) rawName.removeSuffix("/") else rawName
        val segments = relative.split('/')
        if (segments.size > MAX_PATH_DEPTH ||
            segments.any { it.isBlank() || it == "." || it == ".." } ||
            WorkspaceSafety.isReservedPath(relative)) {
            throw SecurityException("The ZIP contains an unsafe or reserved path.")
        }
        return segments.joinToString("/")
    }

    private fun relativeToBase(path: String, base: String): String {
        if (base.isBlank()) return path
        if (!isSameOrChild(path, base) || path == base) {
            throw IOException("Selected item is not inside the current folder: $path")
        }
        return path.removePrefix(base + "/")
    }

    private fun isSameOrChild(path: String, root: String): Boolean =
        path == root || path.startsWith(root + "/")

    private fun joinPath(parent: String, child: String): String =
        if (parent.isBlank()) child else "$parent/$child"

    private fun parentPath(path: String): String = path.substringBeforeLast('/', "")

    private fun fileName(path: String): String = path.substringAfterLast('/')

    private class BoundedByteArrayOutputStream(private val maxBytes: Int) : ByteArrayOutputStream() {
        private fun ensureCapacityFor(additional: Int) {
            if (additional < 0 || count > maxBytes - additional) {
                throw IOException("Archive exceeds the 32 MiB size limit.")
            }
        }

        override fun write(value: Int) {
            ensureCapacityFor(1)
            super.write(value)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            ensureCapacityFor(length)
            super.write(buffer, offset, length)
        }
    }
}
