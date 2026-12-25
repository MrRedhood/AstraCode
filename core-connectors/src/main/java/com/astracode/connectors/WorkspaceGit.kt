package com.astracode.connectors

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.revwalk.RevSort
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.util.io.DisabledOutputStream
import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.treewalk.filter.PathFilter
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.lib.FileMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

data class GitSummary(
    val branch: String,
    val staged: List<String>,
    val changed: List<String>,
    val conflicts: List<String>,
    val history: List<String>,
    val head: String?,
    val indexHash: Int,
)

enum class GitDiffKind { WORKING_FILE, INDEX_FILE, PATCH, UNAVAILABLE }

data class GitDiffPreview(
    val text: String,
    val kind: GitDiffKind,
    val truncated: Boolean = false,
    // True if the index/worktree contains new or changed blob bytes. Deletions
    // and mode-only changes need no added-whitespace validation.
    val checksNewContent: Boolean = true,
) {
    val displayText: String get() = text + if (truncated) "\n[Truncated]" else ""
    // Raw file text can contain any syntax, including a literal diff header.
    val hasHunks: Boolean get() = kind == GitDiffKind.PATCH &&
        text.lineSequence().any { it.startsWith("@@ ") && " @@" in it }
}

private const val GIT_PREVIEW_SOURCE_LIMIT = 256 * 1024
private const val GIT_PREVIEW_DISPLAY_LIMIT = 64000

data class GitExplorerStatus(
    val branch: String,
    val staged: List<String>,
    val working: List<String>,
    val conflicts: List<String>,
    val partial: Boolean,
)

data class GitGraphCommit(
    val id: String, val title: String, val parents: List<String>, val localBranches: List<String>, val head: Boolean,
)

data class GitGraphChange(val operation: String, val path: String)

data class GitBlameLine(val line:Int,val commit:String,val author:String,val epochSeconds:Long,val summary:String)
data class GitBlamePage(val head:String,val lines:List<GitBlameLine>)
data class GitMergeInputs(val head:String,val base:String,val incoming:String,val ours:String?=null,val conflictSignature:String?=null)

/** Local index and object database operations. No implicit network or shell commands. */
class WorkspaceGit(directory: File) {
    private val root = directory.canonicalFile
    private val metadata = File(root, ".git")

    fun initialized() = metadata.isDirectory && !Files.isSymbolicLink(metadata.toPath()) &&
        File(metadata, "HEAD").isFile

    fun initialize() {
        require(root.isDirectory && !metadata.exists() && !Files.isSymbolicLink(metadata.toPath()))
        Git.init().setDirectory(root).setInitialBranch("main").call().use { git ->
            val excludes = File(git.repository.directory, "info/exclude")
            excludes.parentFile.mkdirs()
            excludes.appendText("\n.astracode-*\n.gradle/\nbuild/\nlocal.properties\n.env*\n*.jks\n*.keystore\n*.p12\n*.pfx\n*.base64.txt\nkey.properties\nkeystore.properties\n")
        }
    }

    private fun <T> read(action: (Git) -> T): T {
        require(initialized()) { "No local repository" }
        return Git.open(root).use { git ->
            require(git.repository.workTree.canonicalFile == root && git.repository.directory.canonicalFile == metadata)
            action(git)
        }
    }

    private fun validate(path: String) {
        require(path.split('/').none { it.isBlank() || it == "." || it == ".." || it == ".git" || it.startsWith(".astracode-") })
        require('\\' !in path && '\u0000' !in path)
        val file = File(root, path)
        require(file.canonicalFile == file.absoluteFile && !file.isDirectory && !Files.isSymbolicLink(file.toPath()))
    }

