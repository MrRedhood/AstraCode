package com.astracode.app

import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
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

internal class GitProClient(private val root:File,private val scratch:File,private val worktreesDirectory:File,
                            private val executor:(List<String>,Map<String,String>)->GitProResult){
    private val base=root.canonicalFile
    private val metadata=File(base,".git")
    init{
        require(base==root.absoluteFile&&metadata.isDirectory&&metadata.canonicalFile==metadata.absoluteFile){"Open a private initialized Git repository"}
        require(scratch.isDirectory&&scratch.canonicalFile==scratch.absoluteFile)
        require(worktreesDirectory.isDirectory&&worktreesDirectory.canonicalFile==worktreesDirectory.absoluteFile)
    }
    private val settings=listOf("-c","core.hooksPath=/dev/null","-c","core.fsmonitor=false","-c","gc.auto=0",
        "-c","maintenance.auto=false","-c","rebase.updateRefs=false","-c","rebase.autoStash=false","-c","rebase.autoSquash=false",
        "-c","submodule.recurse=false","-c","fetch.recurseSubmodules=false")
    private val fixedEnvironment=mapOf(
        "GIT_TERMINAL_PROMPT" to "0","GIT_CONFIG_GLOBAL" to "/dev/null","GIT_CONFIG_NOSYSTEM" to "1","GIT_PAGER" to "cat",
        "GIT_ALLOW_PROTOCOL" to "file","GIT_LFS_SKIP_SMUDGE" to "1","GIT_NO_REPLACE_OBJECTS" to "1","GIT_EDITOR" to "true",
        "GIT_OPTIONAL_LOCKS" to "0","LC_ALL" to "C"
    )
    private fun run(args:List<String>,extra:Map<String,String> = emptyMap(),acceptFailure:Boolean=false):GitProResult{
        require(args.isNotEmpty()&&args.size<=140&&args.all{it.length<=8192&&'\u0000' !in it})
        val prefix=listOf("-C",base.path)+settings
        val actual=executor(prefix+listOf("rev-parse","--show-toplevel"),fixedEnvironment)
        require(actual.exit==0&&!actual.truncated&&actual.stdout.trim()==base.path){"Git working tree moved or is not this workspace"}
        val executableConfig=executor(prefix+listOf("config","--get-regexp",
            "^(filter\\..*\\.(clean|smudge|process)|merge\\..*\\.driver|diff\\..*\\.(command|textconv)|diff\\.external)$"),fixedEnvironment)
        require(executableConfig.exit==1&&!executableConfig.truncated){"Configured executable Git filters, merge drivers or diff helpers are not supported in this offline station"}
        val result=executor(prefix+args,fixedEnvironment+extra)
        require(!result.truncated){"Git output exceeded its safety limit; narrow the selection"}
        if(!acceptFailure&&result.exit!=0)error("Git failed ("+(result.exit?.toString()?:"timeout")+") · "+safeTerminalDisplay(result.stderr).take(1200))
        return result
    }
    private fun get(vararg args:String)=run(args.toList()).stdout
    private fun head()=gitProId(get("rev-parse","--verify","HEAD").trim())
    private fun rawStatus()=get("status","--porcelain=v1","-z","--untracked-files=normal")
    private fun ensureClean(){require(rawStatus().isEmpty()){"Save/commit all changes or create a stash before this operation"}}
    private fun repoBusy()=listOf("rebase-merge","rebase-apply","MERGE_HEAD","CHERRY_PICK_HEAD","REVERT_HEAD","sequencer","index.lock")
        .any{File(metadata,it).exists()}
    private fun ensureIdle(){require(!repoBusy()){"Complete or abort the existing Git operation first"}}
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
