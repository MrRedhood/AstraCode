package com.astracode.app.storage

import android.content.Context
import android.net.Uri
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkspaceSyncLink(
    val privatePath: String,
    val externalTreeUri: String,
    val externalPath: String,
)

/** The manual folder mirror is only defined between the actual Private app
 * workspace and a selected, saved SAF tree. App-managed workspaces are not
 * aliases for either side. Keep the reviewed paths and link snapshot immutable. */
internal data class ManualWorkspaceSyncPlan(
    val privatePath:String,
    val externalTreeUri:String,
    val externalPath:String,
    val appToExternal:Boolean,
    val originalLinks:List<WorkspaceSyncLink>,
    val updatedLinks:List<WorkspaceSyncLink>,
)

internal fun isExternalWorkspaceSyncUri(value:String):Boolean=runCatching{
    val parsed=java.net.URI(value)
    parsed.scheme=="content"&&!parsed.authority.isNullOrBlank()
}.getOrDefault(false)

internal fun reviewManualWorkspaceSync(
    activeWorkspaceId:String,
    activePrivateStorage:Boolean,
    activeExternalTreeUri:String?,
    selectedExternalUri:String,
    savedExternalUris:Set<String>,
    entryPath:String,
    links:List<WorkspaceSyncLink>,
    appToExternal:Boolean,
):ManualWorkspaceSyncPlan {
    val privateActive=activeWorkspaceId=="private"&&activePrivateStorage&&activeExternalTreeUri==null
    val externalActive=activeWorkspaceId!="private"&&!activePrivateStorage&&
        activeExternalTreeUri==activeWorkspaceId&&activeExternalTreeUri==selectedExternalUri
    require(privateActive||externalActive){"Manual sync is supported only between the Private workspace and an authorized external folder."}
    require(isExternalWorkspaceSyncUri(selectedExternalUri)&&selectedExternalUri in savedExternalUris){"Choose a saved external folder."}
    val path=WorkspaceSafety.validatePath(entryPath)
    val matching=links.filter{it.externalTreeUri==selectedExternalUri}.filter{
        if(privateActive)path==it.privatePath||path.startsWith(it.privatePath+"/")
        else path==it.externalPath||path.startsWith(it.externalPath+"/")
    }.maxByOrNull{if(privateActive)it.privatePath.length else it.externalPath.length}
    val privatePath=if(privateActive)path else matching?.let{mapBetweenWorkspacePaths(it.externalPath,it.privatePath,path)}?:path
    val externalPath=if(!privateActive)path else matching?.let{mapBetweenWorkspacePaths(it.privatePath,it.externalPath,path)}?:path
    WorkspaceSafety.validatePath(privatePath)
    WorkspaceSafety.validatePath(externalPath)
    val existingParent=links.any{
        it.externalTreeUri==selectedExternalUri&&
            (privatePath==it.privatePath||privatePath.startsWith(it.privatePath+"/"))&&
            (externalPath==it.externalPath||externalPath.startsWith(it.externalPath+"/"))
    }
    val updated=if(existingParent)links else links.filterNot{
        it.externalTreeUri==selectedExternalUri&&
            (it.privatePath==privatePath||it.privatePath.startsWith(privatePath+"/")||
                it.externalPath==externalPath||it.externalPath.startsWith(externalPath+"/"))
    }+WorkspaceSyncLink(privatePath,selectedExternalUri,externalPath)
    return ManualWorkspaceSyncPlan(privatePath,selectedExternalUri,externalPath,appToExternal,links.toList(),updated.toList())
}

/** Reject stale or malformed persisted links before they can trigger a filesystem operation. */
internal fun normalizeWorkspaceSyncLink(link: WorkspaceSyncLink): WorkspaceSyncLink? {
    if (!isExternalWorkspaceSyncUri(link.externalTreeUri)) return null
    return runCatching {
        link.copy(
            privatePath = WorkspaceSafety.validatePath(link.privatePath),
            externalPath = WorkspaceSafety.validatePath(link.externalPath),
        )
    }.getOrNull()
}