    fun summary(): GitSummary = read { git ->
        val repo = git.repository
        val status = git.status().call()
        val head = repo.resolve(Constants.HEAD)
        val commits = if (head == null) emptyList() else git.log().setMaxCount(15).call().map {
            it.name.take(8) + "  " + it.shortMessage.take(150)
        }
        GitSummary(repo.branch, (status.added + status.changed + status.removed).sorted(),
            (status.modified + status.missing + status.untracked).filterNot {
                it.split('/').any { name -> name.startsWith(".astracode-") }
            }.sorted(), status.conflicting.sorted(), commits, head?.name,
            repo.readDirCache().let { cache -> (0 until cache.entryCount).fold(1) { hash, i ->
                val item = cache.getEntry(i)
                31 * hash + listOf(item.pathString, item.fileMode.bits, item.objectId.name).hashCode()
            } })
    }


    /** Bounded decoration result: no revision history or index hashing. Caller must
     * budget the repository's metadata and worktree before this read. Never expose
     * protected or symlinked paths, including missing files beneath redirected parents. */
    fun explorerStatus(maximum: Int = 4000): GitExplorerStatus = read { git ->
        require(maximum in 32..5000)
        fun cancelled() {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Git status cancelled")
        }
        cancelled()
        val status = git.status().setProgressMonitor(object : org.eclipse.jgit.lib.ProgressMonitor {
            override fun start(totalTasks: Int) {}
            override fun beginTask(title: String, totalWork: Int) {}
            override fun update(completed: Int) {}
            override fun endTask() {}
            override fun isCancelled(): Boolean = Thread.currentThread().isInterrupted
        }).call()
        cancelled()
        val seen = linkedSetOf<String>()
        var partial = false
        fun eligible(path: String): Boolean {
            if (path.isEmpty() || path.length > 400 || '\\' in path ||
                path.any { it.code < 32 || it.code == 127 || it.code in 0x202a..0x202e || it.code in 0x2066..0x2069 }) return false
            if (path.split('/').any { part ->
                val name = part.lowercase(java.util.Locale.ROOT)
                name.isEmpty() || name == "." || name == ".." || name == ".git" ||
                    name.startsWith(".astracode-") || name.startsWith(".env") ||
                    name in setOf("key.properties","keystore.properties","local.properties","credentials","secrets","id_rsa","id_ed25519") ||
                    listOf(".jks",".keystore",".p12",".pfx",".base64.txt",".pem",".key").any { name.endsWith(it) }
            }) return false
            if (AiSecretRedactor.redact(path).content != path) return false
            val file = File(root, path)
            return file.canonicalFile == file.absoluteFile &&
                !Files.isSymbolicLink(file.toPath()) && !file.isDirectory
        }
        fun select(paths: Collection<String>): List<String> = buildList {
            for (path in paths.sorted()) {
                cancelled()
                if (!eligible(path)) continue
                if (path !in seen && seen.size >= maximum) { partial = true; continue }
                seen += path
                add(path)
            }
        }
        val conflicts = select(status.conflicting)
        val staged = select(status.added + status.changed + status.removed)
        val working = select(status.modified + status.missing + status.untracked)
        GitExplorerStatus(git.repository.branch, staged, working, conflicts, partial)
    }

    /** Topological history of existing local branches and HEAD. Never writes refs or fetches. */
    fun historyGraph(maximum: Int = 60): List<GitGraphCommit> = read { git ->
        require(maximum in 1..120)
        val repo = git.repository
        val head = repo.resolve(Constants.HEAD)
        val refs = repo.refDatabase.getRefs(Constants.R_HEADS).values.sortedBy { it.name }.take(32)
        val labels = refs.mapNotNull { ref ->
            ref.objectId?.name?.let { it to ref.name.removePrefix(Constants.R_HEADS).take(80) }
        }.groupBy({ it.first },{ it.second })
        RevWalk(repo).use { walker ->
            walker.sort(RevSort.TOPO)
            (refs.mapNotNull { it.objectId } + listOfNotNull(head)).distinct().forEach { id ->
                walker.markStart(walker.parseCommit(id))
            }
            buildList {
                while (size < maximum) {
                    val node = walker.next() ?: break
                    add(GitGraphCommit(node.name,AiSecretRedactor.redact(node.shortMessage).content.take(180),
                        node.parents.map { it.name }.take(12),labels[node.name].orEmpty(),node.name == head?.name))
                }
            }
        }
    }

