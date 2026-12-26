package com.astracode.app.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.astracode.app.normalizeNewTextFileName
import com.astracode.app.localDevelopmentDocumentAuthority
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.filesystem.FileChangeEvent
import com.astracode.filesystem.FileChangeType
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileSystemOptions
import com.astracode.filesystem.FileTooLargeException
import com.astracode.filesystem.TextFileSnapshot
import com.astracode.filesystem.TextFileWriteResult
import com.astracode.filesystem.Utf8RepairDecoder
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.filesystem.WorkspaceStorageType
import com.astracode.filesystem.WorkspaceTextConflictException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Keep one lease for the complete managed provider operation. The exact
 * built-in local authorities are already shared with standalone document and
 * archive reads; selecting a document is not permission to bypass AstraOffline. */
internal inline fun <T> guardedDocumentTreeAccess(uri:Uri,action:()->T):T{
    require(uri.scheme==ContentResolver.SCHEME_CONTENT&&!uri.authority.isNullOrBlank()){"Choose a valid Android document tree."}
    return if(localDevelopmentDocumentAuthority(uri.authority))action()
    else AstraOfflineNetwork.beginExternal().use{action()}
}

/**
 * Workspace adapter for a tree selected with ACTION_OPEN_DOCUMENT_TREE.
 *
 * Reads/writes use ContentResolver and the document provider's URIs. Providers
 * do not promise atomic replacement, so this adapter does not claim that saving
 * is atomic (unlike the private-filesystem implementation).
 */