private const val WORKSPACE_SYNC_LINKS_KEY = "workspace_sync_links"

internal fun loadWorkspaceSyncLinks(context: Context): List<WorkspaceSyncLink> {
    val raw = context.getSharedPreferences("astracode_workspace", Context.MODE_PRIVATE)
        .getString(WORKSPACE_SYNC_LINKS_KEY, null) ?: return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val local = item.optString("privatePath")
            val uri = item.optString("externalTreeUri")
            val remote = item.optString("externalPath")
            if (local.isBlank() || uri.isBlank() || remote.isBlank()) null
            else normalizeWorkspaceSyncLink(WorkspaceSyncLink(local, uri, remote))
        }
    }.getOrDefault(emptyList())
}

internal fun saveWorkspaceSyncLinks(context: Context, links: List<WorkspaceSyncLink>) {
    val array = JSONArray()
    links.mapNotNull(::normalizeWorkspaceSyncLink)
        .distinctBy { Triple(it.privatePath, it.externalTreeUri, it.externalPath) }
        .forEach { link ->
            array.put(JSONObject()
                .put("privatePath", link.privatePath)
                .put("externalTreeUri", link.externalTreeUri)
                .put("externalPath", link.externalPath))
        }
    context.getSharedPreferences("astracode_workspace", Context.MODE_PRIVATE)
        .edit().putString(WORKSPACE_SYNC_LINKS_KEY, array.toString()).apply()
}

internal fun matchingPrivateSyncLink(links: List<WorkspaceSyncLink>, privatePath: String): WorkspaceSyncLink? =
    links.asSequence()
        .filter { privatePath == it.privatePath || privatePath.startsWith(it.privatePath + "/") }
        .maxByOrNull { it.privatePath.length }

internal fun matchingExternalSyncLink(
    links: List<WorkspaceSyncLink>,
    treeUri: String,
    externalPath: String,
): WorkspaceSyncLink? = links.asSequence()
    .filter {
        it.externalTreeUri == treeUri &&
            (externalPath == it.externalPath || externalPath.startsWith(it.externalPath + "/"))
    }
    .maxByOrNull { it.externalPath.length }

internal fun mappedChildPath(linkRoot: String, childPath: String): String {
    val suffix = childPath.removePrefix(linkRoot).trimStart('/')
    return if (suffix.isEmpty()) linkRoot else "$linkRoot/$suffix"
}

/**
 * Copies one file or mirrors a folder between any two workspace adapters.
 *
 * With overwriteExisting=true, the destination becomes an exact snapshot of the source
 * subtree: changed files are replaced and destination-only children are removed.
 * With overwriteExisting=false, the operation refuses to replace an existing item.
 */
internal fun syncWorkspaceEntry(
    sourceStorage: WorkspaceStorage,
    sourcePath: String,
    targetStorage: WorkspaceStorage,
    targetPath: String,
    overwriteExisting: Boolean = true,
) {
    // Persisted sync links must not point into Trash, journals, temp files,
    // or other reserved recovery data.
    val safeSourcePath = WorkspaceSafety.validatePath(sourcePath)
    val safeTargetPath = WorkspaceSafety.validatePath(targetPath)
    val source = findEntry(sourceStorage, safeSourcePath)
        ?: throw IOException("The sync source no longer exists: $safeSourcePath")
    if (source.type == FileEntryType.SYMBOLIC_LINK || source.type == FileEntryType.OTHER) {
        throw IOException("This item type cannot be synced safely: $safeSourcePath")
    }
    if (syncPathsOverlap(sourceStorage,safeSourcePath,targetStorage,safeTargetPath)) {
        throw IOException("Source and destination overlap. Choose separate folders or files.")
    }
    val target = findEntry(targetStorage, safeTargetPath)
    if (target != null && !overwriteExisting) {
        throw IOException("The destination already exists: $safeTargetPath")
    }
    val prune = mutableListOf<FileEntry>()
    mirrorNode(sourceStorage, source, targetStorage, safeTargetPath, target, overwriteExisting, 0,prune)
    // Never discard destination-only data if any new copy failed or a stale subtree has recovery data.
    prune.forEach { checkPrunable(targetStorage,it,0) }
    prune.forEach { targetStorage.delete(it.path,recursive = true) }
}

