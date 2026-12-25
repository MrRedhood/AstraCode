package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal fun isValidManagedWorkspaceId(id:String):Boolean =
    Regex("managed-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}").matches(id)

private fun attributesOrMissing(path:Path):BasicFileAttributes? =
    try { Files.readAttributes(path,BasicFileAttributes::class.java,NOFOLLOW_LINKS) }
    catch (_:NoSuchFileException) { null }

private fun exactDirectory(path:Path,attributes:BasicFileAttributes) {
    require(attributes.isDirectory && !attributes.isSymbolicLink && path.toRealPath()==path) {
        "Workspace path is not the exact private directory"
    }
}

/** App filesDir is trusted, but a project or terminal may have changed the
 * managed parent or ID entry. Never resolve a symlink as another project. */
internal fun managedWorkspaceParent(appFiles:Path,create:Boolean=false):Path {
    val base=appFiles.toRealPath()
    val parent=base.resolve("named-workspaces")
    var attributes=attributesOrMissing(parent)
    if(attributes==null&&create){
        try { Files.createDirectory(parent) } catch (_:FileAlreadyExistsException) { /* Revalidate below. */ }
        attributes=attributesOrMissing(parent)?:throw IOException("Could not create the private project folder")
    }
    if(attributes!=null)exactDirectory(parent,attributes)
    return parent
}

/** Missing and redirected directories are distinct. A missing saved project is
 * not a new empty project; only the explicit allocator can create an ID. */
internal fun managedWorkspacePath(appFiles:Path,id:String,requireExisting:Boolean=true):Path {
    require(isValidManagedWorkspaceId(id)){"Invalid managed workspace ID"}
    val target=managedWorkspaceParent(appFiles).resolve(id)
    val attributes=attributesOrMissing(target)
    if(attributes==null){
        if(requireExisting)throw IOException("Saved project folder is missing. Restore the files or remove only the unavailable bookmark.")
    }else exactDirectory(target,attributes)
    return target
}

internal fun newManagedWorkspacePath(appFiles:Path,id:String):Path {
    require(isValidManagedWorkspaceId(id)){"Invalid managed workspace ID"}
    val target=managedWorkspaceParent(appFiles,create=true).resolve(id)
    require(attributesOrMissing(target)==null){"The selected private project ID already exists"}
    return target
}

internal fun openExistingManagedWorkspace(appFiles:Path,id:String):FileManagementSystem {
    val target=managedWorkspacePath(appFiles,id)
    val storage=FileManagementSystem(target,createRoot=false)
    if(storage.rootDirectory!=target){
        storage.close()
        throw IOException("Workspace path changed before opening")
    }
    return storage
}

/** Delete a confirmed exact directory. The file-tree walk has no FOLLOW_LINKS:
 * links inside a project are removed as entries, never traversed. */
private fun deleteNoFollowDirectory(root:Path) {
    val attributes=attributesOrMissing(root)?:return
    exactDirectory(root,attributes)
    Files.walkFileTree(root,object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult {
            require(dir.startsWith(root))
            exactDirectory(dir,attrs)
            return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult {
            require(file.startsWith(root)&&file.parent.toRealPath()==file.parent)
            // The final entry may be a symlink. Files.delete deletes that
            // link itself; the visitor never walks its target.
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir:Path,exc:IOException?):FileVisitResult {
            if(exc!=null)throw exc
            val current=attributesOrMissing(dir)?:return FileVisitResult.CONTINUE
            exactDirectory(dir,current)
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

/** False means the folder is genuinely missing, so only a confirmed bookmark
 * removal should follow. An unsafe/inaccessible path throws, not false. */
internal fun deleteManagedWorkspaceTree(appFiles:Path,id:String):Boolean {
    val target=managedWorkspacePath(appFiles,id,requireExisting=false)
    if(attributesOrMissing(target)==null)return false
    deleteNoFollowDirectory(target)
    return true
}

/** Private fallback has a fixed identity too; nested links are not traversed. */
internal fun privateWorkspacePath(appFiles:Path):Path {
    val root=appFiles.toRealPath().resolve("workspace")
    attributesOrMissing(root)?.let{exactDirectory(root,it)}
    return root
}
internal fun deletePrivateWorkspaceTree(appFiles:Path){
    val root=privateWorkspacePath(appFiles)
    deleteNoFollowDirectory(root)
}
