package com.astracode.app

import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.UUID

/** The adapter executes fixed native Git argv and environment settings, never caller-supplied shell source. */
internal data class GitProResult(val exit:Int?,val stdout:String,val stderr:String,val truncated:Boolean=false)
internal data class GitProSnapshot(val head:String,val status:String,val staged:String,val unstaged:String)
internal data class GitProRebaseRow(val id:String,val summary:String,val operation:String="pick")
internal data class GitProRebasePlan(val base:String,val head:String,val rows:List<GitProRebaseRow>)
internal data class GitProStash(val id:String,val ref:String,val message:String)
internal data class GitProReflog(val id:String,val selector:String,val message:String)
internal data class GitProWorktree(val path:String,val head:String,val branch:String,val managed:Boolean)
internal data class GitProHunk(val header:String,val lines:List<String>)
internal data class GitProPatch(val path:String,val raw:String,val prefix:String,val hunks:List<GitProHunk>,val snapshot:GitProSnapshot)
internal data class GitProBundle(val file:File,val digest:String,val refs:List<Pair<String,String>>)

internal data class GitProBranch(val name:String,val id:String)
internal data class GitProBranches(val head:String,val current:String?,val rows:List<GitProBranch>,val limited:Boolean)
internal data class GitProTag(val name:String,val objectId:String,val commitId:String?,val annotated:Boolean,val summary:String)
internal data class GitProTags(val head:String,val current:String?,val rows:List<GitProTag>,val limited:Boolean)
internal data class GitProPathChange(val status:String,val path:String)
internal data class GitProComparison(val left:String,val right:String,val leftOnly:Long,val rightOnly:Long,
    val changes:List<GitProPathChange>,val limited:Boolean)
internal data class GitProCommitChoice(val id:String,val summary:String,val parents:List<String>)
internal enum class GitProTransferKind(val command:String,val marker:String,val label:String){
    CHERRY_PICK("cherry-pick","CHERRY_PICK_HEAD","Cherry-pick"),REVERT("revert","REVERT_HEAD","Revert")
}
internal data class GitProTransferPreview(val head:String,val branch:String,val commit:GitProCommitChoice,
    val changes:List<GitProPathChange>,val patch:String,val digest:String)
internal data class GitProTransferReceipt(val kind:GitProTransferKind,val id:String,val baseHead:String,val branch:String,val markerDigest:String)
internal data class GitProTransferState(val kind:GitProTransferKind?,val id:String?,val owned:Boolean,
    val conflictPaths:List<String>,val detail:String)
internal data class GitProTransferOutcome(val message:String,val paused:GitProTransferReceipt?)
internal fun gitProLocalRefName(name:String):String=name.also{
    require(it.length in 1..120&&it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._/-]*"))&&
        ".." !in it&&!it.endsWith(".")&&it.split('/').all{part->part.isNotEmpty()&&!part.startsWith('.')&&!part.endsWith(".lock")}&&
        it !in setOf("HEAD","FETCH_HEAD","ORIG_HEAD","MERGE_HEAD","CHERRY_PICK_HEAD","REVERT_HEAD","AUTO_MERGE")){"Choose a supported local branch/tag name"}
}
internal fun validateGitProTransferReceipt(receipt:GitProTransferReceipt){
    gitProId(receipt.id);gitProId(receipt.baseHead);gitProLocalRefName(receipt.branch)
    require(receipt.markerDigest.matches(Regex("[a-f0-9]{64}")))
}