private fun mirrorNode(
    sourceStorage: WorkspaceStorage,
    sourceEntry: FileEntry,
    targetStorage: WorkspaceStorage,
    targetPath: String,
    targetEntry: FileEntry?,
    overwriteExisting: Boolean,
    depth: Int,
    prune: MutableList<FileEntry>,
) {
    if (depth > 128) throw IOException("The folder tree is too deep to sync safely.")
    when (sourceEntry.type) {
        FileEntryType.DIRECTORY -> {
            if (targetEntry != null && targetEntry.type != FileEntryType.DIRECTORY) {
                throw IOException("The destination has a different item type and was kept: $targetPath")
            }
            if (targetEntry?.type != FileEntryType.DIRECTORY) {
                val created=targetStorage.createDirectory(targetPath)
                if(created.path!=targetPath||created.type!=FileEntryType.DIRECTORY)
                    throw IOException("The provider did not create the exact destination folder: $targetPath")
            }

            // Internal recovery data is not workspace content. Do not copy it or
            // delete a destination's private recovery data during a mirror.
            val sourceChildren = sourceStorage.listDirectory(sourceEntry.path)
                .filterNot { WorkspaceSafety.isReservedPath(it.path) }
            val targetChildren = targetStorage.listDirectory(targetPath)
            val sourceNames = sourceChildren.map { it.name }.toSet()
            if (overwriteExisting) {
                targetChildren.filterNot {
                    WorkspaceSafety.isReservedPath(it.path) || it.name in sourceNames
                }.forEach { extra -> prune.add(extra) }
            }

            sourceChildren.forEach { child ->
                if (child.type == FileEntryType.SYMBOLIC_LINK || child.type == FileEntryType.OTHER) {
                    throw IOException("This item type cannot be synced safely: " + child.path)
                }
                val childTargetPath = joinWorkspacePath(targetPath, child.name)
                val childTarget = findEntry(targetStorage, childTargetPath)
                if (childTarget != null && !overwriteExisting) {
                    throw IOException("The destination already exists: $childTargetPath")
                }
                mirrorNode(
                    sourceStorage = sourceStorage,
                    sourceEntry = child,
                    targetStorage = targetStorage,
                    targetPath = childTargetPath,
                    targetEntry = childTarget,
                    overwriteExisting = overwriteExisting,
                    depth = depth + 1,
                    prune = prune,
                )
            }
        }
        FileEntryType.FILE -> {
            if (targetEntry != null && targetEntry.type != FileEntryType.FILE) {
                throw IOException("The destination has a different item type and was kept: $targetPath")
            }
            val bytes = sourceStorage.readBytes(sourceEntry.path)
            if (overwriteExisting) {
                targetStorage.writeBytes(targetPath, bytes)
                // A SAF provider may successfully publish a new document under
                // a different display name (for example, append an extension).
                // The adapter's writeBytes returns Unit, so success alone does
                // not prove the exact mirror path was published. Never prune
                // destination-only children after an uncertain publication.
                val published = findEntry(targetStorage, targetPath)
                if (published?.type != FileEntryType.FILE)
                    throw IOException("The exact destination file could not be verified: $targetPath. Destination-only items were kept.")
                val actual = if (targetStorage is FileManagementSystem)
                    targetStorage.readBytesBounded(targetPath, bytes.size.toLong())
                else targetStorage.readBytes(targetPath) // SAF independently bounds the actual stream.
                if (!bytes.contentEquals(actual))
                    throw IOException("The destination bytes could not be verified: $targetPath. Destination-only items were kept.")
            } else WorkspaceSafety.publishNewVerifiedFile(targetStorage,targetPath,bytes)
        }
        FileEntryType.SYMBOLIC_LINK, FileEntryType.OTHER ->
            throw IOException("This item type cannot be synced safely: " + sourceEntry.path)
    }
}

