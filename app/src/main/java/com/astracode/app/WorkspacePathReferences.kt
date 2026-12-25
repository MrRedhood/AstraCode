package com.astracode.app

/** Exact workspace path components, never substring prefixes such as src vs src2. */
internal fun movedWorkspacePath(path:String,source:String,destination:String):String=when {
    path==source->destination
    path.startsWith("$source/")->destination+path.removePrefix(source)
    else->path
}

internal fun retiredWorkspacePath(path:String,removed:String,directory:Boolean):Boolean=
    path==removed || (directory && path.startsWith("$removed/"))

/** Preserve most-recent-first ordering when a path changes, deduplicate and
 * bound the same list the editor persisted before the operation. */
internal fun reconcileRecentWorkspacePaths(paths:List<String>,transform:(String)->String?):List<String> =
    paths.mapNotNull(transform).filter{it.isNotBlank()}.distinct().take(10)

// A destination previously deleted outside AstraCode can still have an open
// buffer. Never relocate another item into that editor path until it is closed.
internal fun openWorkspacePathCollision(openPaths:List<String>,destination:String,directory:Boolean):Boolean =
    openPaths.any{retiredWorkspacePath(it,destination,directory)}

