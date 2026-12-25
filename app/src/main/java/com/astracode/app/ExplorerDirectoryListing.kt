package com.astracode.app

import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.WorkspaceStorage

internal enum class ExplorerDirectoryStatus { LOADING, READY, FAILED }

/** A directory read is evidence for precisely one storage instance, path and
 * refresh request. A cancelled/superseded request cannot describe another view. */
internal data class ExplorerDirectoryListing(
    val storage:WorkspaceStorage,
    val directory:String,
    val revision:Int,
    val entries:List<FileEntry> = emptyList(),
    val folderCounts:Map<String,Int?> = emptyMap(),
    val failed:Boolean = false,
){
    fun matches(source:WorkspaceStorage,path:String,refresh:Int):Boolean =
        storage===source&&directory==path&&revision==refresh
    val status get()=if(failed)ExplorerDirectoryStatus.FAILED else ExplorerDirectoryStatus.READY
}

internal fun currentExplorerDirectory(
    listing:ExplorerDirectoryListing?,storage:WorkspaceStorage,path:String,revision:Int,
):ExplorerDirectoryListing?=listing?.takeIf{it.matches(storage,path,revision)}