class SafWorkspaceStorage internal constructor(
    context: Context,
    val treeUri: Uri,
    private val options: FileSystemOptions,
    rootFactory:(Context,Uri)->DocumentFile?,
) : WorkspaceStorage {
    constructor(context:Context,treeUri:Uri,options:FileSystemOptions=FileSystemOptions()):
        this(context,treeUri,options,{ctx,uri->DocumentFile.fromTreeUri(ctx,uri)})
    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val root: DocumentFile
    override val displayName:String
    private val listeners = CopyOnWriteArrayList<(FileChangeEvent) -> Unit>()

    @Volatile
    private var closed = false

    init {
        val opened=guardedDocumentTreeAccess(treeUri){
            val chosen=rootFactory(appContext,treeUri)
                ?:throw IOException("The selected URI is not an accessible document tree.")
            if (!chosen.exists() || !chosen.isDirectory) {
                throw IOException("The selected workspace folder no longer exists.")
            }
            if (!chosen.canRead()) {
                throw SecurityException("AstraCode no longer has permission to read this folder. Select it again.")
            }
            chosen to (chosen.name?.takeIf { it.isNotBlank() } ?: "External folder")
        }
        root=opened.first
        // No provider query in Compose rendering or navigation while offline.
        // A changed external folder name is refreshed on the next explicit open.
        displayName=opened.second
    }

    private inline fun <T> providerAccess(action:()->T):T{
        ensureOpen()
        return guardedDocumentTreeAccess(treeUri,action)
    }

    override val storageType: WorkspaceStorageType
        get() = WorkspaceStorageType.DOCUMENT_TREE

    override fun addChangeListener(listener: (FileChangeEvent) -> Unit): AutoCloseable {
        ensureOpen()
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    override fun exists(relativePath: String): Boolean {
        return providerAccess{
            ensureOpen()
            return@providerAccess find(relativePath) != null
        }
    }

    override fun listDirectory(relativePath: String): List<FileEntry> {
        return providerAccess{
            ensureOpen()
            val directory = resolve(relativePath)
            if (!directory.isDirectory) {
                throw IOException("Not a directory: " + relativePath.ifEmpty { displayName })
            }
            if (!directory.canRead()) throw SecurityException("Cannot read folder: $relativePath")

            return@providerAccess directory.listFiles()
                .map { child ->
                    val childName = child.name ?: child.uri.lastPathSegment ?: "unnamed"
                    describe(child, join(relativePath, childName))
                }
                .sortedWith(
                    compareBy<FileEntry> { it.type != FileEntryType.DIRECTORY }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
                )
        }
    }

    /** Read-only, bounded metadata inspection of retained backup-shaped names.
     * Avoid DocumentFile.listFiles() swallowing a failed provider listing or
     * allocating an unbounded array; no backup contents are opened. */
    internal fun listRecoveryCopies(): RecoveryCopyInventory = providerAccess {
        inventoryRecoveryCopies(root.uri.toString()) { identity, limit ->
            val folderUri = Uri.parse(identity)
            if (folderUri.scheme == ContentResolver.SCHEME_FILE) {
                // RawDocumentFile is used by the local Android storage fixtures.
                val folder = java.nio.file.Paths.get(requireNotNull(folderUri.path))
                val noFollow = java.nio.file.LinkOption.NOFOLLOW_LINKS
                if (!java.nio.file.Files.isDirectory(folder, noFollow))
                    throw IOException("The recovery folder is no longer a regular directory.")
                val rows = mutableListOf<RecoveryInventoryRow>()
                java.nio.file.Files.newDirectoryStream(folder).use { entries ->
                    for (child in entries) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        if (rows.size == limit) return@inventoryRecoveryCopies RecoveryInventoryPage(rows, false)
                        val attributes = java.nio.file.Files.readAttributes(
                            child, java.nio.file.attribute.BasicFileAttributes::class.java, noFollow,
                        )
                        val type = when {
                            attributes.isRegularFile -> FileEntryType.FILE
                            attributes.isDirectory -> FileEntryType.DIRECTORY
                            else -> FileEntryType.OTHER
                        }
                        rows += RecoveryInventoryRow(
                            Uri.fromFile(child.toFile()).toString(), child.fileName.toString(),
                            type, attributes.size().takeIf { type == FileEntryType.FILE },
                        )
                    }
                }
                RecoveryInventoryPage(rows, true)
            } else {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                    folderUri, DocumentsContract.getDocumentId(folderUri),
                )
                val projection = arrayOf(
                    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                    Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
                )
                val cursor = resolver.query(childrenUri, projection, null, null, null)
                    ?: throw IOException("The provider could not list the recovery folder.")
                cursor.use {
                    if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false))
                        throw IOException("The recovery folder listing is still loading. Try again.")
                    val id = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
                    val name = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
                    val mime = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                    val flags = it.getColumnIndexOrThrow(Document.COLUMN_FLAGS)
                    val size = it.getColumnIndexOrThrow(Document.COLUMN_SIZE)
                    val rows = mutableListOf<RecoveryInventoryRow>()
                    while (it.moveToNext()) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        if (rows.size == limit) return@inventoryRecoveryCopies RecoveryInventoryPage(rows, false)
                        val documentId = it.getString(id)?.takeIf { value -> value.isNotBlank() }
                            ?: throw IOException("The provider returned a document without an identity.")
                        val displayName = it.getString(name)
                            ?: throw IOException("The provider returned an unnamed document.")
                        val mimeType = it.getString(mime)
                            ?: throw IOException("The provider returned an unknown document type.")
                        if (it.isNull(flags)) throw IOException("The provider did not report document capabilities.")
                        val type = when {
                            mimeType == Document.MIME_TYPE_DIR -> FileEntryType.DIRECTORY
                            (it.getLong(flags) and Document.FLAG_VIRTUAL_DOCUMENT.toLong()) != 0L -> FileEntryType.OTHER
                            else -> FileEntryType.FILE
                        }
                        rows += RecoveryInventoryRow(
                            DocumentsContract.buildDocumentUriUsingTree(folderUri, documentId).toString(),
                            displayName, type,
                            if (type == FileEntryType.FILE && !it.isNull(size)) it.getLong(size) else null,
                        )
                    }
                    RecoveryInventoryPage(rows, !it.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false))
                }
            }
        }
    }

    override fun createDirectory(relativePath: String): FileEntry {
        return providerAccess{
            ensureOpen()
            val parts = segments(relativePath)
            if (parts.isEmpty()) throw IllegalArgumentException("A subfolder name is required.")
            val parent = resolveParent(parts, createParents = true)
            val name = parts.last()
            if (parent.findFile(name) != null) throw IOException("Path already exists: $relativePath")
            val created = parent.createDirectory(name)
                ?: throw IOException("The selected storage provider could not create folder '$name'.")
            val canonicalPath = parts.joinToString("/")
            publish(FileChangeEvent(FileChangeType.DIRECTORY_CREATED, canonicalPath))
            return@providerAccess describe(created, canonicalPath)
        }
    }

    override fun readText(relativePath: String): TextFileSnapshot {
        return providerAccess{
            ensureOpen()
            val path = normalizedPath(relativePath)
            val document = resolve(path)
            if (document.isDirectory || !document.isFile || document.isVirtual) {
                throw IOException("Not a readable text file: $path")
            }
            if (!document.canRead()) throw SecurityException("Cannot read file: $path")

            val reportedSize = document.length().coerceAtLeast(0L)
            if (reportedSize > options.maxFileBytes) {
                throw FileTooLargeException(path, reportedSize, options.maxFileBytes)
            }

            val decoder = Utf8RepairDecoder(maxRepairSpans = options.maxRepairSpans)
            val digest=MessageDigest.getInstance("SHA-256")
            val text = StringBuilder(minOf(reportedSize, 64L * 1024L).toInt())
            val window = ByteArray(options.defaultReadBufferSize)
            var bytesRead = 0L
            val input = resolver.openInputStream(document.uri)
                ?: throw IOException("The storage provider could not open '$path' for reading.")
            input.use { stream ->
                while (true) {
                    val count = stream.read(window)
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

            return@providerAccess TextFileSnapshot(
                path = path,
                text = text.toString(),
                sourceByteLength = bytesRead,
                modifiedAt = Instant.ofEpochMilli(document.lastModified().coerceAtLeast(0L)),
                hadLeadingBom = decoder.hadLeadingBom,
                repairedSpans = decoder.repairedSpans,
                repairedSpansTruncated = decoder.repairedSpansTruncated,
                sourceSha256=digest.digest().hexDigest(),
            )
        }
    }

    override fun writeText(relativePath: String, text: String): TextFileWriteResult =
        writeTextInternal(relativePath,text,null)

    override fun writeTextIfAbsent(relativePath:String,text:String):TextFileWriteResult =
        writeTextInternal(relativePath,text,null,createOnly=true)

    override fun writeTextIfUnchanged(relativePath:String,text:String,expectedSourceSha256:String):TextFileWriteResult{
        require(expectedSourceSha256.matches(Regex("[a-f0-9]{64}")))
        return try{writeTextInternal(relativePath,text,expectedSourceSha256)}
        catch(conflict:WorkspaceTextConflictException){throw conflict}
        catch(error:SecurityException){throw WorkspaceTextConflictException(relativePath,"is no longer accessible through its document provider",error)}
    }

    private fun ByteArray.hexDigest()=joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}

    private fun writeTextInternal(relativePath: String, text: String, expectedSourceSha256:String?,createOnly:Boolean=false): TextFileWriteResult {
        return providerAccess{
            ensureOpen()
            val requestedParts = segments(relativePath)
            if (requestedParts.isEmpty()) throw IllegalArgumentException("A file name is required.")
            val parent = try{resolveParent(requestedParts, createParents = expectedSourceSha256==null)}
                catch(error:Exception){
                    if(error is InterruptedException||error is java.util.concurrent.CancellationException)throw error
                    if(expectedSourceSha256!=null)throw WorkspaceTextConflictException(relativePath,"could not be located before saving",error)
                    throw error
                }
            val requestedName = requestedParts.last()
            val exactExisting = parent.findFile(requestedName)
            if(expectedSourceSha256!=null&&(exactExisting==null||!exactExisting.isFile||exactExisting.isVirtual))
                throw WorkspaceTextConflictException(relativePath,"was removed or is no longer a regular document")
            val normalizedName = normalizeNewTextFileName(requestedName)
            val normalizedExisting = if (exactExisting == null && normalizedName != requestedName) {
                parent.findFile(normalizedName)
            } else {
                null
            }
            val name = if (createOnly || exactExisting != null) requestedName else normalizedName
            val existing = exactExisting ?: normalizedExisting
            val path = (requestedParts.dropLast(1) + name).joinToString("/")
            // CREATE must not turn into an existing-document update when the
            // provider's default extension aliases an already present name.
            // New publication retains the adapter's existing exact identity,
            // absence, byte verification and uncertain-result safeguards.
            if(createOnly&&existing!=null)
                throw java.nio.file.FileAlreadyExistsException((requestedParts.dropLast(1)+existing.name.orEmpty()).joinToString("/"))
            val (persistedText, replacedCount) = replaceUnpairedSurrogates(text)
            val bytes = persistedText.toByteArray(Charsets.UTF_8)
            if (bytes.size.toLong() > options.maxFileBytes) {
                throw FileTooLargeException(path, bytes.size.toLong(), options.maxFileBytes)
            }
            if (existing?.isDirectory == true || existing?.isVirtual == true) {
                throw IOException("Cannot write text to a directory or virtual document: $path")
            }
            if (existing != null && !existing.canWrite()) {
                throw SecurityException("The storage provider does not allow writing '$path'.")
            }
            val actualName = writeDocumentSafely(parent,path,name,mimeTypeFor(name),existing,bytes,expectedSourceSha256,
                exactTargetRequired=createOnly,additionalTargetAliases=if(createOnly&&normalizedName.isNotEmpty()&&normalizedName!=name)setOf(normalizedName)else emptySet())
            val actualPath = (requestedParts.dropLast(1) + actualName).joinToString("/")
            publish(FileChangeEvent(if (existing != null) FileChangeType.MODIFIED else FileChangeType.CREATED, actualPath))
            return@providerAccess TextFileWriteResult(actualPath, bytes.size.toLong(), persistedText, replacedCount,MessageDigest.getInstance("SHA-256").digest(bytes).hexDigest())
        }
    }

    override fun readBytes(relativePath: String): ByteArray {
        return providerAccess{
            ensureOpen()
            val path = normalizedPath(relativePath)
            val document = resolve(path)
            if (document.isDirectory || !document.isFile || document.isVirtual) {
                throw IOException("Not a regular file: $path")
            }
            if (!document.canRead()) throw SecurityException("Cannot read file: $path")
            val maximumArrayBytes = minOf(options.maxFileBytes, Int.MAX_VALUE.toLong())
            val reportedSize = document.length().coerceAtLeast(0L)
            if (reportedSize > maximumArrayBytes) {
                throw FileTooLargeException(path, reportedSize, maximumArrayBytes)
            }
            val input = resolver.openInputStream(document.uri)
                ?: throw IOException("The storage provider could not open '$path' for reading.")
            val output = ByteArrayOutputStream(minOf(reportedSize, 64L * 1024L).toInt())
            val buffer = ByteArray(options.defaultReadBufferSize)
            var copied = 0L
            input.use { stream ->
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    copied += count
                    if (copied > maximumArrayBytes) {
                        throw FileTooLargeException(path, copied, maximumArrayBytes)
                    }
                    output.write(buffer, 0, count)
                }
            }
            return@providerAccess output.toByteArray()
        }
    }

    override fun writeBytes(relativePath: String, bytes: ByteArray) {
        providerAccess{
            ensureOpen()
            val parts = segments(relativePath)
            if (parts.isEmpty()) throw IllegalArgumentException("A file name is required.")
            val path = parts.joinToString("/")
            if (bytes.size.toLong() > options.maxFileBytes) throw FileTooLargeException(path, bytes.size.toLong(), options.maxFileBytes)
            val parent = resolveParent(parts, createParents = true)
            val existing = parent.findFile(parts.last())
            if (existing?.isDirectory == true || existing?.isVirtual == true) throw IOException("Cannot write bytes to a directory or virtual document: $path")
            if (existing != null && !existing.canWrite()) throw SecurityException("The storage provider does not allow writing '$path'.")
            val actualName = writeDocumentSafely(parent, path, parts.last(), mimeTypeFor(parts.last()), existing, bytes)
            val actualPath = (parts.dropLast(1) + actualName).joinToString("/")
            publish(FileChangeEvent(if (existing != null) FileChangeType.MODIFIED else FileChangeType.CREATED, actualPath))
        }
    }

    /**
     * Existing documents are updated in place after a verified recovery copy is made.
     * New documents are written to a sibling temporary document and published only
     * after the bytes have been verified. The returned name reflects the provider's
     * actual display name because some document providers append extensions.
     */
    private fun writeDocumentSafely(
        parent: DocumentFile,
        path: String,
        name: String,
        mimeType: String,
        original: DocumentFile?,
        bytes: ByteArray,
        expectedSourceSha256:String?=null,
        exactTargetRequired:Boolean=false,
        additionalTargetAliases:Set<String> = emptySet(),
    ): String {
        if (original != null) {
            return updateExistingDocumentSafely(parent, path, name, mimeType, original, bytes,expectedSourceSha256)
        }
        if(expectedSourceSha256!=null)throw WorkspaceTextConflictException(name,"was removed before publication")

        val temporarySuffix = fileExtensionSuffix(name)
            ?: fileExtensionForMimeType(mimeType)?.let { ".$it" }
            ?: ".tmp"
        val temporaryName = ".astracode-tmp-${UUID.randomUUID()}$temporarySuffix"
        return publishNewProviderDocument(
            requestedName=name,
            temporaryName=temporaryName,
            extension=fileExtensionForMimeType(mimeType),
            matchingChildren={names->matchingProviderChildren(parent,names)},
            createTemporary={parent.createFile(mimeType,temporaryName)
                ?: throw IOException("The storage provider could not create a temporary write file.")},
            identity={it.uri.toString()},
            writeAndVerify={uri->Uri.parse(uri).let{documentUri->
                writeDocumentBytes(documentUri,bytes)
                verifyDocumentBytes(documentUri,bytes)
            }},
            renameTemporary={it.renameTo(name)},
            verify={uri->verifyDocumentBytes(Uri.parse(uri),bytes)},
            exactTargetRequired=exactTargetRequired,
            additionalTargetAliases=additionalTargetAliases,
        )
    }

    /**
     * DocumentFile.listFiles swallows provider query exceptions. For the
     * absence/identity checks preceding a new write, an unavailable listing
     * must be an error, not evidence that a destination is free.
     */
    private fun matchingProviderChildren(parent:DocumentFile,names:Set<String>):List<ProviderRenameIdentity>{
        val parentUri=parent.uri
        if(parentUri.scheme==ContentResolver.SCHEME_FILE){
            // Local RawDocumentFile fixtures; the normal selected tree uses a content URI.
            return parent.listFiles().filter{it.name in names}.map{
                ProviderRenameIdentity(it.name,it.uri.toString(),describe(it,it.name.orEmpty()).type)
            }
        }
        val childrenUri=DocumentsContract.buildChildDocumentsUriUsingTree(
            parentUri,DocumentsContract.getDocumentId(parentUri),
        )
        val projection=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_FLAGS)
        val cursor=resolver.query(childrenUri,projection,null,null,null)
            ?: throw IOException("The provider could not list the destination folder.")
        return cursor.use{
            if(it.extras.getBoolean(DocumentsContract.EXTRA_LOADING,false))
                throw IOException("The provider is still loading the folder; retry when the listing is complete.")
            val idColumn=it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val nameColumn=it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val mimeColumn=it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            val flagsColumn=it.getColumnIndexOrThrow(Document.COLUMN_FLAGS)
            val matches=mutableListOf<ProviderRenameIdentity>()
            var visited=0
            while(it.moveToNext()){
                if(++visited>100_000)throw IOException("The provider folder exceeds the safe publication item limit.")
                val displayName=it.getString(nameColumn)?:throw IOException("The provider returned an unnamed document.")
                if(displayName !in names)continue
                val id=it.getString(idColumn)?.takeIf{value->value.isNotBlank()}
                    ?:throw IOException("The provider returned a document without an identity.")
                val mime=it.getString(mimeColumn)?:throw IOException("The provider returned an unknown document type.")
                if(it.isNull(flagsColumn))throw IOException("The provider did not report document capabilities.")
                val type=when{
                    mime==Document.MIME_TYPE_DIR->FileEntryType.DIRECTORY
                    (it.getLong(flagsColumn) and Document.FLAG_VIRTUAL_DOCUMENT.toLong())!=0L->FileEntryType.OTHER
                    else->FileEntryType.FILE
                }
                val uri=DocumentsContract.buildDocumentUriUsingTree(parentUri,id)
                matches+=ProviderRenameIdentity(displayName,uri.toString(),type)
            }
            matches
        }
    }

    private fun updateExistingDocumentSafely(
        parent: DocumentFile,
        path: String,
        name: String,
        mimeType: String,
        original: DocumentFile,
        bytes: ByteArray,
        expectedSourceSha256:String?=null,
    ): String {
        val backupSuffix = fileExtensionSuffix(name)
            ?: fileExtensionForMimeType(mimeType)?.let { ".$it" }
            ?: ".bak"
        val backupName = ".astracode-backup-${UUID.randomUUID()}$backupSuffix"
        // Keep recovery outside nested source folders when the selected root
        // is writable. A retained internal file must not prevent moving a
        // previously edited directory between its parents.
        val backupParent=if(parent.uri==root.uri||root.canWrite())root else parent
        val backupParentPath=if(backupParent.uri==root.uri)"" else path.substringBeforeLast('/',"")
        return saveExistingProviderDocument(
            path=path,
            name=name,
            originalUri=original.uri.toString(),
            backupName=backupName,
            backupParentPath=backupParentPath,
            extension=fileExtensionForMimeType(mimeType),
            desiredBytes=bytes,
            expectedSourceSha256=expectedSourceSha256,
            matchingChildren={names->
                if(backupParent.uri==parent.uri)matchingProviderChildren(parent,names)
                else{
                    val targetNames=names.intersect(setOf(name))
                    val recoveryNames=names-targetNames
                    val targetMatches=if(targetNames.isEmpty())emptyList() else matchingProviderChildren(parent,targetNames)
                    val recoveryMatches=if(recoveryNames.isEmpty())emptyList() else matchingProviderChildren(backupParent,recoveryNames)
                    targetMatches+recoveryMatches
                }
            },
            read={uri->readDocumentBytes(Uri.parse(uri),path)},
            createBackup={backupParent.createFile(mimeType,backupName)?.uri?.toString()
                ?: throw IOException("The storage provider could not create a recovery copy.")},
            canWrite={original.canWrite()},
            write={uri,data->writeDocumentBytes(Uri.parse(uri),data)},
            verify={uri,data->verifyDocumentBytes(Uri.parse(uri),data)},
            refreshUncertain={recoveryPath->
                publish(FileChangeEvent(FileChangeType.MODIFIED,path))
                if(recoveryPath!=null)publish(FileChangeEvent(FileChangeType.MODIFIED,recoveryPath))
            },
            recoveryRetained={recoveryPath->
                if(!WorkspaceSafety.isReservedPath(path))
                    WorkspaceSafety.recordOperation(this,"saf-save-backup",listOf(path,recoveryPath),"success")
            },
        )
    }

    private fun readDocumentBytes(uri: Uri, path: String): ByteArray {
        val input = resolver.openInputStream(uri)
            ?: throw IOException("The storage provider could not open '$path' for recovery.")
        val maximumArrayBytes = minOf(options.maxFileBytes, Int.MAX_VALUE.toLong())
        val output = ByteArrayOutputStream(minOf(maximumArrayBytes, 64L * 1024L).toInt())
        val buffer = ByteArray(options.defaultReadBufferSize)
        var copied = 0L
        input.use { stream ->
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                copied += count
                if (copied > maximumArrayBytes) {
                    throw FileTooLargeException(path, copied, maximumArrayBytes)
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    private fun fileExtensionSuffix(name: String): String? {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.lastIndex) name.substring(dot) else null
    }

    private fun fileExtensionForMimeType(mimeType: String): String? =
        MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: when (mimeType.lowercase()) {
                "text/plain" -> "txt"
                "application/octet-stream" -> "bin"
                else -> null
            }

    private fun writeDocumentBytes(uri: Uri, bytes: ByteArray) {
        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("The storage provider could not open a temporary file for writing.")
        output.use { it.write(bytes); it.flush() }
    }

    private fun verifyDocumentBytes(uri: Uri, expected: ByteArray) {
        val input = resolver.openInputStream(uri)
            ?: throw IOException("The storage provider could not read back a written document.")
        val buffer = ByteArray(options.defaultReadBufferSize)
        var offset = 0
        input.use { stream ->
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                if (count > expected.size - offset) {
                    throw IOException("The storage provider returned more bytes than the content written.")
                }
                for (index in 0 until count) {
                    if (buffer[index] != expected[offset + index]) {
                        throw IOException("The storage provider returned bytes different from the content written.")
                    }
                }
                offset += count
            }
        }
        if (offset != expected.size) {
            throw IOException("The storage provider returned fewer bytes than the content written.")
        }
    }

    override fun move(
        sourcePath: String,
        targetPath: String,
        replaceExisting: Boolean,
    ): FileEntry {
        return providerAccess{
            ensureOpen()
            val sourceName = normalizedPath(sourcePath)
            val targetParts = segments(targetPath)
            if (targetParts.isEmpty()) throw IllegalArgumentException("A target file name is required.")
            val source = resolve(sourceName)
            val targetParent = resolveParent(targetParts, createParents = false)
            val targetName = targetParts.last()
            val sourceParent = source.parentFile
                ?: throw IOException("The workspace root cannot be moved.")

            val target = targetParent.findFile(targetName)
            if (target != null && target.uri != source.uri) {
                if (!replaceExisting) throw IOException("Target already exists: $targetPath")
                throw IOException(
                    "Safe replacement is not supported by this document provider; " +
                        "the existing target was left untouched: $targetPath",
                )
            }
            if (source.isDirectory && (targetParts.joinToString("/") == sourceName ||
                    targetParts.joinToString("/").startsWith(sourceName + "/"))) {
                throw IOException("A folder cannot be moved inside itself.")
            }

            val canonicalTargetPath = targetParts.joinToString("/")
            if (sourceParent.uri == targetParent.uri) {
                val sourceType=describe(source,sourceName).type
                if(sourceType!=FileEntryType.FILE&&sourceType!=FileEntryType.DIRECTORY)
                    throw IOException("Only regular files and folders can be renamed safely.")
                if (!source.renameTo(targetName)) {
                    throw IOException("The storage provider does not support renaming '$sourceName'.")
                }
                // TreeDocumentFile updates its URI from renameDocument's
                // result. An old or duplicate document at the desired display
                // name is not proof that this exact source was moved.
                val renamed=try{
                    val candidates=targetParent.listFiles().filter{it.name==targetName}
                    requireProviderRenameIdentity(targetName,source.uri.toString(),sourceType,candidates.map{document->
                        ProviderRenameIdentity(document.name,document.uri.toString(),describe(document,canonicalTargetPath).type)
                    })
                    candidates.single()
                }catch(error:Exception){
                    publish(FileChangeEvent(FileChangeType.MODIFIED,sourceName))
                    publish(FileChangeEvent(FileChangeType.MODIFIED,canonicalTargetPath))
                    throw error
                }
                publish(FileChangeEvent(FileChangeType.MOVED, canonicalTargetPath, sourceName))
                return@providerAccess describe(renamed, canonicalTargetPath)
            }

            // Some document providers cannot move between folders. Copy the complete
            // tree first, then remove the source only after the copy fully succeeds.
            finishProviderMove(sourceName,canonicalTargetPath,
                copy = { syncWorkspaceEntry(this,sourceName,this,canonicalTargetPath,overwriteExisting = false) },
                verifyCopy = { verifyWorkspaceMoveCopy(this,sourceName,canonicalTargetPath) },
                removeSource = { delete(sourceName,recursive = true) },
                refreshPartial = {
                    publish(FileChangeEvent(FileChangeType.MODIFIED,sourceName))
                    publish(FileChangeEvent(FileChangeType.MODIFIED,canonicalTargetPath))
                },
            )
            val moved = resolve(canonicalTargetPath)
            publish(FileChangeEvent(FileChangeType.MOVED, canonicalTargetPath, sourceName))
            return@providerAccess describe(moved, canonicalTargetPath)
        }
    }

    override fun delete(relativePath: String, recursive: Boolean) {
        providerAccess{
            ensureOpen()
            val path = normalizedPath(relativePath)
            val target = resolve(path)
            if (target.uri == root.uri) throw IllegalArgumentException("The selected workspace root cannot be deleted.")

            if (target.isDirectory) {
                val children = target.listFiles()
                if (!recursive && children.isNotEmpty()) {
                    throw java.nio.file.DirectoryNotEmptyException(path)
                }
                if (recursive) children.forEach(::deleteDocumentRecursively)
            }
            if (!target.delete()) throw IOException("The storage provider could not delete '$path'.")
            publish(FileChangeEvent(FileChangeType.DELETED, path))
        }
    }

    override fun scanTree(maxDepth:Int):List<FileEntry> = providerAccess{
        super<WorkspaceStorage>.scanTree(maxDepth)
    }

    override fun close() {
        if (closed) return
        closed = true
        listeners.clear()
    }

    private fun resolve(relativePath: String): DocumentFile {
        val parts = segments(relativePath)
        var current = root
        for (part in parts) {
            if (!current.isDirectory) throw IOException("Not a directory while resolving '$relativePath'.")
            current = current.findFile(part)
                ?: throw java.nio.file.NoSuchFileException(relativePath)
        }
        return current
    }

    private fun find(relativePath: String): DocumentFile? {
        val parts = segments(relativePath)
        var current = root
        for (part in parts) {
            if (!current.isDirectory) return null
            current = current.findFile(part) ?: return null
        }
        return current
    }

    private fun resolveParent(parts: List<String>, createParents: Boolean): DocumentFile {
        var current = root
        val pathPrefix = mutableListOf<String>()
        for (part in parts.dropLast(1)) {
            var child = current.findFile(part)
            if (child == null && createParents) {
                child = current.createDirectory(part)
                    ?: throw IOException("The storage provider could not create parent folder '$part'.")
                pathPrefix += part
                publish(FileChangeEvent(FileChangeType.DIRECTORY_CREATED, pathPrefix.joinToString("/")))
            } else {
                pathPrefix += part
            }
            child ?: throw java.nio.file.NoSuchFileException(parts.joinToString("/"))
            if (!child.isDirectory) throw IOException("Not a folder: $part")
            current = child
        }
        if (!current.canWrite()) throw SecurityException("The selected folder is not writable.")
        return current
    }

    private fun segments(relativePath: String): List<String> {
        ensureOpen()
        if (relativePath.isEmpty()) return emptyList()
        if (relativePath.startsWith("/") || relativePath.contains('\\') || relativePath.indexOf('\u0000') >= 0) {
            throw SecurityException("Only workspace-relative paths are allowed.")
        }
        val parts = relativePath.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
            throw SecurityException("Invalid workspace-relative path.")
        }
        return parts
    }

    private fun normalizedPath(relativePath: String): String {
        val parts = segments(relativePath)
        if (parts.isEmpty()) throw IllegalArgumentException("A non-root path is required.")
        return parts.joinToString("/")
    }

    private fun describe(document: DocumentFile, relativePath: String): FileEntry {
        val type = when {
            document.isDirectory -> FileEntryType.DIRECTORY
            document.isFile && !document.isVirtual -> FileEntryType.FILE
            else -> FileEntryType.OTHER
        }
        return FileEntry(
            path = relativePath,
            name = document.name ?: relativePath.substringAfterLast('/'),
            type = type,
            sizeBytes = if (type == FileEntryType.FILE) document.length().coerceAtLeast(0L) else 0L,
            modifiedAt = Instant.ofEpochMilli(document.lastModified().coerceAtLeast(0L)),
            readable = document.canRead(),
            writable = document.canWrite(),
        )
    }

    private fun deleteDocumentRecursively(document: DocumentFile) {
        if (document.isDirectory) document.listFiles().forEach(::deleteDocumentRecursively)
        if (!document.delete()) {
            throw IOException("The storage provider could not delete '" + (document.name ?: document.uri) + "'.")
        }
    }

    private fun mimeTypeFor(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "text/plain"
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

    private fun publish(event: FileChangeEvent) {
        listeners.forEach { listener ->
            try {
                listener(event)
            } catch (_: Exception) {
                // Observers cannot undo an already completed provider operation.
            }
        }
    }

    private fun ensureOpen() {
        check(!closed) { "Workspace storage has been closed." }
    }

    private fun join(parent: String, child: String): String =
        if (parent.isEmpty()) child else "$parent/$child"
}