private fun syncPathsOverlap(source: WorkspaceStorage, from: String, target: WorkspaceStorage, to: String): Boolean {
    if (source is FileManagementSystem && target is FileManagementSystem) {
        val a = source.rootDirectory.resolve(from).toAbsolutePath().normalize()
        val b = target.rootDirectory.resolve(to).toAbsolutePath().normalize()
        return a.startsWith(b) || b.startsWith(a)
    }
    val sameTree = source === target ||
        (source is SafWorkspaceStorage && target is SafWorkspaceStorage && source.treeUri == target.treeUri)
    return sameTree && (from == to || from.startsWith(to + "/") || to.startsWith(from + "/"))
}

private fun checkPrunable(storage: WorkspaceStorage, entry: FileEntry, depth: Int) {
    require(depth <= 128) { "A destination folder is too deep to remove safely." }
    if (WorkspaceSafety.isReservedPath(entry.path))
        throw IOException("The destination has private recovery data and was kept: " + entry.path)
    if (entry.type == FileEntryType.DIRECTORY)
        storage.listDirectory(entry.path).forEach { child -> checkPrunable(storage,child,depth+1) }
}

/** The URI here is the provider's post-rename result identity, not the
 * pre-rename document ID (providers may change it). A display-name match alone
 * cannot prove publication when a provider exposes duplicate names. */
internal data class ProviderRenameIdentity(val name:String?,val uri:String,val type:FileEntryType)

internal fun requireProviderRenameIdentity(
    targetName:String,
    movedUri:String,
    sourceType:FileEntryType,
    candidates:List<ProviderRenameIdentity>,
){
    val actual=candidates.singleOrNull()
    if(actual==null||movedUri.isBlank()||(sourceType!=FileEntryType.FILE&&sourceType!=FileEntryType.DIRECTORY)||
        actual.name!=targetName||actual.uri!=movedUri||actual.type!=sourceType)
        throw IOException("The provider did not confirm the exact renamed document '$targetName'. Inspect the original and destination before retrying.")
}

/** Confirm a same-provider move can remove every source item without losing uncopied data. */
internal fun verifyWorkspaceMoveCopy(storage: WorkspaceStorage, sourcePath: String, targetPath: String, depth: Int = 0) {
    require(depth <= 128) { "The folder tree is too deep to verify safely." }
    val original = findEntry(storage,sourcePath) ?: throw IOException("The source disappeared during copying.")
    val copy = findEntry(storage,targetPath) ?: throw IOException("The destination could not be verified.")
    if (original.type != copy.type) throw IOException("Source and destination types differ.")
    when (original.type) {
        FileEntryType.FILE -> requireUnchangedProviderBytes(storage.readBytes(sourcePath),storage.readBytes(targetPath))
        FileEntryType.DIRECTORY -> {
            val originalChildren = storage.listDirectory(sourcePath)
            if (originalChildren.any { WorkspaceSafety.isReservedPath(it.path) })
                throw IOException("Source contains private recovery data and cannot be removed.")
            val copiedChildren = storage.listDirectory(targetPath)
            val originalNames = originalChildren.map { it.name }.toSet()
            val copiedNames = copiedChildren.map { it.name }.toSet()
            // SAF providers can expose multiple document identities with one
            // display name. A set comparison alone would collapse duplicates,
            // and a path read could verify one document twice. The source
            // must not be removed unless every child is uniquely addressable.
            if (originalNames.size != originalChildren.size || copiedNames.size != copiedChildren.size ||
                originalChildren.any { it.path != joinWorkspacePath(sourcePath, it.name) } ||
                copiedChildren.any { it.path != joinWorkspacePath(targetPath, it.name) }) {
                throw IOException("The provider returned ambiguous move entries. The source cannot be safely removed.")
            }
            if (originalNames != copiedNames)
                throw IOException("Source changed while copying.")
            for (child in originalChildren)
                verifyWorkspaceMoveCopy(storage,child.path,joinWorkspacePath(targetPath,child.name),depth+1)
        }
        else -> throw IOException("This item type cannot be moved safely.")
    }
}