    /** Compare the selected existing commit against one parent; root commits compare against empty. */
    fun historyChanges(id: String, parentIndex: Int = 0, maximum: Int = 120): List<GitGraphChange> = read { git ->
        require(id.matches(Regex("[0-9a-f]{40}")) && parentIndex in 0..11 && maximum in 1..120)
        val repo = git.repository
        RevWalk(repo).use { walk ->
            val commit = walk.parseCommit(ObjectId.fromString(id))
            require(parentIndex == 0 && commit.parentCount == 0 || parentIndex < commit.parentCount)
            repo.newObjectReader().use { reader ->
                val after = CanonicalTreeParser().apply { reset(reader,commit.tree.id) }
                val before = if (commit.parentCount == 0) EmptyTreeIterator()
                    else CanonicalTreeParser().apply { reset(reader,walk.parseCommit(commit.getParent(parentIndex)).tree.id) }
                DiffFormatter(DisabledOutputStream.INSTANCE).use { formatter ->
                    formatter.setRepository(repo)
                    formatter.scan(before,after).take(maximum).map { diff ->
                        val path = if (diff.changeType == org.eclipse.jgit.diff.DiffEntry.ChangeType.DELETE) diff.oldPath else diff.newPath
                        GitGraphChange(diff.changeType.name,AiSecretRedactor.redact(path).content.take(240))
                    }
                }
            }
        }
    }

    /** ObjectLoader.getBytes(limit) may bypass its limit for cached small
     * blobs. Check the declared size before allocating and verify exact EOF,
     * consistently for committed, conflict-stage and initial index source. */
    private fun readBoundedBlob(
        repo: Repository,
        id: ObjectId,
        limit: Int,
        limitMessage: String,
        sizeMessage: String,
    ): ByteArray {
        val loader = repo.open(id, Constants.OBJ_BLOB)
        val size = loader.size
        require(size in 0L..limit.toLong()) { limitMessage }
        val bytes = ByteArray(size.toInt())
        loader.openStream().use { stream ->
            var offset = 0
            while (offset < bytes.size) {
                val count = stream.read(bytes, offset, bytes.size - offset)
                require(count in 1..(bytes.size - offset)) { sizeMessage }
                offset += count
            }
            require(stream.read() == -1) { sizeMessage }
        }
        return bytes
    }

