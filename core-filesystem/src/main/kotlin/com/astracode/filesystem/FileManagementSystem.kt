package com.astracode.filesystem

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Local workspace file operations for AstraCode.
 *
 * All public paths are workspace-relative. Symbolic links are deliberately not
 * followed, preventing a project entry from redirecting reads or writes outside
 * the selected workspace. Text is decoded as UTF-8 with WHATWG-compatible repair.
 * Replacements use a sibling temp file and an atomic move. New files use
 * atomic name reservation without replacement; a filesystem that forbids hard
 * links can expose an incomplete new file until its reserved write is verified.
 */
class FileManagementSystem internal constructor(
    rootDirectory: Path,
    private val options: FileSystemOptions,
    createRoot: Boolean,
    private val newFilePublisher:(Path,Path,ByteArray,()->Unit)->Unit,
) : WorkspaceStorage {
    constructor(rootDirectory:Path,options:FileSystemOptions=FileSystemOptions(),createRoot:Boolean=true):
        this(rootDirectory,options,createRoot,{staged,target,bytes,checkPaths->
            publishNewWorkspaceFile(staged,target,bytes,checkPaths)
        })
    private val root: Path
    private val rootFileKey: String?
    private val textCache = LruBufferCache<String, CachedText>(
        capacity = options.cacheCapacity,
        maxWeight = options.maxCachedTextBytes,
    ) { cached ->
        cached.snapshot.text.length.toLong() * 2L +
            cached.snapshot.repairedSpans.size.toLong() * 32L +
            cached.snapshot.path.length.toLong() * 2L
    }
    private val listeners = CopyOnWriteArrayList<(FileChangeEvent) -> Unit>()
    @Volatile private var closed = false

    init {
        val normalized = rootDirectory.toAbsolutePath().normalize()
        if(createRoot)Files.createDirectories(normalized)
        if (Files.isSymbolicLink(normalized)) {
            throw SecurityException("Workspace root must not be a symbolic link")
        }
        if(!Files.isDirectory(normalized,LinkOption.NOFOLLOW_LINKS))
            throw IOException("Workspace root does not exist or is not a directory")
        root = normalized.toRealPath()
        rootFileKey = Files.readAttributes(root,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS).fileKey()?.toString()
        requireCurrentRoot()
    }

    val rootDirectory: Path get() = root
    override val displayName: String get() = root.fileName?.toString() ?: "Workspace"
    override val storageType: WorkspaceStorageType get() = WorkspaceStorageType.PRIVATE

    override fun addChangeListener(listener: (FileChangeEvent) -> Unit): AutoCloseable {
        ensureOpen()
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    override fun exists(relativePath: String): Boolean {
        ensureOpen()
        return Files.exists(resolve(relativePath), LinkOption.NOFOLLOW_LINKS)
    }

    override fun listDirectory(relativePath: String): List<FileEntry> {
        ensureOpen()
        val directory = resolve(relativePath)
        requireDirectory(directory, relativePath)
        return Files.newDirectoryStream(directory).use { children ->
            children.mapNotNull { child ->
                // An atomic save can move its temporary file between enumeration and stat.
                // A disappearing child should not hide all the stable siblings.
                try {
                    describeEntry(child)
                } catch (_: java.nio.file.NoSuchFileException) {
                    null
                }
            }.sortedWith(compareBy<FileEntry> { it.type != FileEntryType.DIRECTORY }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
    }

    override fun scanTree(maxDepth: Int): List<FileEntry> {
        ensureOpen()
        requireCurrentRoot()
        require(maxDepth >= 0) { "maxDepth must be zero or greater" }
        val output = mutableListOf<FileEntry>()
        fun visit(directory: Path, depth: Int) {
            if (depth >= maxDepth) return
            for (entry in listDirectory(toWorkspacePath(directory))) {
                output += entry
                if (entry.type == FileEntryType.DIRECTORY) {
                    visit(resolve(entry.path), depth + 1)
                }
            }
        }
        visit(root, 0)
        return output
    }

    override fun createDirectory(relativePath: String): FileEntry {
        ensureOpen()
        val directory = resolve(relativePath)
        require(directory != root) { "Workspace root already exists" }
        createSafeParents(directory.parent)
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Path already exists: $relativePath")
        }
        Files.createDirectory(directory)
        checkContainedAndNoSymlinks(directory)
        invalidateCache(relativePath)
        publish(FileChangeEvent(FileChangeType.DIRECTORY_CREATED, normalizeRelative(relativePath)))
        return describeEntry(directory)
    }

    override fun readText(relativePath: String): TextFileSnapshot =
        readText(relativePath, options.defaultReadBufferSize)

    override fun readTextFresh(relativePath: String): TextFileSnapshot =
        readTextInternal(relativePath,options.defaultReadBufferSize,useCache=false)

    fun readText(
        relativePath: String,
        readBufferSize: Int,
    ): TextFileSnapshot = readTextInternal(relativePath,readBufferSize,useCache=true)

    private fun readTextInternal(relativePath: String, readBufferSize: Int, useCache: Boolean): TextFileSnapshot {
        ensureOpen()
        require(readBufferSize in 1..FileSystemOptions.MAX_READ_BUFFER_SIZE_BYTES) {
            "readBufferSize must be between 1 and ${FileSystemOptions.MAX_READ_BUFFER_SIZE_BYTES} bytes"
        }
        val target = resolve(relativePath)
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Not a regular file: $relativePath")
        }
        checkContainedAndNoSymlinks(target)
        val path = normalizeRelative(relativePath)

        repeat(options.concurrentReadRetries + 1) { attempt ->
            val before = fingerprint(target)
            if (before.size > options.maxFileBytes) {
                throw FileTooLargeException(path, before.size, options.maxFileBytes)
            }
            textCache[path]?.let { cached ->
                if (useCache && cached.fingerprint == before) return cached.snapshot
                textCache.remove(path)
            }

            val decoder = Utf8RepairDecoder(maxRepairSpans = options.maxRepairSpans)
            val digest=MessageDigest.getInstance("SHA-256")
            val text = StringBuilder(minOf(before.size, 64L * 1024L).toInt())
            val window = ByteArray(readBufferSize)
            var bytesRead = 0L
            Files.newInputStream(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                while (true) {
                    val count = input.read(window)
                    if (count < 0) break
                    if (count == 0) continue
                    bytesRead += count
                    if (bytesRead > options.maxFileBytes) {
                        throw FileTooLargeException(path, bytesRead, options.maxFileBytes)
                    }
                    digest.update(window,0,count)
                    text.append(decoder.decode(window, 0, count))
                }
                text.append(decoder.decode(ByteArray(0), endOfInput = true))
            }

            val after = fingerprint(target)
            if (before == after && bytesRead == after.size) {
                val snapshot = TextFileSnapshot(
                    path = path,
                    text = text.toString(),
                    sourceByteLength = bytesRead,
                    modifiedAt = after.lastModified.toInstant(),
                    hadLeadingBom = decoder.hadLeadingBom,
                    repairedSpans = decoder.repairedSpans,
                    repairedSpansTruncated = decoder.repairedSpansTruncated,
                    sourceSha256=digest.digest().hexDigest(),
                )
                textCache.put(path, CachedText(after, snapshot))
                return snapshot
            }
            textCache.remove(path)
            if (attempt == options.concurrentReadRetries) {
                throw ConcurrentFileModificationException(path)
            }
        }
        throw ConcurrentFileModificationException(path)
    }

    /**
     * Save canonical UTF-8 text via temp-file + ATOMIC_MOVE. Unpaired Unicode
     * surrogates from callers are normalized to U+FFFD before encoding.
     */
    override fun writeText(relativePath: String, text: String): TextFileWriteResult =
        writeTextInternal(relativePath,text,null)

    override fun writeTextIfAbsent(relativePath:String,text:String):TextFileWriteResult =
        writeTextInternal(relativePath,text,null,createOnly=true)

    override fun writeTextIfUnchanged(relativePath:String,text:String,expectedSourceSha256:String):TextFileWriteResult{
        require(expectedSourceSha256.matches(Regex("[a-f0-9]{64}")))
        return try{writeTextInternal(relativePath,text,expectedSourceSha256)}
        catch(conflict:WorkspaceTextConflictException){throw conflict}
        catch(error:SecurityException){throw WorkspaceTextConflictException(relativePath,"is no longer a safely accessible workspace file",error)}
    }

    private fun ByteArray.hexDigest()=joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}

    /** Stream the current raw bytes without text repair or cache lookup. This
     * is called after staging the replacement and immediately before publish. */
    private fun requireCurrentTextDigest(target:Path,path:String,expected:String){
        val actual=try{
            checkContainedAndNoSymlinks(target)
            if(!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))
                throw WorkspaceTextConflictException(path,"was removed or is no longer a regular file")
            val before=fingerprint(target)
            if(before.size>options.maxFileBytes)throw WorkspaceTextConflictException(path,"grew beyond the safe comparison limit")
            val digest=MessageDigest.getInstance("SHA-256")
            val window=ByteArray(options.defaultReadBufferSize);var count=0L
            Files.newInputStream(target,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{input->
                while(true){
                    if(Thread.currentThread().isInterrupted)throw InterruptedException("Conditional save interrupted")
                    val n=input.read(window)
                    if(n<0)break
                    if(n==0)continue
                    count+=n
                    if(count>options.maxFileBytes)throw WorkspaceTextConflictException(path,"grew beyond the safe comparison limit")
                    digest.update(window,0,n)
                }
            }
            val after=fingerprint(target)
            if(before!=after||count!=after.size)throw WorkspaceTextConflictException(path,"changed during the final save check")
            digest.digest().hexDigest()
        }catch(conflict:WorkspaceTextConflictException){throw conflict}
        catch(interrupted:InterruptedException){throw interrupted}
        catch(error:Exception){throw WorkspaceTextConflictException(path,"could not be verified before saving",error)}
        if(actual!=expected)throw WorkspaceTextConflictException(path)
    }

    private fun writeTextInternal(relativePath: String, text: String, expectedSourceSha256:String?,createOnly:Boolean=false): TextFileWriteResult {
        ensureOpen()
        val normalizedPath = normalizeRelative(relativePath)
        val target = resolve(normalizedPath)
        require(target != root) { "A file path is required, not the workspace root" }
        checkContainedAndNoSymlinks(target)
        if(createOnly&&Files.exists(target,LinkOption.NOFOLLOW_LINKS))throw java.nio.file.FileAlreadyExistsException(normalizedPath)
        if(expectedSourceSha256!=null&&!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))
            throw WorkspaceTextConflictException(normalizedPath,"was removed or is no longer a regular file")
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("Cannot write text to a non-regular file: $normalizedPath")
        }

        val (persistedText, replacedCount) = replaceUnpairedSurrogates(text)
        val bytes = persistedText.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size.toLong() > options.maxFileBytes) {
            throw FileTooLargeException(normalizedPath, bytes.size.toLong(), options.maxFileBytes)
        }

        if(expectedSourceSha256==null)createSafeParents(target.parent)
        checkContainedAndNoSymlinks(target)
        if(expectedSourceSha256!=null&&!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))
            throw WorkspaceTextConflictException(normalizedPath,"was removed or changed before staging")
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("Cannot write text to a non-regular file: $normalizedPath")
        }
        val existed = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        if(createOnly&&existed)throw java.nio.file.FileAlreadyExistsException(normalizedPath)
        val parent = target.parent ?: throw IOException("Target has no parent: $normalizedPath")
        val parentKey=if(createOnly)Files.readAttributes(parent,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS).fileKey()?.toString() else null
        val temporary = Files.createTempFile(parent, ".astracode-", ".tmp")
        val temporaryKey=if(createOnly)fingerprint(temporary).fileKey else null
        val digest=MessageDigest.getInstance("SHA-256").digest(bytes).hexDigest()
        var publishedNew=false
        var retainStage=false
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            checkContainedAndNoSymlinks(target)
            if(expectedSourceSha256!=null)requireCurrentTextDigest(target,normalizedPath,expectedSourceSha256)
            if(createOnly) {
                // Both hard-link publication and the Android-compatible
                // exclusive reservation refuse an occupied target in the kernel.
                // Retain the complete stage on any uncertain/partial result.
                fun checkNewPaths(){
                    checkContainedAndNoSymlinks(target)
                    checkContainedAndNoSymlinks(temporary)
                    if(parentKey!=null&&Files.readAttributes(parent,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS).fileKey()?.toString()!=parentKey)
                        throw IOException("New-file destination directory identity changed.")
                    if(temporaryKey!=null&&fingerprint(temporary).fileKey!=temporaryKey)
                        throw IOException("New-file staging identity changed.")
                    requireCurrentTextDigest(temporary,normalizedPath,digest)
                }
                checkNewPaths()
                retainStage=true
                try{newFilePublisher(temporary,target,bytes,::checkNewPaths)}catch(occupied:java.nio.file.FileAlreadyExistsException){
                    retainStage=false
                    throw java.nio.file.FileAlreadyExistsException(normalizedPath)
                }
                checkNewPaths()
                requireCurrentTextDigest(target,normalizedPath,digest)
                publishedNew=true
                retainStage=false
            } else {
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (unsupported: AtomicMoveNotSupportedException) {
                    throw AtomicFileOperationNotSupportedException(normalizedPath, unsupported)
                }
            }
        } catch(error:IOException) {
            if(createOnly&&retainStage)
                throw IOException("New file was not verified. Inspect the destination before retrying; recovery stage ${toWorkspacePath(temporary)} has been retained.",error)
            throw error
        } finally {
            if(createOnly) {
                // Never clean a stage through a replaced root or delete a new
                // inode at the old temporary name. If its identity is unavailable
                // or uncertain, leave the hidden stage for inspection.
                if(!retainStage)runCatching {
                    checkContainedAndNoSymlinks(temporary)
                    val sameStage=temporaryKey!=null&&fingerprint(temporary).fileKey==temporaryKey
                    val linkedStage=!sameStage&&publishedNew&&run{checkContainedAndNoSymlinks(target);Files.isSameFile(temporary,target)}
                    if(sameStage||linkedStage){
                        requireCurrentTextDigest(temporary,normalizedPath,digest)
                        Files.deleteIfExists(temporary)
                    }
                }
            } else Files.deleteIfExists(temporary)
        }

        checkContainedAndNoSymlinks(target)
        textCache.remove(normalizedPath)
        publish(FileChangeEvent(if (existed) FileChangeType.MODIFIED else FileChangeType.CREATED, normalizedPath))
        return TextFileWriteResult(normalizedPath, bytes.size.toLong(), persistedText, replacedCount,digest)
    }

    override fun readBytes(relativePath: String): ByteArray = readBytesBounded(relativePath, options.maxFileBytes)

    /**
     * A narrower caller-owned byte limit, enforced against fresh file metadata
     * before allocation and during reading. Keeps the same workspace path,
     * no-follow and before/after fingerprint checks as ordinary binary reads.
     */
    fun readBytesBounded(relativePath: String, maxBytes: Long, checkActive: () -> Unit = {}): ByteArray {
        require(maxBytes >= 0)
        checkActive()
        ensureOpen()
        val path = normalizeRelative(relativePath)
        val target = resolve(path)
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Not a regular file: $path")
        }
        checkContainedAndNoSymlinks(target)

        val maximumArrayBytes = minOf(options.maxFileBytes, maxBytes, Int.MAX_VALUE.toLong())
        repeat(options.concurrentReadRetries + 1) { attempt ->
            checkActive()
            val before = fingerprint(target)
            if (before.size > maximumArrayBytes) {
                throw FileTooLargeException(path, before.size, maximumArrayBytes)
            }

            // ByteArray is Int-indexed, so reject sizes that cannot be represented.
            val expectedSize = before.size
            val bytes = ByteArray(expectedSize.toInt())
            val window = ByteArray(minOf(options.defaultReadBufferSize, maximumArrayBytes.coerceAtLeast(1L).toInt()))
            var bytesRead = 0L
            var exceededInitialSize = false
            Files.newInputStream(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                while (true) {
                    checkActive()
                    val count = input.read(window)
                    if (count < 0) break
                    if (count == 0) continue
                    val nextBytesRead = bytesRead + count
                    if (nextBytesRead > maximumArrayBytes) {
                        throw FileTooLargeException(path, nextBytesRead, maximumArrayBytes)
                    }
                    if (nextBytesRead > expectedSize) {
                        exceededInitialSize = true
                        break
                    }
                    System.arraycopy(window, 0, bytes, bytesRead.toInt(), count)
                    bytesRead = nextBytesRead
                }
            }

            checkActive()
            val after = fingerprint(target)
            if (!exceededInitialSize && before == after && bytesRead == after.size) {
                return bytes
            }
            if (attempt == options.concurrentReadRetries) {
                throw ConcurrentFileModificationException(path)
            }
        }
        throw ConcurrentFileModificationException(path)
    }

    override fun writeBytes(relativePath: String, bytes: ByteArray) {
        ensureOpen()
        val path = normalizeRelative(relativePath)
        val target = resolve(path)
        require(target != root) { "A file path is required, not the workspace root" }
        if (bytes.size.toLong() > options.maxFileBytes) {
            throw FileTooLargeException(path, bytes.size.toLong(), options.maxFileBytes)
        }
        checkContainedAndNoSymlinks(target)
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("Cannot write bytes to a non-regular file: $path")
        }
        createSafeParents(target.parent)
        checkContainedAndNoSymlinks(target)
        val existed = Files.exists(target, LinkOption.NOFOLLOW_LINKS)
        val parent = target.parent ?: throw IOException("Target has no parent: $path")
        val temporary = Files.createTempFile(parent, ".astracode-copy-", ".tmp")
        try {
            FileChannel.open(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            checkContainedAndNoSymlinks(target)
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (unsupported: AtomicMoveNotSupportedException) {
                throw AtomicFileOperationNotSupportedException(path, unsupported)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
        checkContainedAndNoSymlinks(target)
        textCache.remove(path)
        publish(FileChangeEvent(if (existed) FileChangeType.MODIFIED else FileChangeType.CREATED, path))
    }

    override fun move(sourcePath: String, targetPath: String, replaceExisting: Boolean): FileEntry {
        ensureOpen()
        val sourceName = normalizeRelative(sourcePath)
        val targetName = normalizeRelative(targetPath)
        val source = resolve(sourceName)
        val target = resolve(targetName)
        require(source != root && target != root) { "Workspace root cannot be moved or replaced" }
        if (!Files.exists(source, LinkOption.NOFOLLOW_LINKS)) throw IOException("Source does not exist: $sourceName")
        checkContainedAndNoSymlinks(source)
        createSafeParents(target.parent)
        checkContainedAndNoSymlinks(target)
        if (!replaceExisting && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Target already exists: $targetName")
        }
        try {
            if (replaceExisting) {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                // ATOMIC_MOVE may replace an existing target in a provider-specific way,
                // even without REPLACE_EXISTING. The plain move preserves no-overwrite semantics.
                Files.move(source, target)
            }
        } catch (unsupported: AtomicMoveNotSupportedException) {
            throw AtomicFileOperationNotSupportedException(targetName, unsupported)
        }
        invalidateCache(sourceName)
        invalidateCache(targetName)
        publish(FileChangeEvent(FileChangeType.MOVED, targetName, sourceName))
        return describeEntry(target)
    }

    override fun delete(relativePath: String, recursive: Boolean) {
        ensureOpen()
        val normalizedPath = normalizeRelative(relativePath)
        val target = resolve(normalizedPath)
        require(target != root) { "Workspace root cannot be deleted" }
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return
        checkContainedAndNoSymlinks(target)
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS) && recursive) {
            Files.walkFileTree(target, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                    if (error != null) throw error
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
        } else {
            Files.delete(target)
        }
        invalidateCache(normalizedPath)
        publish(FileChangeEvent(FileChangeType.DELETED, normalizedPath))
    }

    override fun close() {
        if (closed) return
        closed = true
        textCache.clear()
        listeners.clear()
    }

    private fun resolve(relativePath: String): Path {
        ensureOpen()
        val candidatePath = try {
            Paths.get(relativePath.ifEmpty { "." })
        } catch (error: Exception) {
            throw IllegalArgumentException("Invalid workspace-relative path", error)
        }
        if (candidatePath.isAbsolute) throw SecurityException("Absolute paths are not allowed")
        if (relativePath.indexOf('\u0000') >= 0 || relativePath.contains('\\')) {
            throw SecurityException("Invalid path character in workspace path")
        }
        val candidate = root.resolve(candidatePath).normalize()
        if (!candidate.startsWith(root)) throw SecurityException("Path escapes the workspace: $relativePath")
        checkContainedAndNoSymlinks(candidate)
        return candidate
    }

    /** The workspace's canonical root is pinned at open. Checking only its
     * descendants is insufficient: a terminal can rename the entire root and
     * replace it with a link. A missing child then has no real path to check,
     * and staging or creating it would write into a different project. Check
     * the root itself before every adapter path operation and before publish.
     * A file key further rejects replacement by a different ordinary directory
     * on providers that expose it. This is not an OS-level race-proof sandbox. */
    private fun requireCurrentRoot() {
        try {
            val attributes=Files.readAttributes(root,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
            if(!attributes.isDirectory||attributes.isSymbolicLink||root.toRealPath()!=root||
                (rootFileKey!=null&&attributes.fileKey()?.toString()!=rootFileKey)) {
                throw SecurityException("Workspace root changed. Reopen the workspace before using its files.")
            }
        } catch (error:IOException) {
            throw SecurityException("Workspace root is no longer accessible. Reopen the workspace before using its files.",error)
        }
    }

    private fun checkContainedAndNoSymlinks(path: Path) {
        requireCurrentRoot()
        if (!path.toAbsolutePath().normalize().startsWith(root)) {
            throw SecurityException("Path escapes the workspace: $path")
        }
        var current = root
        val relative = root.relativize(path.toAbsolutePath().normalize())
        for (segment in relative) {
            current = current.resolve(segment)
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(current)) throw SecurityException("Symbolic links are not allowed in workspace paths: $current")
                val actual = current.toRealPath()
                if (!actual.startsWith(root)) throw SecurityException("Resolved path escapes the workspace: $current")
            }
        }
    }

    private fun createSafeParents(parent: Path?) {
        requireCurrentRoot()
        if (parent == null) throw IOException("Target has no parent")
        if (!parent.toAbsolutePath().normalize().startsWith(root)) {
            throw SecurityException("Parent directory escapes the workspace: $parent")
        }
        var current = root
        val relative = root.relativize(parent.toAbsolutePath().normalize())
        for (segment in relative) {
            current = current.resolve(segment)
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(current)) throw SecurityException("Symbolic links are not allowed: $current")
                if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) throw IOException("Not a directory: $current")
                if (!current.toRealPath().startsWith(root)) throw SecurityException("Directory escapes the workspace: $current")
            } else {
                Files.createDirectory(current)
                publish(FileChangeEvent(FileChangeType.DIRECTORY_CREATED, toWorkspacePath(current)))
            }
        }
    }

    private fun requireDirectory(path: Path, displayPath: String) {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw IOException("Not a directory: ${displayPath.ifEmpty { "." }}")
        }
    }

    private fun describeEntry(path: Path): FileEntry {
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val type = when {
            attrs.isSymbolicLink -> FileEntryType.SYMBOLIC_LINK
            attrs.isDirectory -> FileEntryType.DIRECTORY
            attrs.isRegularFile -> FileEntryType.FILE
            else -> FileEntryType.OTHER
        }
        return FileEntry(
            path = toWorkspacePath(path),
            name = path.fileName?.toString() ?: "",
            type = type,
            sizeBytes = if (type == FileEntryType.FILE) attrs.size() else 0L,
            modifiedAt = attrs.lastModifiedTime().toInstant(),
            readable = type != FileEntryType.SYMBOLIC_LINK && Files.isReadable(path),
            writable = type != FileEntryType.SYMBOLIC_LINK && Files.isWritable(path),
            createdAt = attrs.creationTime().toInstant(),
        )
    }

    private fun toWorkspacePath(path: Path): String =
        root.relativize(path.toAbsolutePath().normalize()).toString().replace(path.fileSystem.separator, "/")

    private fun normalizeRelative(path: String): String {
        val resolved = resolve(path)
        if (resolved == root) throw IllegalArgumentException("A non-root path is required")
        return toWorkspacePath(resolved)
    }

    private fun fingerprint(path: Path): Fingerprint {
        checkContainedAndNoSymlinks(path)
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if(!attrs.isRegularFile)throw IOException("Not a regular file")
        return Fingerprint(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey()?.toString())
    }

    private fun invalidateCache(path: String) {
        val normalized = path.trimEnd('/')
        textCache.removeIf { cachedPath ->
            cachedPath == normalized || cachedPath.startsWith("$normalized/")
        }
    }

    private fun publish(event: FileChangeEvent) {
        for (listener in listeners) {
            try {
                listener(event)
            } catch (_: Exception) {
                // A broken UI observer must not roll back a successful disk operation.
            }
        }
    }

    private fun replaceUnpairedSurrogates(text: String): Pair<String, Int> {
        var replacements = 0
        val output = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val current = text[index]
            when {
                Character.isHighSurrogate(current) -> {
                    if (index + 1 < text.length && Character.isLowSurrogate(text[index + 1])) {
                        output.append(current).append(text[index + 1])
                        index += 2
                    } else {
                        output.append('\uFFFD')
                        replacements++
                        index++
                    }
                }
                Character.isLowSurrogate(current) -> {
                    output.append('\uFFFD')
                    replacements++
                    index++
                }
                else -> {
                    output.append(current)
                    index++
                }
            }
        }
        return output.toString() to replacements
    }

    private fun ensureOpen() {
        check(!closed) { "FileManagementSystem has been closed" }
    }

    private data class Fingerprint(val size: Long, val lastModified: FileTime, val fileKey: String?)
    private data class CachedText(val fingerprint: Fingerprint, val snapshot: TextFileSnapshot)
}