private fun findEntry(storage: WorkspaceStorage, path: String): FileEntry? {
    if (path.isBlank() || path.startsWith("/") || path.contains('\\') ||
        path.split('/').any { it.isBlank() || it == "." || it == ".." }
    ) {
        throw SecurityException("Only valid workspace-relative paths can be synced.")
    }
    if (!storage.exists(path)) return null
    val parent = path.substringBeforeLast('/', "")
    val name = path.substringAfterLast('/')
    val candidates = storage.listDirectory(parent).filter { it.name == name }
    if (candidates.isEmpty())
        throw IOException("The storage provider reported an item but did not list it: $path")
    val entry = candidates.singleOrNull()
    if (entry == null || entry.path != path)
        throw IOException("The storage provider reported an ambiguous or different item: $path")
    return entry
}

private fun joinWorkspacePath(parent: String, child: String): String =
    if (parent.isEmpty()) child else "$parent/$child"


internal fun mapBetweenWorkspacePaths(sourceRoot: String, targetRoot: String, sourcePath: String): String {
    val suffix = sourcePath.removePrefix(sourceRoot).trimStart('/')
    return if (suffix.isEmpty()) targetRoot else "$targetRoot/$suffix"
}

internal data class WorkspaceSyncBatchPlan(
    val linksToRemove: Set<WorkspaceSyncLink>,
    val linksToMirror: Set<WorkspaceSyncLink>,
)

/**
 * Plans a group of workspace changes together. A link rooted inside a deleted source
 * must be removed; links containing one of the changes only need one exact-snapshot mirror.
 */
internal fun planWorkspaceSyncBatch(
    activeWorkspaceId: String,
    links: List<WorkspaceSyncLink>,
    deletedPaths: List<String>,
    changedPaths: List<String>,
): WorkspaceSyncBatchPlan {
    val privateActive = activeWorkspaceId == "private"
    val linksToRemove = linkedSetOf<WorkspaceSyncLink>()
    val linksToMirror = linkedSetOf<WorkspaceSyncLink>()

    links.forEach { link ->
        if (!privateActive && link.externalTreeUri != activeWorkspaceId) return@forEach
        val linkedRoot = if (privateActive) link.privatePath else link.externalPath
        when {
            deletedPaths.any { deletedPath -> isSameOrChild(linkedRoot, deletedPath) } ->
                linksToRemove += link
            deletedPaths.any { deletedPath -> isSameOrChild(deletedPath, linkedRoot) } ||
                changedPaths.any { changedPath -> isSameOrChild(changedPath, linkedRoot) } ->
                linksToMirror += link
        }
    }
    return WorkspaceSyncBatchPlan(linksToRemove, linksToMirror)
}

/**
 * Propagates related deletions and changes with at most one full mirror per affected link.
 * Multi-item ZIP moves use this so removing several originals does not repeatedly mirror
 * their shared linked parent folder.
 */
