package com.astracode.connectors

import java.io.File
import java.nio.file.Files
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode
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
        Git.init().setDirectory(directory).call().use { git ->
            val repo = git.repository
            // Fetch and validate the same advertised commit, without checking out an unexamined tree.
            repo.config.apply {
                setString("remote","origin","url",source)
                setString("remote","origin","fetch","+refs/heads/*:refs/remotes/origin/*")
                save()
            }
            val refs = git.fetch().setRemote("origin").setTimeout(45).call()
            val remote = requireNotNull(refs.getAdvertisedRef(Constants.HEAD)) { "The remote has no default branch" }
            val head = requireNotNull(remote.objectId) { "The remote has no default commit" }
            val target = if (remote.isSymbolic) remote.leaf else refs.advertisedRefs.firstOrNull {
                it.name.startsWith(Constants.R_HEADS) && it.objectId == head
            }
            require(target != null && target.name.startsWith(Constants.R_HEADS)) { "The default branch is unavailable" }
            val branch = target.name.removePrefix(Constants.R_HEADS)
            val tracking = "refs/remotes/origin/" + branch
            require(repo.exactRef(tracking)?.objectId == head) { "Remote branch changed during clone" }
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
            git.checkout().setName(branch).setCreateBranch(true).setStartPoint(tracking)
                .setUpstreamMode(SetupUpstreamMode.TRACK).call()
            check(repo.resolve(Constants.HEAD) == head) { "Checkout did not select the default commit" }
        }
    }
}
