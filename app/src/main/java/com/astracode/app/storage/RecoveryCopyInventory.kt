package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import java.util.concurrent.CancellationException

/** Only provider metadata is inspected. Backup-shaped names are observations,
 * not proof that the current contents are an authentic earlier version. */
internal data class RecoveryInventoryRow(
    val identity: String,
    val name: String,
    val type: FileEntryType,
    val reportedBytes: Long?,
)
internal data class RecoveryInventoryPage(val rows: List<RecoveryInventoryRow>, val complete: Boolean)
internal data class RecoveryCopyItem(val path: String, val reportedBytes: Long?)
internal data class RecoveryCopyInventory(
    val copies: List<RecoveryCopyItem>,
    val complete: Boolean,
    val knownReportedBytes: Long?,
    val unknownSizeCount: Int,
)

private val backupNamePattern = Regex(
    "^\\.astracode-backup-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?:\\..+)?$"
)

private fun validInventoryName(name: String) =
    name.length in 1..255 && name != "." && name != ".." &&
        '/' !in name && '\\' !in name && name.none {
            it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
        }

/** Root-first traversal of exact child identities. Never use an ambiguous
 * display path to read or mutate a document. Unavailable, truncated, duplicate
 * or cyclic listings make the inventory explicitly incomplete. */
internal fun inventoryRecoveryCopies(
    rootIdentity: String,
    maxRows: Int = 5000,
    maxFolders: Int = 64,
    maxDepth: Int = 32,
    list: (folderIdentity: String, remainingRows: Int) -> RecoveryInventoryPage,
): RecoveryCopyInventory {
    require(maxRows in 1..20_000 && maxFolders in 1..256 && maxDepth in 0..128)
    data class Folder(val identity: String, val path: String, val depth: Int, val ancestors: Set<String>)
    data class Observed(val item: RecoveryCopyItem, val ancestors: Set<String>)
    val pending = ArrayDeque<Folder>()
    pending.add(Folder(rootIdentity, "", 0, setOf(rootIdentity)))
    val seen = mutableSetOf(rootIdentity)
    val ambiguous = mutableSetOf<String>()
    val observed = linkedMapOf<String, Observed>()
    var rows = 0
    var folders = 0
    var complete = true
    while (pending.isNotEmpty()) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (rows >= maxRows || folders >= maxFolders) { complete = false; break }
        val folder = pending.removeFirst()
        if (folder.ancestors.any { it in ambiguous }) { complete = false; continue }
        folders++
        val page = try {
            list(folder.identity, maxRows - rows)
        } catch (error: Exception) {
            if (error is CancellationException || error is InterruptedException) throw error
            if (folder.path.isEmpty()) throw error
            complete = false
            continue
        }
        val remaining = maxRows - rows
        if (!page.complete || page.rows.size > remaining) {
            // A cut-off listing cannot establish path uniqueness, so do not
            // display paths from this folder as confirmed observations.
            rows += minOf(page.rows.size, remaining)
            complete = false
            continue
        }
        rows += page.rows.size
        val names = page.rows.groupingBy { it.name }.eachCount()
        val identities = page.rows.groupingBy { it.identity }.eachCount()
        for (child in page.rows) {
            if (!validInventoryName(child.name) || child.identity.isBlank() ||
                names[child.name] != 1 || identities[child.identity] != 1) {
                complete = false
                ambiguous += child.identity
                observed.remove(child.identity)
                continue
            }
            if (!seen.add(child.identity) || child.identity in ambiguous) {
                complete = false
                ambiguous += child.identity
                observed.remove(child.identity)
                continue
            }
            val path = if (folder.path.isEmpty()) child.name else folder.path + "/" + child.name
            if (backupNamePattern.matches(child.name)) {
                if (child.type == FileEntryType.FILE) {
                    observed[child.identity] = Observed(RecoveryCopyItem(path, child.reportedBytes?.takeIf { it >= 0 }), folder.ancestors)
                } else complete = false
                continue
            }
            if (WorkspaceSafety.isReservedPath(child.name)) continue
            if (child.type == FileEntryType.DIRECTORY) {
                if (folder.depth < maxDepth) pending.add(Folder(child.identity, path, folder.depth + 1, folder.ancestors + child.identity))
                else complete = false
            }
        }
    }
    // If a provider exposed a parent through multiple paths, suppress the
    // descendants of any now-ambiguous directory from this snapshot.
    val copies = observed.values.filterNot { item -> item.ancestors.any { it in ambiguous } }.map { it.item }.sortedBy { it.path }
    var total: Long? = 0L
    var unknown = 0
    for (copy in copies) {
        val bytes = copy.reportedBytes
        if (bytes == null) unknown++
        else total = total?.let { if (bytes > Long.MAX_VALUE - it) null else it + bytes }
    }
    return RecoveryCopyInventory(copies, complete, total, unknown)
}