internal fun propagateWorkspaceBatchChanges(
    context: Context,
    activeWorkspaceId: String,
    activeStorage: WorkspaceStorage,
    links: List<WorkspaceSyncLink>,
    deletedPaths: List<String>,
    changedPaths: List<String>,
): List<WorkspaceSyncLink> {
    val safeDeletedPaths = deletedPaths.map { WorkspaceSafety.validatePath(it) }.distinct()
    val safeChangedPaths = changedPaths.map { WorkspaceSafety.validatePath(it) }.distinct()
    val privateActive = activeWorkspaceId == "private"
    val batchPlan = planWorkspaceSyncBatch(
        activeWorkspaceId = activeWorkspaceId,
        links = links,
        deletedPaths = safeDeletedPaths,
        changedPaths = safeChangedPaths,
    )
    val updated = mutableListOf<WorkspaceSyncLink>()

    links.forEach { link ->
        when {
            link in batchPlan.linksToRemove -> deleteWorkspaceSyncCounterpart(context, privateActive, link)
            link in batchPlan.linksToMirror -> {
                if (mirrorWorkspaceSyncLink(context, privateActive, activeStorage, link)) {
                    updated += link
                }
            }
            else -> updated += link
        }
    }

    saveWorkspaceSyncLinks(context, updated)
    return updated
}

private fun deleteWorkspaceSyncCounterpart(
    context: Context,
    privateActive: Boolean,
    link: WorkspaceSyncLink,
) {
    if (privateActive) {
        val external = SafWorkspaceStorage(context, Uri.parse(link.externalTreeUri))
        try {
            if (external.exists(link.externalPath)) external.delete(link.externalPath, recursive = true)
        } finally {
            external.close()
        }
    } else {
        val privateStorage = FileManagementSystem(context.filesDir.toPath().resolve("workspace"))
        try {
            if (privateStorage.exists(link.privatePath)) privateStorage.delete(link.privatePath, recursive = true)
        } finally {
            privateStorage.close()
        }
    }
}

private fun mirrorWorkspaceSyncLink(
    context: Context,
    privateActive: Boolean,
    activeStorage: WorkspaceStorage,
    link: WorkspaceSyncLink,
): Boolean {
    if (privateActive) {
        val external = SafWorkspaceStorage(context, Uri.parse(link.externalTreeUri))
        try {
            if (activeStorage.exists(link.privatePath)) {
                syncWorkspaceEntry(
                    activeStorage, link.privatePath, external, link.externalPath, overwriteExisting = true,
                )
                return true
            }
            if (external.exists(link.externalPath)) external.delete(link.externalPath, recursive = true)
            return false
        } finally {
            external.close()
        }
    }

    val privateStorage = FileManagementSystem(context.filesDir.toPath().resolve("workspace"))
    try {
        if (activeStorage.exists(link.externalPath)) {
            syncWorkspaceEntry(
                activeStorage, link.externalPath, privateStorage, link.privatePath, overwriteExisting = true,
            )
            return true
        }
        if (privateStorage.exists(link.privatePath)) privateStorage.delete(link.privatePath, recursive = true)
        return false
    } finally {
        privateStorage.close()
    }
}

