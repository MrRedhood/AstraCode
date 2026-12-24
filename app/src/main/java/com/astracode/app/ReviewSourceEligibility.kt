package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/**
 * A path absent from the eligible source map may still exist as an oversized,
 * protected, repaired/BOM-bearing, or otherwise inaccessible file. Never infer
 * deletion from this filter. Prove actual absence without following symlinks.
 */
internal fun confirmedReviewPathAbsent(storage:WorkspaceStorage,path:String):Boolean{
    val normalized=WorkspaceSafety.validatePath(path)
    val privateStorage=requireNotNull(storage as? FileManagementSystem){"A private workspace is required to prove a source deletion."}
    val root=privateStorage.rootDirectory
    fun checkRoot(){
        val attrs=Files.readAttributes(root,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
        check(attrs.isDirectory&&!attrs.isSymbolicLink&&root.toRealPath()==root){"Review workspace root changed or is not safely accessible."}
    }
    checkRoot()
    var current=root
    val parts=normalized.split('/')
    for((index,part) in parts.withIndex()){
        current=current.resolve(part)
        val attrs=try{
            Files.readAttributes(current,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
        }catch(_:NoSuchFileException){
            // Check the storage implementation's root/symlink guard too. Any
            // permission, resolution or metadata error fails closed, not absent.
            check(!privateStorage.exists(normalized)){"Source appeared during review snapshot; retry."}
            checkRoot()
            return true
        }
        check(!attrs.isSymbolicLink&&current.toRealPath()==current){"A source path changed to an unreviewable symbolic link."}
        if(index<parts.lastIndex)check(attrs.isDirectory){"A source parent is no longer a reviewable directory."}
    }
    return false // Existing file, folder or special path; not a deletion.
}

internal suspend fun checkedReviewSources(storage:WorkspaceStorage,checkpoint:Map<String,String>):Map<String,String>{
    require("@time" in checkpoint&&"@paths" !in checkpoint){"Automatic review needs a complete development checkpoint."}
    val current=projectSources(storage)
    for(path in checkpoint.keys){
        currentCoroutineContext().ensureActive()
        if(path=="@time"||path in current)continue
        check(confirmedReviewPathAbsent(storage,path)){
            "Previously eligible source is still present but cannot be reviewed: "+cleaned(path).take(160)+
                ". Restore readable, unprotected bounded UTF-8 source or review locally; no deletion inferred."
        }
    }
    return current
}