    private fun readBlob(git:Git,commit:org.eclipse.jgit.revwalk.RevCommit,path:String):ByteArray{
        return requireNotNull(TreeWalk.forPath(git.repository,path,commit.tree)){"File is absent in selected commit"}.use{walk->
            require(walk.getFileMode(0) in setOf(FileMode.REGULAR_FILE,FileMode.EXECUTABLE_FILE)){"Only committed regular text files are supported"}
            readBoundedBlob(git.repository,walk.getObjectId(0),512*1024,
                "Committed file exceeds the 512 KiB source limit", "Committed file size could not be verified")
        }
    }
    private fun requireSavedBlameSource(path:String,bytes:ByteArray){
        validate(path)
        val file=File(root,path)
        require(file.isFile&&file.length()==bytes.size.toLong()){"Saved source changed"}
        Files.newInputStream(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use{input->
            val buffer=ByteArray(8192);var offset=0
            while(offset<bytes.size){
                val count=input.read(buffer,0,minOf(buffer.size,bytes.size-offset))
                require(count>0){"Saved source changed"}
                for(i in 0 until count)require(buffer[i]==bytes[offset+i]){"Saved source changed"}
                offset+=count
            }
            require(input.read()==-1){"Saved source changed"}
        }
        validate(path)
    }
    /** Lightweight stale receipt check; no blame rerun or history traversal. */
    fun blamePageStillCurrent(path:String,expectedHead:String,expected:String):Boolean=runCatching{
        read{git->
            val bytes=expected.toByteArray(Charsets.UTF_8)
            require(bytes.size<=524288)
            require(git.repository.resolve(Constants.HEAD)?.name==expectedHead)
            requireSavedBlameSource(path,bytes)
            require(git.repository.resolve(Constants.HEAD)?.name==expectedHead)
            true
        }
    }.getOrDefault(false)
    /** One explicit bounded batch, no fetch or working-tree/index changes. */
    fun blamePage(path:String,firstLine:Int,maximumLines:Int,expected:String):GitBlamePage=read{git->
        validate(path)
        val bytes=expected.toByteArray(Charsets.UTF_8)
        require(firstLine in 1..100000 && maximumLines in 1..24&&bytes.size<=524288)
        requireSavedBlameSource(path,bytes)
        val head=requireNotNull(git.repository.resolve(Constants.HEAD)){"No committed history"}
        require(git.log().add(head).setMaxCount(501).call().count()<=500){"History exceeds inline blame limit of 500 commits"}
        RevWalk(git.repository).use{walk->
            val commit=walk.parseCommit(head)
            require(readBlob(git,commit,path).contentEquals(bytes)){"Save and commit the exact source before viewing committed blame"}
            val result=git.blame().setFilePath(path).setStartCommit(head).setFollowFileRenames(false).call()
                ?:error("No blame result for this file")
            require(firstLine<=result.resultContents.size()){"Line is outside committed source"}
            val rows=(firstLine..minOf(firstLine+maximumLines-1,result.resultContents.size())).mapNotNull{line->
                val origin=result.getSourceCommit(line-1)?:return@mapNotNull null
                GitBlameLine(line,origin.name,AiSecretRedactor.redact(origin.authorIdent.name).content.replace('\n',' ').replace('\r',' ').take(80),
                    origin.commitTime.toLong(),AiSecretRedactor.redact(origin.shortMessage).content.replace('\n',' ').replace('\r',' ').take(150))
            }
            require(rows.isNotEmpty()){"No committed origins"}
            requireSavedBlameSource(path,bytes)
            require(git.repository.resolve(Constants.HEAD)==head){"Git HEAD changed during blame"}
            GitBlamePage(head.name,rows)
        }
    }
    fun blameLine(path:String,line:Int,expected:String):GitBlameLine=blamePage(path,line,1,expected).lines.single()
    /** Exact known common ancestor and incoming file bytes; does not merge or change any ref. */
    fun mergeInputs(path:String,baseId:String,incomingId:String):GitMergeInputs=read{git->
        validate(path)
        require(baseId.matches(Regex("[0-9a-f]{40}"))&&incomingId.matches(Regex("[0-9a-f]{40}"))){"Use exact existing full commit IDs"}
        val head=requireNotNull(git.repository.resolve(Constants.HEAD)){"No local committed history"}
        RevWalk(git.repository).use{walk->
            val base=walk.parseCommit(ObjectId.fromString(baseId))
            val incoming=walk.parseCommit(ObjectId.fromString(incomingId))
            val current=walk.parseCommit(head)
            require(walk.isMergedInto(base,current)&&walk.isMergedInto(base,incoming)){"Selected base is not a common ancestor"}
            fun text(commit:org.eclipse.jgit.revwalk.RevCommit):String=readBlob(git,commit,path).decodeToString(throwOnInvalidSequence=true).also{
                require('\u0000' !in it && !it.startsWith('\ufeff') && it.length<=160000){"Unsupported binary, BOM or large source"}
            }
            GitMergeInputs(head.name,text(base),text(incoming))
        }
    }

    private fun conflictEntries(index:org.eclipse.jgit.dircache.DirCache,path:String):List<org.eclipse.jgit.dircache.DirCacheEntry>{
        val entries=(0 until index.entryCount).map{index.getEntry(it)}.filter{it.pathString==path}
        require(entries.map{it.stage}==listOf(1,2,3)){"Only three-stage regular text conflicts are supported"}
        require(entries.all{it.fileMode in setOf(FileMode.REGULAR_FILE,FileMode.EXECUTABLE_FILE)}&&
            entries.map{it.fileMode.bits}.distinct().size==1){"A mode, add/delete or binary conflict needs manual Git handling"}
        return entries
    }
    private fun conflictSignature(entries:List<org.eclipse.jgit.dircache.DirCacheEntry>):String =
        java.security.MessageDigest.getInstance("SHA-256").digest(entries.joinToString("\n"){
            "${it.stage}:${it.fileMode.bits}:${it.objectId.name}"
        }.toByteArray()).joinToString(""){"%02x".format(it)}
    /** Exact stage 1/2/3 source from the local index; no repository edits. */
    fun mergeConflictInputs(path:String):GitMergeInputs=read{git->
        validate(path)
        val head=requireNotNull(git.repository.resolve(Constants.HEAD))
        val entries=conflictEntries(git.repository.readDirCache(),path)
        fun source(entry:org.eclipse.jgit.dircache.DirCacheEntry):String=readBoundedBlob(
            git.repository,entry.objectId,512*1024,
            "Conflict-stage file exceeds the 512 KiB source limit", "Conflict-stage file size could not be verified",
        ).decodeToString(throwOnInvalidSequence=true).also{
                require(it.length<=160000&&'\u0000' !in it&&!it.startsWith('\ufeff')){"Unsupported conflict text"}
            }
        GitMergeInputs(head.name,source(entries[0]),source(entries[2]),source(entries[1]),conflictSignature(entries))
    }
    /**
     * Explicit stage of reviewed resolution only. Hold the index lock, verify
     * original conflict stages/HEAD, and stage exact approved text bytes (not
     * whatever concurrent external writes may leave in the working file).
     */
    fun stageResolvedConflict(path:String,reviewedHead:String,reviewedSignature:String,expected:String):String=read{git->
        validate(path)
        val bytes=expected.toByteArray(Charsets.UTF_8)
        require(bytes.size<=512*1024&&expected==AiSecretRedactor.redact(expected).content&&
            expected.lines().none{it.startsWith("<<<<<<<")||it.startsWith("=======")||it.startsWith(">>>>>>>")})
        val file=File(root,path)
        val index=git.repository.lockDirCache()
        try{
            require(git.repository.resolve(Constants.HEAD)?.name==reviewedHead){"Git HEAD changed"}
            val original=conflictEntries(index,path)
            require(conflictSignature(original)==reviewedSignature){"Conflict index stages changed"}
            validate(path)
            require(file.isFile&&file.length()==bytes.size.toLong()){"Saved resolution changed"}
            file.inputStream().use{input->
                val buffer=ByteArray(8192);var offset=0
                while(offset<bytes.size){
                    val count=input.read(buffer,0,minOf(buffer.size,bytes.size-offset))
                    require(count>0){"Saved resolution truncated"} 
                    for(i in 0 until count)require(buffer[i]==bytes[offset+i]){"Saved resolution changed"}
                    offset+=count
                }
                require(input.read()==-1){"Saved resolution grew"}
            }
            val id=git.repository.newObjectInserter().use{writer->
                val inserted=writer.insert(Constants.OBJ_BLOB,bytes);writer.flush();inserted
            }
            val replacement=org.eclipse.jgit.dircache.DirCacheEntry(path).apply{
                setFileMode(original[1].fileMode);setObjectId(id);setLength(bytes.size)
            }
            val builder=index.builder()
            var added=false
            for(i in 0 until index.entryCount){
                val entry=index.getEntry(i)
                if(entry.pathString==path){if(!added){builder.add(replacement);added=true}}
                else builder.add(entry)
            }
            require(added);check(builder.commit()){"Could not commit the resolved index"}
            id.name
        }finally{index.unlock()}
    }

    fun stage(path: String) {
        validate(path)
        require(File(root, path).length() <= 16L * 1024 * 1024) { "File exceeds the 16 MiB staging limit" }
        read { git ->
            require(path in summary().changed) { "Refresh changes before staging" }
            git.add().addFilepattern(path).setUpdate(!File(root, path).exists()).call()
        }
    }

    fun unstage(path: String) {
        validate(path)
        read { git ->
            require(path in summary().staged)
            if (git.repository.resolve(Constants.HEAD) == null) git.rm().setCached(true).addFilepattern(path).call()
            else git.reset().addPath(path).call()
        }
    }

    /** Raw new-file previews are bounded by actual bytes read, not just
     * the size observed before opening. Never decode binary/invalid UTF-8
     * as apparently valid source and never cut a surrogate pair. */
    private fun rawPreview(bytes: ByteArray, kind: GitDiffKind): GitDiffPreview {
        val source = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        if (source == null || '\u0000' in source)
            return GitDiffPreview("Binary or non-UTF-8 file; text preview unavailable.", GitDiffKind.UNAVAILABLE)
        if (source.length <= GIT_PREVIEW_DISPLAY_LIMIT) return GitDiffPreview(source,kind)
        val end = GIT_PREVIEW_DISPLAY_LIMIT -
            (if (Character.isHighSurrogate(source[GIT_PREVIEW_DISPLAY_LIMIT - 1])) 1 else 0)
        return GitDiffPreview(source.substring(0,end),kind,true)
    }

    fun diff(path: String, staged: Boolean): String = diffPreview(path, staged).displayText

    fun diffPreview(path: String, staged: Boolean): GitDiffPreview {
        validate(path)
        return read { git ->
            val file = File(root, path)
            val initial = git.repository.resolve(Constants.HEAD) == null
            if (!staged && path in git.status().call().untracked) {
                require(file.isFile && file.length() <= GIT_PREVIEW_SOURCE_LIMIT) { "File is too large or unavailable to preview" }
                val bytes = Files.newInputStream(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer,0,minOf(buffer.size,GIT_PREVIEW_SOURCE_LIMIT + 1 - output.size()))
                        if (count < 0) break
                        require(count > 0 && output.size() + count <= GIT_PREVIEW_SOURCE_LIMIT) {
                            "File grew beyond the 256 KiB preview limit"
                        }
                        output.write(buffer,0,count)
                    }
                    output.toByteArray()
                }
                validate(path)
                return@read rawPreview(bytes,GitDiffKind.WORKING_FILE)
            }
            if (initial && staged) {
                val entry = git.repository.readDirCache().getEntry(path) ?: error("File is no longer staged")
                require(entry.fileMode in setOf(FileMode.REGULAR_FILE,FileMode.EXECUTABLE_FILE)) { "Only staged regular files can be previewed" }
                val bytes = readBoundedBlob(git.repository,entry.objectId,GIT_PREVIEW_SOURCE_LIMIT,
                    "Staged file exceeds the 256 KiB preview limit", "Staged file size could not be verified")
                return@read rawPreview(bytes,GitDiffKind.INDEX_FILE)
            }
            var truncated = false
            val output = object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    val count = minOf(GIT_PREVIEW_DISPLAY_LIMIT - size(), len)
                    if (count < len) truncated = true
                    if (count > 0) super.write(b, off, count)
                }
                override fun write(b: Int) {
                    if (size() < GIT_PREVIEW_DISPLAY_LIMIT) super.write(b) else truncated = true
                }
            }
            val changes = git.diff().setCached(staged).setPathFilter(PathFilter.create(path)).setOutputStream(output).call()
            val checksNewContent = changes.any { entry ->
                entry.changeType != org.eclipse.jgit.diff.DiffEntry.ChangeType.DELETE &&
                    !(entry.oldId.isComplete() && entry.newId.isComplete() && entry.oldId == entry.newId)
            }
            val bytes = output.toByteArray()
            // A byte-capped patch may end midway through a code point. Drop at
            // most three trailing bytes only when the formatter actually wrote
            // beyond the cap; otherwise a decode failure is not a text patch.
            val text = (0..(if (truncated) minOf(3,bytes.size) else 0)).firstNotNullOfOrNull { drop ->
                runCatching { bytes.decodeToString(endIndex=bytes.size-drop,throwOnInvalidSequence=true) }.getOrNull()
            }
            if (text == null || '\u0000' in text)
                GitDiffPreview("Binary or non-UTF-8 patch; text preview unavailable.",GitDiffKind.UNAVAILABLE,truncated,checksNewContent)
            else if (checksNewContent && text.lineSequence().any {
                    it == "GIT binary patch" || it == "Binary files differ" ||
                        (it.startsWith("Binary files ") && it.endsWith(" differ"))
                })
                // JGit can produce valid UTF-8 headers for changed binary bytes,
                // but no textual hunks to validate. Do not claim a complete text
                // review; deletion and unchanged-blob mode changes stay valid.
                GitDiffPreview("Binary content changed; text preview unavailable.",GitDiffKind.UNAVAILABLE,truncated,true)
            else GitDiffPreview(text,GitDiffKind.PATCH,truncated,checksNewContent)
        }
    }

    /** Lock the index, verify the reviewed paths and parent, and advance HEAD only on a fast-forward. */
    fun commit(reviewed: GitSummary, name: String, email: String, message: String): String = read { git ->
        require(name.isNotBlank() && '@' in email && message.isNotBlank())
        val repo = git.repository
        check(repo.repositoryState == RepositoryState.SAFE && reviewed.conflicts.isEmpty()) { "Resolve Git conflicts first" }
        require(reviewed.staged.isNotEmpty())
        reviewed.staged.forEach { validate(it) }
        val index = repo.lockDirCache()
        try {
            val current = summary()
            check(current.head == reviewed.head && current.branch == reviewed.branch && current.staged == reviewed.staged && current.indexHash == reviewed.indexHash) {
                "The index or branch changed. Review again."
            }
            for (path in reviewed.staged) {
                val entry = index.getEntry(path) ?: continue // deletions contain no new bytes
                val lower = path.lowercase()
                require(listOf(".p12",".jks",".keystore",".pfx",".base64.txt","key.properties","keystore.properties").none(lower::endsWith)) {
                    "Remove the signing material from staging before committing $path"
                }
                val blob = repo.open(entry.objectId)
                if (blob.size <= 1024 * 1024) {
                    val bytes = blob.getBytes(1024 * 1024)
                    if (0.toByte() !in bytes) {
                        require(!AiSecretRedactor.redact(bytes.decodeToString()).wasRedacted) {
                            "Potential credential detected in staged file $path. Remove it before committing."
                        }
                    }
                }
            }
            val parent = repo.resolve(Constants.HEAD)
            val identity = PersonIdent(name.trim(), email.trim())
            val id = repo.newObjectInserter().use { writer ->
                val commit = CommitBuilder()
                commit.setTreeId(index.writeTree(writer))
                if (parent != null) commit.setParentId(parent)
                commit.setAuthor(identity)
                commit.setCommitter(identity)
                commit.setMessage(message.trim())
                writer.insert(commit).also { writer.flush() }
            }
            val update = repo.updateRef(Constants.HEAD)
            update.setExpectedOldObjectId(parent ?: ObjectId.zeroId())
            update.setNewObjectId(id)
            update.setRefLogIdent(identity)
            update.setRefLogMessage("commit: " + message.lineSequence().first().take(100), false)
            check(update.update() in setOf(RefUpdate.Result.NEW, RefUpdate.Result.FAST_FORWARD)) { "Branch moved. Review again." }
            id.name
        } finally { index.unlock() }
    }
}