internal fun propagateWorkspaceChange(
    context: Context,
    activeWorkspaceId: String,
    activeStorage: WorkspaceStorage,
    links: List<WorkspaceSyncLink>,
    changedPath: String,
    deleted: Boolean = false,
    movedTo: String? = null,
): List<WorkspaceSyncLink> {
    val privateActive = activeWorkspaceId == "private"
    val updated = mutableListOf<WorkspaceSyncLink>()

    links.forEach { link ->
        val uriMatches = privateActive || link.externalTreeUri == activeWorkspaceId
        val linkedRoot = if (privateActive) link.privatePath else link.externalPath
        if (!uriMatches) {
            updated += link
            return@forEach
        }

        if (movedTo != null && isSameOrChild(linkedRoot, changedPath)) {
            val newLocalPath: String
            val newExternalPath: String
            if (privateActive) {
                newLocalPath = replaceWorkspacePrefix(link.privatePath, changedPath, movedTo)
                newExternalPath = replaceWorkspacePrefix(link.externalPath, link.privatePath, newLocalPath)
            } else {
                newExternalPath = replaceWorkspacePrefix(link.externalPath, changedPath, movedTo)
                newLocalPath = replaceWorkspacePrefix(link.privatePath, link.externalPath, newExternalPath)
            }

            if (privateActive) {
                val external = SafWorkspaceStorage(context, Uri.parse(link.externalTreeUri))
                try {
                    if (activeStorage.exists(newLocalPath)) {
                        syncWorkspaceEntry(activeStorage, newLocalPath, external, newExternalPath, overwriteExisting = true)
                    } else {
                        throw IOException("The moved app-side item no longer exists: $newLocalPath")
                    }
                    if (link.externalPath != newExternalPath && external.exists(link.externalPath)) {
                        external.delete(link.externalPath, recursive = true)
                    }
                } finally {
                    external.close()
                }
            } else {
                val privateStorage = FileManagementSystem(context.filesDir.toPath().resolve("workspace"))
                try {
                    if (activeStorage.exists(newExternalPath)) {
                        syncWorkspaceEntry(activeStorage, newExternalPath, privateStorage, newLocalPath, overwriteExisting = true)
                    } else {
                        throw IOException("The moved external item no longer exists: $newExternalPath")
                    }
                    if (link.privatePath != newLocalPath && privateStorage.exists(link.privatePath)) {
                        privateStorage.delete(link.privatePath, recursive = true)
                    }
                } finally {
                    privateStorage.close()
                }
            }
            updated += link.copy(privatePath = newLocalPath, externalPath = newExternalPath)
            return@forEach
        }

        if (deleted && isSameOrChild(linkedRoot, changedPath)) {
            if (privateActive) {
                val external = SafWorkspaceStorage(context, Uri.parse(link.externalTreeUri))
                try {
                    if (external.exists(link.externalPath)) external.delete(link.externalPath, recursive = true)
                } finally {
                    external.close()
                }
            } else {
                val privateStorage = FileManagementSystem(context.filesDir.toPath().resolve("workspace"))
                try {
                    if (privateStorage.exists(link.privatePath)) privateStorage.delete(link.privatePath, recursive = true)
                } finally {
                    privateStorage.close()
                }
            }
            return@forEach
        }

        if (isSameOrChild(changedPath, linkedRoot)) {
            if (privateActive) {
                val external = SafWorkspaceStorage(context, Uri.parse(link.externalTreeUri))
                try {
                    if (activeStorage.exists(link.privatePath)) {
                        syncWorkspaceEntry(activeStorage, link.privatePath, external, link.externalPath, overwriteExisting = true)
                    } else {
                        if (external.exists(link.externalPath)) external.delete(link.externalPath, recursive = true)
                        return@forEach
                    }
                } finally {
                    external.close()
                }
            } else {
                val privateStorage = FileManagementSystem(context.filesDir.toPath().resolve("workspace"))
                try {
                    if (activeStorage.exists(link.externalPath)) {
                        syncWorkspaceEntry(activeStorage, link.externalPath, privateStorage, link.privatePath, overwriteExisting = true)
                    } else {
                        if (privateStorage.exists(link.privatePath)) privateStorage.delete(link.privatePath, recursive = true)
                        return@forEach
                    }
                } finally {
                    privateStorage.close()
                }
            }
            updated += link
        } else {
            updated += link
        }
    }

    saveWorkspaceSyncLinks(context, updated)
    return updated
}

private fun isSameOrChild(candidate: String, root: String): Boolean =
    candidate == root || candidate.startsWith(root + "/")

private fun replaceWorkspacePrefix(path: String, oldRoot: String, newRoot: String): String {
    if (!isSameOrChild(path, oldRoot)) return path
    val suffix = path.removePrefix(oldRoot).trimStart('/')
    return if (suffix.isEmpty()) newRoot else "$newRoot/$suffix"
}