/**
 * Prefer a completed inode published through a hard link. Android app
 * sandboxes and some filesystems deny links even in private directories.
 * Only a known access/unsupported error permits the alternative: reserve
 * an absent name atomically using CREATE_NEW, write through that descriptor
 * and verify the path before the caller reports success.
 *
 * The reservation is visible while writing; a crash can leave partial bytes.
 * Neither this helper nor its caller removes an uncertain destination, and the
 * caller retains the already-forced recovery stage on uncertain publication.
 */
internal fun publishNewWorkspaceFile(
    staged:Path,
    target:Path,
    bytes:ByteArray,
    checkPaths:()->Unit={},
    createLink:(Path,Path)->Unit={destination,source->Files.createLink(destination,source);Unit},
    writeReserved:(FileChannel,ByteArray)->Unit={channel,contents->
        val buffer=ByteBuffer.wrap(contents)
        while(buffer.hasRemaining())channel.write(buffer)
    },
) {
    require(staged.parent==target.parent){"New-file staging must use the destination directory."}
    if(!Files.isRegularFile(staged,LinkOption.NOFOLLOW_LINKS))throw IOException("New-file stage is not a regular file.")
    checkPaths()
    try {
        createLink(target,staged)
        return
    } catch(occupied:java.nio.file.FileAlreadyExistsException){
        throw occupied
    } catch(_:UnsupportedOperationException){
        // Links are unsupported, but exclusive reservation may be supported.
    } catch(_:java.nio.file.AccessDeniedException){
        // Android SELinux can prohibit links while allowing normal file writes.
    } catch(error:java.nio.file.FileSystemException){
        // Some NIO providers report the same explicit link denial as a generic
        // FileSystemException. Do not retry unrelated or ambiguous I/O errors.
        val reason=error.reason?.lowercase(java.util.Locale.ROOT)
        if(reason !in setOf("operation not permitted","permission denied","operation not supported","not supported"))
            throw IOException("Could not safely create the new file. Inspect the destination before retrying.",error)
    } catch(error:IOException){
        throw IOException("Could not safely create the new file. Inspect the destination before retrying.",error)
    }
    checkPaths()
    // The NOFOLLOW and CREATE_NEW options are essential: this call must not
    // open an existing destination, regardless of the earlier absence check.
    val channel=FileChannel.open(target,StandardOpenOption.WRITE,StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS)
    try{
        channel.use {
            checkPaths()
            val original=Files.readAttributes(target,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
            if(!original.isRegularFile)throw IOException("New-file reservation is not a regular file.")
            val key=original.fileKey()?.toString()
            writeReserved(it,bytes)
            it.force(true)
            checkPaths()
            val current=Files.readAttributes(target,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
            if(!current.isRegularFile||(key!=null&&current.fileKey()?.toString()!=key))
                throw IOException("New-file reservation identity changed.")
        }
    }catch(error:IOException){
        // A failure after CREATE_NEW may have left a visible reservation.
        // It must not be mistaken for an ordinary occupied-name refusal.
        throw IOException("New-file reservation was not completed or verified.",error)
    }
}
