package com.astracode.connectors

import java.io.File
import java.nio.file.Files
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.TreeWalk

/** No stored credentials or arbitrary transports are involved in a public import. */
object ProjectClone {
    fun githubUrl(input: String): String? {
        val slug = input.trim().removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
        if (!slug.matches(Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9._-]{1,100}")) ||
            slug.substringAfter('/') in setOf(".", "..")) return null
        return "https://github.com/$slug.git"
    }

    fun github(input: String, directory: File) {
        val source = requireNotNull(githubUrl(input)) { "Enter owner/repository" }
        cloneNew(source,directory)
    }

    /** Only use on a new, unpublished app-managed directory. */
    internal fun cloneNew(source: String, directory: File) {
        require(directory.isDirectory && !Files.isSymbolicLink(directory.toPath()) &&
            directory.list()?.isEmpty() == true) { "Choose a new, empty project" }
        Git.cloneRepository().setURI(source).setDirectory(directory)
            .setCloneSubmodules(false).setNoCheckout(true).setTimeout(45).call().use { git ->
            val repo = git.repository
            val head = requireNotNull(repo.resolve(Constants.HEAD)) { "The remote has no default commit" }
            val tree = RevWalk(repo).use { it.parseCommit(head).tree }
            var bytes = 0L
            var entries = 0
            // Reject links, submodules and project metadata before writing the first worktree file.
            TreeWalk(repo).use { walk ->
                walk.addTree(tree)
                walk.isRecursive = true
                while (walk.next()) {
                    val parts = walk.pathString.split('/')
                    require(parts.size <= 64 && parts.none {
                        it.isBlank() || it == "." || it == ".." || it.equals(".git",true) ||
                            it.startsWith(".astracode",true) || '\\' in it
                    }) { "Unsupported project path" }
                    val mode = walk.getFileMode(0)
                    require(mode == FileMode.REGULAR_FILE || mode == FileMode.EXECUTABLE_FILE) {
                        "Choose a project without links or submodules"
                    }
                    val length = repo.open(walk.getObjectId(0)).size
                    bytes += length
                    entries++
                    require(length <= 20L * 1024 * 1024 && bytes <= 100L * 1024 * 1024 && entries <= 12_000) {
                        "Project exceeds the mobile checkout limit"
                    }
                }
            }
            git.checkout().setStartPoint(Constants.HEAD).setAllPaths(true).call()
        }
    }
}
