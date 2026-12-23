package com.astracode.connectors

import java.io.File
import java.nio.file.Files
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.CreateBranchCommand.SetupUpstreamMode
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.TreeWalk

import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

/** Authentication is supplied only for a fresh repository with a normalized GitHub origin. */
object ProjectClone {
    fun githubUrl(input: String): String? {
        val slug = input.trim().removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
        if (!slug.matches(Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9._-]{1,100}")) ||
            slug.substringAfter('/') in setOf(".", "..")) return null
        return "https://github.com/$slug.git"
    }

    fun github(input: String, directory: File, token: String? = null, ssh: ((String) -> String)? = null) {
        val source = requireNotNull(githubUrl(input)) { "Enter owner/repository" }
        require(ssh == null || token == null)
        AstraOfflineNetwork.beginExternal().use { cloneNew(source, directory, token, ssh) }
    }

    fun origin(directory: File): String = Git.open(directory).use { git ->
        val remote = git.repository.config.getString("remote", "origin", "url").orEmpty()
        require(remote.startsWith("https://github.com/") || remote.startsWith("git@github.com:")) {
            "This project needs a GitHub origin"
        }
        requireNotNull(githubUrl(remote.removePrefix("git@github.com:"))) { "Invalid GitHub origin" }
    }

    // Only the isolated repository talks to GitHub. Never authenticate using project-controlled config.
    fun updateTracking(directory: File, isolated: File) {
        Git.open(directory).use { git ->
            require(origin(directory) == origin(isolated)) { "Origin changed. Try again." }
            val uri = isolated.toURI().toString()
            git.fetch().setRemote(uri).setTransportConfigCallback { require(it.uri.scheme == "file") }
                .setRefSpecs(RefSpec("+refs/remotes/origin/*:refs/remotes/origin/*")).call()
        }
    }

    internal fun cloneNew(source: String, directory: File, token: String? = null, ssh: ((String) -> String)? = null) {
        require(directory.isDirectory && !Files.isSymbolicLink(directory.toPath()) &&
            directory.list()?.isEmpty() == true) { "Choose a new, empty project" }
        if (token != null || ssh != null) require(githubUrl(source) == source)
        Git.init().setDirectory(directory).call().use { git ->
            val repo = git.repository
            val url = if (ssh == null) source else "git@github.com:" + source.removePrefix("https://github.com/")
            repo.config.apply {
                setString("remote", "origin", "url", url)
                setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
                setString("http", null, "followRedirects", "false")
                save()
            }
            val (branch, head) = if (ssh != null) {
                val output = ssh(url)
                val ref = output.lineSequence().first { it.startsWith("ref: refs/heads/") && it.endsWith("\tHEAD") }
                val hash = output.lineSequence().first { it.endsWith("\tHEAD") && !it.startsWith("ref:") }
                ref.substringAfter("ref: refs/heads/").substringBefore('\t') to
                    org.eclipse.jgit.lib.ObjectId.fromString(hash.substringBefore('\t'))
            } else {
                val fetch = git.fetch().setRemote("origin").setTimeout(45)
                val credentials = token?.let { UsernamePasswordCredentialsProvider("x-access-token", it) }
                if (credentials != null) {
                    fetch.setTransportConfigCallback { require(it.uri.toString() == source) }
                    fetch.setCredentialsProvider(credentials)
                }
                val refs = try { fetch.call() } finally { credentials?.clear() }
                val remote = requireNotNull(refs.getAdvertisedRef(Constants.HEAD)) { "The remote has no default branch" }
                val id = requireNotNull(remote.objectId) { "The remote has no default commit" }
                val target = if (remote.isSymbolic) remote.leaf else refs.advertisedRefs.firstOrNull {
                    it.name.startsWith(Constants.R_HEADS) && it.objectId == id
                }
                require(target != null && target.name.startsWith(Constants.R_HEADS)) { "The default branch is unavailable" }
                target.name.removePrefix(Constants.R_HEADS) to id
            }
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