internal fun gitProId(id:String):String=id.also { require(it.matches(Regex("[0-9a-f]{40}"))||it.matches(Regex("[0-9a-f]{64}"))){"Expected an exact commit/object ID"} }
internal fun gitProName(name:String):String=name.also{require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,39}"))){"Use a short alphanumeric name"}}
internal fun gitProPath(root:File,path:String):String{
    require(path.length in 1..240&&path.matches(Regex("[A-Za-z0-9_.+ /-]+"))&&
        path.split('/').all{it.isNotBlank()&&it!="."&&it!=".."&&it!=".git"&&!it.startsWith(".astracode-")}&&!path.startsWith("-"))
    val segments=path.lowercase().split('/')
    require(segments.none{it.startsWith(".env")||it in setOf("id_rsa","id_ed25519","key.properties","keystore.properties")||listOf(".jks",".keystore",".p12",".pfx",".pem",".key",".base64.txt").any(it::endsWith)}){"Recognized credential paths are not supported in Git Pro source review/staging"}
    val base=root.canonicalFile;val file=File(base,path)
    require(file.canonicalFile==file.absoluteFile&&file.path.startsWith(base.path+File.separator)&&!file.isDirectory){"Choose a private regular source path"}
    return path
}
internal fun gitProDigest(text:String):String=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
private fun gitProFileDigest(file:File,max:Long):String{
    require(file.isFile&&file.length() in 1..max&&file.canonicalFile==file.absoluteFile)
    val digest=MessageDigest.getInstance("SHA-256")
    Files.newInputStream(file.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use{input->
        val bytes=ByteArray(65536);var total=0L
        while(true){if(Thread.currentThread().isInterrupted)throw InterruptedException("Digest cancelled");val count=input.read(bytes);if(count<0)break;total+=count;require(total<=max);digest.update(bytes,0,count)}
    }
    return digest.digest().joinToString(""){"%02x".format(it)}
}

internal fun parseGitProPatch(path:String,raw:String,snapshot:GitProSnapshot):GitProPatch{
    require(raw.length in 1..200000&&!raw.contains("\nBinary files ")&&!raw.contains("\nGIT binary patch")&&
        !raw.contains("\nnew file mode ")&&!raw.contains("\ndeleted file mode ")&&!raw.contains("\nold mode ")&&
        !raw.contains("\nnew mode ")&&!raw.contains("\nrename from ")&&raw.startsWith("diff --git ")){"Select a bounded tracked modified text file"}
    val lines=raw.removeSuffix("\n").split('\n')
    val first=lines.indexOfFirst{it.startsWith("@@ ")}
    require(first>=4&&lines.take(first).count{it.startsWith("diff --git ")}==1)
    require(lines.take(first).any{it.startsWith("--- ")}&&lines.take(first).any{it.startsWith("+++ ")})
    val hunks=mutableListOf<GitProHunk>()
    var index=first
    while(index<lines.size){
        val header=lines[index++]
        require(Regex("""^@@ -\d+(?:,\d+)? \+\d+(?:,\d+)? @@.*$""").matches(header))
        val content=mutableListOf<String>()
        while(index<lines.size&&!lines[index].startsWith("@@ ")){
            val line=lines[index++]
            require(line.startsWith(" ")||line.startsWith("+")||line.startsWith("-")||line=="\\ No newline at end of file")
            content+=line
        }
        require(content.isNotEmpty()&&content.size<=1500)
        hunks+=GitProHunk(header,content.toList())
        require(hunks.size<=100)
    }
    return GitProPatch(path,raw,lines.take(first).joinToString("\n")+"\n",hunks,snapshot)
}
/** Select changed lines in one hunk. Unselected additions vanish, unselected deletions remain context. */
internal fun gitProSelectedPatch(patch:GitProPatch,hunkIndex:Int,selected:Set<Int>):String{
    val hunk=patch.hunks[hunkIndex]
    require(selected.isNotEmpty()&&selected.all{it in hunk.lines.indices&&(hunk.lines[it].startsWith("+")||hunk.lines[it].startsWith("-"))})
    val changes=hunk.lines.indices.filter{hunk.lines[it].startsWith("+")||hunk.lines[it].startsWith("-")}.toSet()
    val content=if(selected==changes)hunk.lines else {
        // A missing final newline has paired context semantics that are unsafe to infer after partial staging.
        require(hunk.lines.none{it=="\\ No newline at end of file"}){"Stage this entire no-final-newline block"}
        hunk.lines.mapIndexedNotNull{index,line->when{
            !line.startsWith("+")&&!line.startsWith("-")->line
            index in selected->line
            line.startsWith("-")->" "+line.drop(1)
            else->null
        }}
    }
    require(content.any{it.startsWith("+")||it.startsWith("-")})
    val oldCount=content.count{it.startsWith(" ")||it.startsWith("-")}
    val newCount=content.count{it.startsWith(" ")||it.startsWith("+")}
    val starts=Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@.*$""").matchEntire(hunk.header)?:error("Invalid patch header")
    val oldStart=starts.groupValues[1].toInt()
    // Using the exact original old-file start prevents shifted preceding unselected hunks from changing context.
    val targetStart=if(oldCount==0)oldStart+1 else if(newCount==0)maxOf(0,oldStart-1) else oldStart
    val header="@@ -"+oldStart+","+oldCount+" +"+(if(oldCount==0||newCount==0)targetStart else oldStart)+","+newCount+" @@"
    return patch.prefix+header+"\n"+content.joinToString("\n")+"\n"
}

/** File-backed private Git Pro operates only on the selected primary .git.
 * A real .git directory is not sufficient: commondir, alternates, config
 * includes and symlinked refs/objects can redirect native Git outside it. */
private fun gitMetadataText(file:File,maximum:Int):String{
    require(file.canonicalFile==file.absoluteFile&&Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS)&&
        file.length() in 0L..maximum.toLong()){"Unsupported or redirected Git metadata file."}
    val data=Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096)
        while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Git metadata validation cancelled")
            val n=input.read(buffer);if(n<0)break
            require(out.size()+n<=maximum){"Git metadata exceeds review bounds."}
            out.write(buffer,0,n)
        }
        out.toByteArray()
    }
    return data.decodeToString(throwOnInvalidSequence=true)
}
private fun gitExistingPath(file:File)=Files.exists(file.toPath(),LinkOption.NOFOLLOW_LINKS)
private fun gitResolvedMetadataPath(parent:File,value:String):File{
    require(value.isNotBlank()&&value.length<=4096&&value.none(Char::isISOControl)){"Invalid Git metadata path."}
    val path=File(value).let{if(it.isAbsolute)it else File(parent,value)}.toPath().normalize().toFile().absoluteFile
    require(path.canonicalFile==path){"Linked Git metadata path is not supported."}
    return path
}
private fun validateGitConfigScope(file:File){
    if(!gitExistingPath(file))return
    for(raw in gitMetadataText(file,256*1024).lineSequence()){
        val line=raw.trimStart().removePrefix("\uFEFF").trimStart()
        if(line.startsWith("[")){
            val section=line.drop(1).trimStart().takeWhile{it.isLetterOrDigit()||it=='-'}.lowercase(Locale.ROOT)
            require(section!="include"&&section!="includeif"){"Redirected Git config includes are not supported in this private station."}
        }else{
            val key=line.takeWhile{it.isLetterOrDigit()||it=='-'||it=='.'}.lowercase(Locale.ROOT)
            require(key !in setOf("worktree","core.worktree","alternaterefscommand","core.alternaterefscommand")){"Redirected or executable Git config is not supported."}
        }
    }
}
private fun validateGitProMetadataScope(base:File,metadata:File,worktreesDirectory:File){
    require(base.canonicalFile==base.absoluteFile&&metadata.canonicalFile==metadata.absoluteFile&&
        Files.isDirectory(metadata.toPath(),LinkOption.NOFOLLOW_LINKS)&&worktreesDirectory.canonicalFile==worktreesDirectory.absoluteFile)
    for(name in listOf("commondir","gitdir","objects/info/alternates","objects/info/http-alternates")){
        require(!gitExistingPath(File(metadata,name))){"Redirected Git metadata ($name) is not supported."}
    }
    // Native commands also read refs, reflogs, objects and operation state.
    // The walk follows no links and rejects special entries rather than asking
    // Git to interpret them. Keep mobile review bounded and cancellable.
    var count=0
    fun verifyEntry(attrs:BasicFileAttributes){
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Git metadata validation cancelled")
        require(++count<=50_000){"Git metadata exceeds this private station's verification budget."}
        require(!attrs.isSymbolicLink&&(attrs.isRegularFile||attrs.isDirectory)){"Linked or special Git metadata is not supported."}
    }
    Files.walkFileTree(metadata.toPath(),emptySet<java.nio.file.FileVisitOption>(),40,object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult{
            verifyEntry(attrs);return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
            verifyEntry(attrs)
            require(attrs.isRegularFile){"Git metadata depth exceeds verification budget."}
            if(file.fileName.toString()=="config.worktree")validateGitConfigScope(file.toFile())
            return FileVisitResult.CONTINUE
        }
        override fun visitFileFailed(file:Path,exc:java.io.IOException):FileVisitResult{
            throw java.io.IOException("Could not verify Git metadata boundary.",exc)
        }
    })
    validateGitConfigScope(File(metadata,"config"))
    // A worktree created by this station has a nested administrative directory
    // referencing the primary metadata and the exact managed worktree's .git
    // backlink. Other redirected/unmanaged worktree metadata is not verified here.
    val linked=File(metadata,"worktrees")
    if(gitExistingPath(linked)){
        require(linked.isDirectory)
        Files.newDirectoryStream(linked.toPath()).use{rows->
            var linkedCount=0
            for(row in rows){
                if(Thread.currentThread().isInterrupted)throw InterruptedException("Git metadata validation cancelled")
                require(++linkedCount<=80){"Too many worktrees for verified private Git operations."}
                val admin=row.toFile()
                require(admin.isDirectory&&admin.canonicalFile==admin.absoluteFile)
                val common=gitResolvedMetadataPath(admin,gitMetadataText(File(admin,"commondir"),4096).trimEnd('\r','\n'))
                require(common==metadata){"Linked worktree common metadata is outside the primary repository."}
                val backlink=gitResolvedMetadataPath(admin,gitMetadataText(File(admin,"gitdir"),4096).trimEnd('\r','\n'))
                val checkout=backlink.parentFile
                require(backlink.name==".git"&&checkout!=null&&checkout.parentFile==worktreesDirectory){"Only the station's managed worktree metadata is supported."}
                // A missing checkout can be listed as stale, but cannot be removed
                // by this station's ordinary clean-worktree removal action.
                if(gitExistingPath(backlink)){
                    val marker=gitMetadataText(backlink,4096).trimEnd('\r','\n')
                    require(marker.startsWith("gitdir: ")&&gitResolvedMetadataPath(checkout,marker.removePrefix("gitdir: "))==admin){"Managed worktree backlink is not verified."}
                }else require(!gitExistingPath(checkout)){"Managed checkout is missing its verified Git backlink."}
            }
        }
    }
}

internal class GitProClient(private val root:File,private val scratch:File,private val worktreesDirectory:File,
                            private val executor:(List<String>,Map<String,String>)->GitProResult){
    private val base=root.canonicalFile
    private val metadata=File(base,".git")
    init{
        require(base==root.absoluteFile&&metadata.isDirectory&&metadata.canonicalFile==metadata.absoluteFile){"Open a private initialized Git repository"}
        require(scratch.isDirectory&&scratch.canonicalFile==scratch.absoluteFile)
        require(worktreesDirectory.isDirectory&&worktreesDirectory.canonicalFile==worktreesDirectory.absoluteFile)
        validateGitProMetadataScope(base,metadata,worktreesDirectory)
    }
    private val settings=listOf("-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","-c","gc.auto=0",
        "-c","maintenance.auto=false","-c","rebase.updateRefs=false","-c","rebase.autoStash=false","-c","rebase.autoSquash=false",
        "-c","submodule.recurse=false","-c","fetch.recurseSubmodules=false",
        "-c","commit.gpgSign=false","-c","tag.gpgSign=false","-c","log.showSignature=false","-c","merge.verifySignatures=false")
    private val fixedEnvironment=mapOf(
        "GIT_TERMINAL_PROMPT" to "0","GIT_CONFIG_GLOBAL" to "/dev/null","GIT_CONFIG_NOSYSTEM" to "1","GIT_PAGER" to "cat",
        "GIT_ALLOW_PROTOCOL" to "file","GIT_LFS_SKIP_SMUDGE" to "1","GIT_NO_REPLACE_OBJECTS" to "1","GIT_EDITOR" to "true",
        "GIT_OPTIONAL_LOCKS" to "0","GIT_CONFIG_COUNT" to "0","GIT_ALTERNATE_OBJECT_DIRECTORIES" to "","LC_ALL" to "C"
    )
    private fun run(args:List<String>,extra:Map<String,String> = emptyMap(),acceptFailure:Boolean=false):GitProResult{
        require(args.isNotEmpty()&&args.size<=140&&args.all{it.length<=8192&&'\u0000' !in it})
        validateGitProMetadataScope(base,metadata,worktreesDirectory)
        val prefix=listOf("-C",base.path)+settings
        val actual=executor(prefix+listOf("rev-parse","--show-toplevel"),fixedEnvironment)
        require(actual.exit==0&&!actual.truncated&&actual.stdout.trim()==base.path){"Git working tree moved or is not this workspace"}
        val metadataActual=executor(prefix+listOf("rev-parse","--absolute-git-dir","--git-common-dir","--git-path","index","--git-path","objects","--git-path","refs"),fixedEnvironment)
        require(metadataActual.exit==0&&!metadataActual.truncated){"Could not verify native Git metadata scope."}
        val resolved=metadataActual.stdout.trimEnd('\r','\n').split('\n').map{gitResolvedMetadataPath(base,it.removeSuffix("\r"))}
        require(resolved==listOf(metadata,metadata,File(metadata,"index"),File(metadata,"objects"),File(metadata,"refs"))){"Native Git metadata, index, objects or refs are outside the selected repository."}
        val executableConfig=executor(prefix+listOf("config","--get-regexp",
            "^(filter\\..*\\.(clean|smudge|process)|merge\\..*\\.driver|diff\\..*\\.(command|textconv)|diff\\.external)$"),fixedEnvironment)
        require(executableConfig.exit==1&&!executableConfig.truncated){"Configured executable Git filters, merge drivers or diff helpers are not supported in this offline station"}
        validateGitProMetadataScope(base,metadata,worktreesDirectory)
        val result=executor(prefix+args,fixedEnvironment+extra)
        require(!result.truncated){"Git output exceeded its safety limit; narrow the selection"}
        if(!acceptFailure&&result.exit!=0)error("Git failed ("+(result.exit?.toString()?:"timeout")+") · "+safeTerminalDisplay(result.stderr).take(1200))
        return result
    }
    private fun get(vararg args:String)=run(args.toList()).stdout
    private fun head()=gitProId(get("rev-parse","--verify","HEAD").trim())
    private fun rawStatus()=get("status","--porcelain=v1","-z","--untracked-files=normal")
    private fun ensureClean(){require(rawStatus().isEmpty()){"Save/commit all changes or create a stash before this operation"}}
    private fun existsMetadata(name:String)=Files.exists(File(metadata,name).toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS)
    private fun repoBusy()=listOf("rebase-merge","rebase-apply","MERGE_HEAD","CHERRY_PICK_HEAD","REVERT_HEAD","sequencer","index.lock","BISECT_LOG","BISECT_START")
        .any(::existsMetadata)
    private fun ensureIdle(){require(!repoBusy()){"Complete or abort the existing Git operation first"}}

    private fun currentBranch():String?{
        val result=run(listOf("symbolic-ref","--quiet","HEAD"),acceptFailure=true)
        if(result.exit==1)return null
        require(result.exit==0&&result.stdout.trim().startsWith("refs/heads/")){"Could not verify the local branch"}
        return gitProLocalRefName(result.stdout.trim().removePrefix("refs/heads/"))
    }
    private fun assertContext(expectedHead:String,expectedBranch:String?){
        require(head()==gitProId(expectedHead)&&currentBranch()==expectedBranch){"Local HEAD or branch changed. Review again."}
    }
    private fun verifyLocalRef(kind:String,name:String,id:String){
        require(kind in setOf("heads","tags"))
        val ref="refs/"+kind+"/"+gitProLocalRefName(name)
        require(gitProId(get("rev-parse","--verify",ref).trim())==gitProId(id)){"Selected local ref moved. Review again."}
    }
    private fun verifiedCommit(id:String):String{
        val exact=gitProId(id);require(get("cat-file","-t",exact).trim()=="commit"){"Choose an existing exact commit object"}
        return exact
    }
    private fun newRef(kind:String,name:String):String{
        require(kind in setOf("heads","tags"))
        val ref="refs/"+kind+"/"+gitProLocalRefName(name)
        get("check-ref-format",ref)
        val result=run(listOf("show-ref","--verify","--quiet",ref),acceptFailure=true)
        require(result.exit==1){"The local ref already exists or could not be verified. No existing ref will be replaced."}
        return ref
    }
    fun branchDesk():GitProBranches{
        val initial=head();val current=currentBranch()
        val raw=get("for-each-ref","--count=101","--sort=refname","--format=%(refname)%09%(objectname)","refs/heads")
            .lineSequence().filter{it.isNotBlank()}.toList()
        val supported=raw.take(100).mapNotNull{line->
            val fields=line.split('\t',limit=2)
            if(fields.size!=2||!fields[0].startsWith("refs/heads/"))return@mapNotNull null
            runCatching{GitProBranch(gitProLocalRefName(fields[0].removePrefix("refs/heads/")),gitProId(fields[1]))}.getOrNull()
        }
        val rows=if(current!=null&&supported.none{it.name==current})supported+GitProBranch(current,initial)else supported
        assertContext(initial,current)
        return GitProBranches(initial,current,rows,raw.size>100||supported.size<raw.take(100).size)
    }
    fun commitChoice(id:String):GitProCommitChoice{
        val exact=verifiedCommit(id)
        val raw=get("show","-s","--format=%H%x09%P%x09%s",exact).trimEnd('\n','\r')
        return parseCommitChoice(raw).also{require(it.id==exact)}
    }
    private fun parseCommitChoice(raw:String):GitProCommitChoice{
        val f=raw.split('\t',limit=3);require(f.size==3)
        val parents=f[1].split(' ').filter{it.isNotBlank()}.map(::gitProId)
        require(parents.size<=100)
        return GitProCommitChoice(gitProId(f[0]),safeTerminalDisplay(f[2]).take(160),parents)
    }
    /** Only local reachable history; user may also review an existing full object ID. */
    fun commitChoices():List<GitProCommitChoice> = get("log","--all","--max-count=40","--format=%H%x09%P%x09%s")
        .lineSequence().filter{it.isNotBlank()}.take(40).map(::parseCommitChoice).toList()

    private fun comparePaths(left:String,right:String):Pair<List<GitProPathChange>,Boolean>{
        val raw=get("diff","--name-status","--no-renames","--no-ext-diff","--no-textconv","-z",gitProId(left),gitProId(right),"--")
        val fields=raw.split('\u0000').dropLastWhile{it.isEmpty()}
        require(fields.size%2==0)
        val changes=fields.chunked(2).take(100).map{row->
            require(row[0].matches(Regex("[AMDTUXB]"))&&row[1].length in 1..1024)
            GitProPathChange(row[0],row[1])
        }
        return changes to (fields.size/2>100)
    }
    private fun comparison(left:String,right:String):GitProComparison{
        val l=verifiedCommit(left);val r=verifiedCommit(right)
        val counts=get("rev-list","--left-right","--count",l+"..."+r).trim().split(Regex("\\s+"))
        require(counts.size==2)
        val first=counts[0].toLongOrNull()?:error("Invalid divergence count")
        val second=counts[1].toLongOrNull()?:error("Invalid divergence count")
        require(first>=0&&second>=0)
        val (changes,limited)=comparePaths(l,r)
        return GitProComparison(l,r,first,second,changes,limited)
    }
    /** Direction: current HEAD to reviewed local branch. Read only. */
    fun compareBranch(desk:GitProBranches,target:GitProBranch):GitProComparison{
        require(target in desk.rows)
        assertContext(desk.head,desk.current);verifyLocalRef("heads",target.name,target.id)
        return comparison(desk.head,target.id).also{
            assertContext(desk.head,desk.current);verifyLocalRef("heads",target.name,target.id)
        }
    }
    fun createBranch(desk:GitProBranches,name:String,commit:GitProCommitChoice):String{
        ensureIdle();ensureClean();assertContext(desk.head,desk.current)
        require(commitChoice(commit.id)==commit){"Commit review no longer matches"}
        newRef("heads",name)
        assertContext(desk.head,desk.current)
        get("branch","--no-track",gitProLocalRefName(name),commit.id)
        verifyLocalRef("heads",name,commit.id);assertContext(desk.head,desk.current)
        return "Created local branch "+name+" at "+commit.id.take(12)+". Current checkout unchanged."
    }
    fun switchBranch(desk:GitProBranches,target:GitProBranch):String{
        ensureIdle();ensureClean();require(target in desk.rows&&target.name!=desk.current)
        assertContext(desk.head,desk.current);verifyLocalRef("heads",target.name,target.id)
        get("switch","--no-guess","--no-recurse-submodules","--",gitProLocalRefName(target.name))
        require(currentBranch()==target.name&&head()==target.id){"Git checkout no longer matches the reviewed branch. Refresh immediately."}
        return "Switched to local branch "+target.name+" at "+target.id.take(12)+"."
    }
    fun fastForwardBranch(desk:GitProBranches,target:GitProBranch,reviewed:GitProComparison):String{
        ensureIdle();ensureClean()
        val current=requireNotNull(desk.current){"Choose a local branch before merging"}
        require(target.name!=current&&reviewed.leftOnly==0L&&reviewed.rightOnly>0){"Only a reviewed descendant can be fast-forwarded"}
        require(compareBranch(desk,target)==reviewed){"Branch comparison changed. Review again."}
        run(listOf("merge-base","--is-ancestor",desk.head,target.id))
        assertContext(desk.head,current);verifyLocalRef("heads",target.name,target.id)
        // Exact reviewed object, no implicit branch tracking, signing prompt, conflict merge or force reset.
        get("merge","--ff-only","--no-edit","--no-verify-signatures",target.id)
        require(currentBranch()==current&&head()==target.id){"Git result does not match the reviewed fast-forward. Refresh immediately."}
        return "Fast-forwarded "+current+" to "+target.id.take(12)+". No merge commit or remote operation."
    }
    fun tagDesk():GitProTags{
        val initial=head();val current=currentBranch()
        val raw=get("for-each-ref","--count=101","--sort=refname",
            "--format=%(refname)%09%(objectname)%09%(objecttype)%09%(*objecttype)%09%(*objectname)%09%(subject)","refs/tags")
            .lineSequence().filter{it.isNotBlank()}.toList()
        val supported=raw.take(100).mapNotNull{line->
            val f=line.split('\t',limit=6)
            if(f.size!=6||!f[0].startsWith("refs/tags/"))return@mapNotNull null
            runCatching{
                val id=gitProId(f[1])
                val commit=when{f[2]=="commit"->id;f[2]=="tag"&&f[3]=="commit"->gitProId(f[4]);else->null}
                GitProTag(gitProLocalRefName(f[0].removePrefix("refs/tags/")),id,commit,f[2]=="tag",safeTerminalDisplay(f[5]).take(180))
            }.getOrNull()
        }
        assertContext(initial,current)
        return GitProTags(initial,current,supported,raw.size>100||supported.size<raw.take(100).size)
    }
    private fun verifyTag(tag:GitProTag):String{
        verifyLocalRef("tags",tag.name,tag.objectId)
        val commit=requireNotNull(tag.commitId){"Only tags that point to a commit can be compared"}
        require(gitProId(get("rev-parse","--verify","refs/tags/"+tag.name+"^{commit}").trim())==commit){"Tag target changed. Review again."}
        return commit
    }
    /** Direction: reviewed tag commit to current HEAD. */
    fun compareTag(desk:GitProTags,tag:GitProTag):GitProComparison{
        require(tag in desk.rows);assertContext(desk.head,desk.current)
        val id=verifyTag(tag)
        return comparison(id,desk.head).also{assertContext(desk.head,desk.current);verifyTag(tag)}
    }
    fun createTag(desk:GitProTags,name:String,commit:GitProCommitChoice,message:String?):String{
        ensureIdle();ensureClean();assertContext(desk.head,desk.current)
        require(commitChoice(commit.id)==commit){"Commit review no longer matches"}
        val ref=newRef("tags",name)
        val annotated=message?.trim()
        if(annotated!=null)require(annotated.length in 1..500&&annotated.none{it.isISOControl()&&it!='\n'&&it!='\t'}&&
            !terminalRetentionSensitive("",annotated)){"Choose a non-secret annotation of up to 500 characters"}
        assertContext(desk.head,desk.current)
        val args=listOf("tag","--no-sign")+(if(annotated==null)emptyList()else listOf("-a","-m",annotated))+listOf(gitProLocalRefName(name),commit.id)
        run(args)
        val actual=gitProId(get("rev-parse","--verify",ref).trim())
        require(get("rev-parse","--verify",ref+"^{commit}").trim()==commit.id)
        require(if(annotated==null)actual==commit.id else get("cat-file","-t",actual).trim()=="tag")
        assertContext(desk.head,desk.current)
        return "Created "+(if(annotated==null)"lightweight"else"annotated")+" unsigned local tag "+name+" at "+commit.id.take(12)+"."
    }

    fun previewTransfer(id:String):GitProTransferPreview{
        ensureIdle();ensureClean()
        val baseHead=head();val branch=requireNotNull(currentBranch()){"Switch to an existing local branch first"}
        val commit=commitChoice(id)
        require(commit.parents.size==1){"Select an ordinary non-root, non-merge commit"}
        val parent=commit.parents.single()
        val (changes,limited)=comparePaths(parent,commit.id)
        require(!limited&&changes.isNotEmpty()){"Use the terminal for a larger or empty commit"}
        // Refuse recognized signing paths, ambiguous path names or links to unrelated files.
        changes.forEach{gitProPath(base,it.path)}
        val raw=get("diff","--no-ext-diff","--no-textconv","--no-color","--no-renames","--unified=3",parent,commit.id,"--")
        require(raw.length<=32000&&!terminalRetentionSensitive("",raw)){"Commit diff exceeds the review limit or may contain credentials. Use your normal editor and Git workflow."}
        assertContext(baseHead,branch);ensureClean()
        return GitProTransferPreview(baseHead,branch,commit,changes,safeTerminalDisplay(raw),gitProDigest(raw))
    }
    private data class MarkerProof(val id:String,val digest:String)
    private fun markerProof(kind:GitProTransferKind):MarkerProof{
        val file=File(metadata,kind.marker)
        require(file.canonicalFile==file.absoluteFile)
        val path=file.toPath()
        val before=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes::class.java,java.nio.file.LinkOption.NOFOLLOW_LINKS)
        val key=requireNotNull(before.fileKey()){"Cannot verify the exact native operation marker identity on this filesystem"}
        require(before.isRegularFile&&before.size() in 40..66)
        val raw=Files.newInputStream(path,java.nio.file.LinkOption.NOFOLLOW_LINKS).use{input->
            val bytes=ByteArray(128);val count=input.read(bytes)
            require(count>0&&input.read()==-1)
            String(bytes,0,count,Charsets.US_ASCII)
        }
        val after=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes::class.java,java.nio.file.LinkOption.NOFOLLOW_LINKS)
        require(after.isRegularFile&&after.fileKey()==key&&before.size()==after.size()&&
            before.creationTime()==after.creationTime()&&before.lastModifiedTime()==after.lastModifiedTime()){"Native operation marker changed"}
        val id=gitProId(raw.trim())
        return MarkerProof(id,gitProDigest(key.toString()+"\n"+before.creationTime()+"\n"+before.lastModifiedTime()+"\n"+before.size()+"\n"+id))
    }
    private fun singleTransferMarker(kind:GitProTransferKind):Boolean =
        existsMetadata(kind.marker)&&GitProTransferKind.entries.none{it!=kind&&existsMetadata(it.marker)}&&
            listOf("rebase-merge","rebase-apply","MERGE_HEAD","sequencer","BISECT_LOG","BISECT_START","index.lock").none(::existsMetadata)
    private fun transferReceipt(kind:GitProTransferKind,id:String,baseHead:String,branch:String):GitProTransferReceipt{
        require(singleTransferMarker(kind)){"An unrelated or ambiguous Git operation is active"}
        assertContext(baseHead,branch)
        val marker=markerProof(kind);require(marker.id==id){"Native operation marker does not match the reviewed commit"}
        return GitProTransferReceipt(kind,id,baseHead,branch,marker.digest)
    }
    /** Ownership survives screen/app restart only if the verified native marker identity is exact.
     * A manually initiated or changed operation is visible but never automatically continued or aborted. */
    fun transferState(receipt:GitProTransferReceipt?):GitProTransferState?{
        val kinds=GitProTransferKind.entries.filter{existsMetadata(it.marker)}
        if(kinds.isEmpty())return null
        if(kinds.size!=1)return GitProTransferState(null,null,false,emptyList(),"Multiple native operation markers. Use your existing Git workflow; no app action is allowed.")
        val kind=kinds.single()
        val proof=runCatching{markerProof(kind)}.getOrNull()
        val owned=receipt!=null&&proof!=null&&runCatching{
            validateGitProTransferReceipt(receipt)
            kind==receipt.kind&&transferReceipt(receipt.kind,receipt.id,receipt.baseHead,receipt.branch)==receipt
        }.getOrDefault(false)
        val conflicts=get("diff","--name-only","--diff-filter=U","--no-ext-diff","-z","--")
            .split('\u0000').filter{it.isNotEmpty()}.distinct().take(100).map{safeTerminalDisplay(it).take(240)}
        return GitProTransferState(kind,proof?.id,owned,conflicts,
            if(owned)"Reviewed "+kind.label.lowercase()+" paused. Resolve and stage conflicts using the normal conflict editor or Git tools, then continue or abort."
            else "An active native operation was not verified as this app's own reviewed operation. Continue or abort it only through the original Git workflow.")
    }
    private fun completedTransfer(kind:GitProTransferKind,baseHead:String,branch:String):String{
        require(GitProTransferKind.entries.none{existsMetadata(it.marker)}&&currentBranch()==branch){"Git operation state changed; refresh immediately"}
        val newHead=head();require(newHead!=baseHead&&commitChoice(newHead).parents==listOf(baseHead)){"No verified new commit from the reviewed operation"}
        return kind.label+" created local unsigned commit "+newHead.take(12)+". No existing commit was rewritten or sent remotely."
    }
    fun beginTransfer(kind:GitProTransferKind,review:GitProTransferPreview):GitProTransferOutcome{
        require(previewTransfer(review.commit.id)==review){"Commit/branch changed. Review again."}
        require(kind!=GitProTransferKind.CHERRY_PICK||review.commit.id!=review.head){"Current HEAD is already applied; revert it instead if appropriate"}
        assertContext(review.head,review.branch);ensureIdle();ensureClean()
        val result=run(listOf(kind.command,"--no-edit","--no-gpg-sign",review.commit.id),acceptFailure=true)
        if(existsMetadata(kind.marker)){
            val output=result.stdout+"\n"+result.stderr
            val conflicts=get("diff","--name-only","--diff-filter=U","--no-ext-diff","-z","--")
            require(result.exit==1&&"already in progress" !in output.lowercase()&&(conflicts.isNotBlank()||"is now empty" in output.lowercase()||"nothing to commit" in output.lowercase())){
                "The operation marker was not proven to be this reviewed command\u0027s conflict/empty result. Use the original Git workflow."
            }
            val owned=transferReceipt(kind,review.commit.id,review.head,review.branch)
            return GitProTransferOutcome(kind.label+" paused; Git reported an unfinished operation. No automatic resolution was attempted.\n"+
                safeTerminalDisplay(result.stdout+"\n"+result.stderr).takeLast(1400),owned)
        }
        require(result.exit==0){"Git did not complete "+kind.label.lowercase()+". Refresh status.\n"+safeTerminalDisplay(result.stderr).takeLast(1200)}
        return GitProTransferOutcome(completedTransfer(kind,review.head,review.branch),null)
    }
    fun finishTransfer(review:GitProTransferReceipt,abort:Boolean):GitProTransferOutcome{
        validateGitProTransferReceipt(review)
        require(transferReceipt(review.kind,review.id,review.baseHead,review.branch)==review){"The verified operation marker changed. Use the original Git workflow; nothing was continued or aborted."}
        val result=run(listOf(review.kind.command,if(abort)"--abort" else "--continue"),acceptFailure=true)
        if(existsMetadata(review.kind.marker)){
            val owned=transferReceipt(review.kind,review.id,review.baseHead,review.branch)
            require(owned==review){"Native operation marker was replaced. The app will not claim or abort it."}
            return GitProTransferOutcome("Native operation still paused. Review Git diagnostics.\n"+safeTerminalDisplay(result.stdout+"\n"+result.stderr).takeLast(1400),owned)
        }
        require(result.exit==0){"Git did not complete the reviewed action. Refresh status.\n"+safeTerminalDisplay(result.stderr).takeLast(1200)}
        if(abort){
            assertContext(review.baseHead,review.branch)
            require(GitProTransferKind.entries.none{existsMetadata(it.marker)})
            return GitProTransferOutcome("Git confirmed the owned "+review.kind.label.lowercase()+" was aborted. Review any remaining local files.",null)
        }
        return GitProTransferOutcome(completedTransfer(review.kind,review.baseHead,review.branch),null)
    }

    fun version()=get("--version").trim().take(100)
    fun snapshot():GitProSnapshot=GitProSnapshot(head(),rawStatus(),
        gitProDigest(get("diff","--cached","--no-ext-diff","--no-textconv","--binary")),
        gitProDigest(get("diff","--no-ext-diff","--no-textconv","--binary")))
    fun modifiedFiles():List<String>{
        val raw=get("diff","--name-only","--diff-filter=M","-z","--no-ext-diff")
        return raw.split('\u0000').filter{it.isNotEmpty()}.take(100).filter{runCatching{gitProPath(base,it)}.isSuccess}
    }
    fun patch(path:String):GitProPatch {
        ensureIdle();gitProPath(base,path)
        require(path in modifiedFiles()){"Select a tracked modified source file"}
        val file=File(base,path);require(file.isFile&&file.length()<=262144){"Choose a small text file"}
        val reviewed=snapshot()
        val raw=get("diff","--no-ext-diff","--no-textconv","--no-color","--unified=3","--",path)
        require(reviewed==snapshot()){"Project changed while reading the diff"}
        require(!terminalRetentionSensitive("",raw)){"Potential sensitive content; use the normal editor and review"}
        return parseGitProPatch(path,raw,reviewed)
    }
    fun stage(patch:GitProPatch,hunk:Int,selected:Set<Int>):String {
        require(patch.snapshot==snapshot()&&patch.raw==this.patch(patch.path).raw){"Git state changed. Review again."}
        val text=gitProSelectedPatch(patch,hunk,selected)
        val target=Files.createTempFile(scratch.toPath(),"stage-",".patch").toFile()
        try{
            target.writeText(text,Charsets.UTF_8)
            run(listOf("apply","--cached","--check","--recount",target.path))
            require(patch.snapshot==snapshot()){"Git state changed. Review again."}
            run(listOf("apply","--cached","--recount",target.path))
            return "Selected changes staged. Working files unchanged."
        }finally{target.delete()}
    }
    fun history(maximum:Int=20):List<GitProRebaseRow>{
        require(maximum in 2..50)
        return get("log","--first-parent","--max-count="+maximum,"--format=%H%x09%s", "HEAD").lineSequence().filter{it.isNotBlank()}.map{
            val fields=it.split('\t',limit=2)
            GitProRebaseRow(gitProId(fields[0]),safeTerminalDisplay(fields.getOrElse(1){""}).take(120))
        }.toList()
    }
    fun rebasePlan(baseCommit:String):GitProRebasePlan {
        ensureIdle();ensureClean();val baseId=gitProId(baseCommit);val h=head()
        require(h!=baseId)
        run(listOf("merge-base","--is-ancestor",baseId,h))
        require(get("rev-list","--merges",baseId+".."+h).isBlank()){"Interactive rewrite supports linear commit ranges only"}
        val ids=get("rev-list","--reverse",baseId+".."+h).lines().filter{it.isNotBlank()}.map(::gitProId)
        require(ids.size in 1..25){"Select a range of up to 25 commits"}
        val rows=ids.map{id->GitProRebaseRow(id,safeTerminalDisplay(get("show","-s","--format=%s",id)).trim().take(120))}
        require(h==head());return GitProRebasePlan(baseId,h,rows)
    }
    fun rebase(plan:GitProRebasePlan):String{
        val current=rebasePlan(plan.base)
        require(plan.head==current.head&&plan.rows.map{it.id}.toSet()==current.rows.map{it.id}.toSet()&&plan.rows.size==current.rows.size&&
            plan.rows.all{it.operation in setOf("pick","squash","edit")}&&plan.rows.first().operation!="squash"){"Invalid or stale rebase sequence"}
        val file=Files.createTempFile(scratch.toPath(),"git-todo-",".txt").toFile()
        try{
            file.writeText(plan.rows.joinToString("\n"){it.operation+" "+gitProId(it.id)}+"\n")
            val command=run(listOf("rebase","-i","--no-autosquash","--no-autostash",plan.base),
                mapOf("GIT_SEQUENCE_EDITOR" to ("cp -- "+terminalShellQuote(file.path))),acceptFailure=true)
            return rebaseReceipt(command)
        }finally{file.delete()}
    }
    fun rebaseInProgress():Boolean=File(metadata,"rebase-merge").isDirectory||File(metadata,"rebase-apply").isDirectory
    fun continueRebase(abort:Boolean):String {
        require(rebaseInProgress()){"No active rebase"}
        return rebaseReceipt(run(listOf("rebase",if(abort)"--abort" else "--continue"),acceptFailure=true))
    }
    private fun rebaseReceipt(result:GitProResult):String{
        val details=safeTerminalDisplay(result.stdout+"\n"+result.stderr).takeLast(2000)
        return if(rebaseInProgress())"Rebase paused. Review/edit files or conflicts in the workspace, then Continue or Abort.\n"+details
        else if(result.exit==0)"Git confirmed rewrite/recovery completed.\n"+details
        else error("Git did not complete the operation.\n"+details)
    }
    fun stashes():List<GitProStash> = get("stash","list","--format=%H%x09%gd%x09%gs").lineSequence().filter{it.isNotBlank()}.take(50).map{
        val f=it.split('\t',limit=3);require(f.size==3)
        GitProStash(gitProId(f[0]),safeTerminalDisplay(f[1]).take(80),safeTerminalDisplay(f[2]).take(160))
    }.toList()
    fun stash(name:String,review:GitProSnapshot):String{
        ensureIdle();require(name.matches(Regex("[A-Za-z0-9 _.+-]{1,60}")))
        require(snapshot()==review&&review.status.isNotBlank()){"Git changed or there is nothing to stash"}
        require(review.status.split('\u0000').any{it.isNotBlank()&&!it.startsWith("??")}){"No tracked changes to stash"}
        get("stash","push","--message",name)
        return "Tracked changes stashed. Untracked files remain; inspect the refreshed list."
    }
    fun stashDiff(id:String):String{
        require(stashes().any{it.id==id}){"Stash is no longer listed"}
        return safeTerminalDisplay(get("stash","show","-p","--no-ext-diff",gitProId(id))).take(20000)
    }
    fun stashApply(id:String):String{
        ensureIdle();ensureClean();require(stashes().any{it.id==id}){"No selected stash"}
        val result=run(listOf("stash","apply",gitProId(id)),acceptFailure=true)
        return if(result.exit==0)"Stash applied and retained." else "Stash was not fully applied. Review possible conflicts; stash retained.\n"+safeTerminalDisplay(result.stderr).take(1000)
    }
    fun worktrees():List<GitProWorktree>{
        val records=get("worktree","list","--porcelain").trimEnd().split("\n\n").filter{it.isNotBlank()}.take(40)
        return records.mapNotNull { row ->
            val lines=row.lines();val path=lines.firstOrNull{it.startsWith("worktree ")}?.removePrefix("worktree ")?:return@mapNotNull null
            val file=File(path)
            val managed=runCatching{file.canonicalFile==file.absoluteFile&&file.parentFile?.canonicalFile==worktreesDirectory}.getOrDefault(false)
            GitProWorktree(safeTerminalDisplay(path).take(300),lines.firstOrNull{it.startsWith("HEAD ")}?.removePrefix("HEAD ").orEmpty(),
                lines.firstOrNull{it.startsWith("branch ")}?.removePrefix("branch ").orEmpty().ifBlank{"Detached"},managed)
        }
    }
    fun addWorktree(name:String,expectedHead:String):String {
        ensureIdle();require(head()==gitProId(expectedHead)){"HEAD changed"}
        val dir=File(worktreesDirectory,gitProName(name))
        require(!dir.exists()&&!Files.isSymbolicLink(dir.toPath()))
        get("worktree","add","--detach",dir.path,expectedHead)
        require(worktrees().any{it.path==dir.path&&it.managed})
        return "Separate detached worktree created at "+dir.path
    }
    fun removeWorktree(path:String,reviewedHead:String):String{
        val current=worktrees().singleOrNull{it.managed&&it.path==path}?:error("Only a managed worktree can be removed")
        require(current.head==gitProId(reviewedHead)){"Worktree HEAD changed"}
        val dir=File(path);require(dir.isDirectory&&dir.canonicalFile==dir.absoluteFile&&dir.parentFile?.canonicalFile==worktreesDirectory)
        // Native Git itself refuses a dirty worktree; never use --force.
        get("worktree","remove",dir.path)
        return "Clean worktree removed."
    }
    fun reflog():List<GitProReflog> = get("reflog","--max-count=60","--format=%H%x09%gD%x09%gs","HEAD").lineSequence().filter{it.isNotBlank()}.map{
        val f=it.split('\t',limit=3);require(f.size==3);GitProReflog(gitProId(f[0]),safeTerminalDisplay(f[1]).take(100),safeTerminalDisplay(f[2]).take(200))
    }.toList()
    fun recover(id:String,name:String):String{
        ensureIdle();require(reflog().any{it.id==id}){"Commit no longer appears in the reviewed reflog"}
        val branch="recovered-"+gitProName(name)
        get("branch","--no-track",branch,gitProId(id))
        return "Recovered commit into "+branch+". Current branch was not moved."
    }
    fun changedPaths():List<String>{
        return (get("diff","--name-only","-z")+get("diff","--cached","--name-only","-z")).split('\u0000').filter{it.isNotEmpty()}.distinct().take(100)
            .filter{runCatching{gitProPath(base,it)}.isSuccess}
    }
    fun reviewDiff(path:String,cached:Boolean):Pair<String,String>{
        gitProPath(base,path)
        val args=listOf("diff","--no-ext-diff","--no-textconv","--no-color")+(if(cached)listOf("--cached") else emptyList())+listOf("--",path)
        val patch=run(args).stdout
        require(patch.isNotBlank()){"No selected changes"}
        require(!terminalRetentionSensitive("",patch)){"Potential sensitive content; open the file in the editor"}
        return gitProDigest(head()+"\n"+path+"\n"+cached+"\n"+patch) to safeTerminalDisplay(patch).take(20000)
    }
    fun doctor():String{
        val report=run(listOf("fsck","--no-reflogs","--connectivity-only"),acceptFailure=true)
        return "Git connectivity check · "+(report.exit?.let{"exit "+it}?:"timed out")+"\n"+
            safeTerminalDisplay(report.stdout+"\n"+report.stderr).take(12000).ifBlank{"No diagnostics emitted."}
    }
    fun createBundle():File{
        val file=Files.createTempFile(scratch.toPath(),"git-export-",".bundle").toFile()
        try{
            require(file.delete())
            get("bundle","create",file.path,"--all")
            verifyBundle(file)
            return file
        }catch(e:Exception){file.delete();throw e}
    }
    fun verifyBundle(file:File):GitProBundle {
        require(file.parentFile?.canonicalFile==scratch&&file.length()<=128L*1024*1024)
        val digest=gitProFileDigest(file,128L*1024*1024)
        get("bundle","verify",file.path)
        val refs=get("bundle","list-heads",file.path).lineSequence().filter{it.isNotBlank()}.map{
            val (id,ref)=it.split(' ',limit=2)
            gitProId(id) to ref
        }.filter{(_,ref)->ref.startsWith("refs/heads/")||ref.startsWith("refs/tags/")}.take(121).toList()
        require(refs.size in 1..120&&refs.all{(_,ref)->ref.length<=180&&ref.matches(Regex("refs/(heads|tags)/[A-Za-z0-9_./-]+"))&&
            ".." !in ref&&ref.split('/').none{it.isEmpty()||it.startsWith(".")||it.endsWith(".lock")}})
        require(digest==gitProFileDigest(file,128L*1024*1024)){"Bundle changed during review"}
        return GitProBundle(file,digest,refs)
    }
    fun importBundle(review:GitProBundle):String{
        ensureIdle();val next=verifyBundle(review.file)
        require(next.digest==review.digest&&next.refs==review.refs){"Bundle changed. Review again."}
        val prefix="refs/astra-bundles/"+UUID.randomUUID().toString().replace("-","").take(16)+"/"
        val specs=review.refs.map{(_,ref)->ref+":"+prefix+ref.removePrefix("refs/")}
        get(*(listOf("fetch","--atomic","--no-tags","--no-write-fetch-head",review.file.path)+specs).toTypedArray())
        require(review.refs.all{(id,ref)->get("rev-parse","--verify",prefix+ref.removePrefix("refs/")).trim()==id})
        return "Imported branch/tag history into "+prefix+". Existing branches, tags and working files were not moved."
    }
}
