package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.app.storage.SafWorkspaceStorage
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.connectors.GitSummary
import com.astracode.connectors.GitExplorerStatus
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.io.File
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.SimpleFileVisitor
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

// The navigator is a local, user-operated browser. Internal recovery data, known
// credentials and deceptive control characters never enter its index or pins.
private fun explorerValidUnicode(value:String):Boolean{
    var i=0
    while(i<value.length){
        val char=value[i++]
        if(Character.isHighSurrogate(char)){
            if(i>=value.length||!Character.isLowSurrogate(value[i++]))return false
        }else if(Character.isLowSurrogate(char))return false
    }
    return true
}
internal fun explorerSafePath(path:String):Boolean=runCatching{
    path.length in 1..400&&explorerValidUnicode(path)&&WorkspaceSafety.validatePath(path)==path&&path==cleaned(path)&&
        path.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&
        !isSigningMaterial(path)&&path.split('/').none{segment->
            val name=segment.lowercase(Locale.ROOT)
            name==".git"||name.startsWith(".env")||name in setOf("credentials","secrets","id_rsa","id_ed25519","key.properties","keystore.properties")||
                name.endsWith(".pem")||name.endsWith(".key")
        }
}.getOrDefault(false)

internal suspend fun <T> explorerRead(storage:WorkspaceStorage,block:suspend ()->T):T {
    if(storage !is SafWorkspaceStorage)return block()
    val uri=storage.treeUri
    require(uri.scheme=="content")
    return if(localDevelopmentDocumentAuthority(uri.authority))block() else AstraOfflineNetwork.beginExternal().use{block()}
}
internal fun safeExplorerLabel(value:String,max:Int=260):String{
    if(value.length>4096||!explorerValidUnicode(value))return "[unsupported label]"
    val shown=cleaned(value).filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.take(max)
    return if(shown.lastOrNull()?.let{Character.isHighSurrogate(it)}==true)shown.dropLast(1)else shown
}

internal enum class ExplorerKind(val label:String){
    FOLDER("Folders"),SOURCE("Source"),ENTRY("Entry points"),CONFIG("Build & config"),TEST("Tests"),RESOURCE("Resources"),ASSET("Assets"),DOC("Docs"),OTHER("Other")
}
internal data class ExplorerIndexedEntry(val path:String,val directory:Boolean,val kind:ExplorerKind,val bytes:Long,val modified:Long){
    val name get()=path.substringAfterLast('/')
    init{require(explorerSafePath(path)&&bytes>=-1L&&((kind==ExplorerKind.FOLDER)==directory))}
}
internal data class ExplorerIndex(
    val entries:List<ExplorerIndexedEntry>,val visited:Int,val skippedGenerated:Int,val unreadable:Int,val bounded:Boolean
)
internal fun explorerEntryKind(path:String,directory:Boolean):ExplorerKind{
    if(directory)return ExplorerKind.FOLDER
    val lower=path.lowercase(Locale.ROOT)
    val parts=lower.split('/');val name=parts.last();val ext=name.substringAfterLast('.',"")
    return when{
        name in setOf("androidmanifest.xml","mainactivity.kt","mainactivity.java","main.py","main.go","main.rs","index.html","main.dart","app.tsx","app.jsx","main.ts","main.js","server.py","manage.py","application.kt") -> ExplorerKind.ENTRY
        name in setOf("build.gradle","build.gradle.kts","settings.gradle","settings.gradle.kts","gradle.properties","gradle-wrapper.properties",
            "package.json","package-lock.json","yarn.lock","pnpm-lock.yaml","requirements.txt","pyproject.toml","setup.py","cargo.toml","cargo.lock","go.mod","go.sum","cmakelists.txt","makefile","pubspec.yaml","tsconfig.json",
            "dockerfile","compose.yaml","docker-compose.yml","pom.xml","manifest.json",".gitignore","build.xml")||
            lower.startsWith(".github/workflows/")||name.endsWith(".config.js")||name.endsWith(".config.ts") -> ExplorerKind.CONFIG
        parts.any{it in setOf("test","tests","androidtest","unittest","__tests__","spec","specs")}||
            name.endsWith("test.kt")||name.endsWith("test.java")||name.startsWith("test_")||name.contains(".test.")||name.contains(".spec.")||name.endsWith("_test.go") -> ExplorerKind.TEST
        parts.any{it in setOf("res","resources","resource","drawable","mipmap","layout","values")}&&ext in setOf("xml","html","json","svg","png","jpg","jpeg","webp","ttf","otf") -> ExplorerKind.RESOURCE
        ext in setOf("png","jpg","jpeg","gif","webp","svg","ico","ttf","otf","woff","woff2","wav","ogg","mp3","mp4")||"assets" in parts -> ExplorerKind.ASSET
        ext in setOf("md","rst","adoc","txt")||name.startsWith("readme")||name.startsWith("license")||"docs" in parts -> ExplorerKind.DOC
        ext in setOf("kt","kts","java","c","cpp","cc","h","hpp","rs","go","py","js","jsx","ts","tsx","css","scss","html","htm","dart","sh","rb","php","swift","scala","lua","cs","sql","r","asm","smali","vue","svelte") -> ExplorerKind.SOURCE
        ext in setOf("yaml","yml","toml","ini","properties","json","xml","conf") -> ExplorerKind.CONFIG
        else->ExplorerKind.OTHER
    }
}
private val explorerGenerated=setOf("build","node_modules","dist","out","target","vendor","__pycache__",".gradle",".venv",".idea",".next")
internal suspend fun indexExplorer(storage:WorkspaceStorage,includeHidden:Boolean,includeGenerated:Boolean,
    maximum:Int=5000):ExplorerIndex{
    require(maximum in 32..8000)
    val pending=ArrayDeque<Pair<String,Int>>();pending.add("" to 0)
    val rows=mutableListOf<ExplorerIndexedEntry>();var visited=0;var skipped=0;var unreadable=0;var bounded=false
    val seen=HashSet<String>()
    return explorerRead(storage){
        while(pending.isNotEmpty()){
            currentCoroutineContext().ensureActive()
            val (directory,depth)=pending.removeFirst()
            val children=try{storage.listDirectory(directory)}
                catch(cancel:kotlinx.coroutines.CancellationException){throw cancel}
                catch(_:Exception){unreadable++;continue}
            for(child in children){
                currentCoroutineContext().ensureActive()
                if(++visited>maximum){bounded=true;break}
                val path=if(directory.isEmpty())child.name else "$directory/${child.name}"
                // Never trust a provider's returned path or a virtual/symlink entry.
                if(child.path!=path||child.name.contains('/')||!explorerSafePath(path)||!seen.add(path))continue
                if(!includeHidden&&child.name.startsWith('.'))continue
                val folder=child.type==FileEntryType.DIRECTORY
                if(!folder&&child.type!=FileEntryType.FILE)continue
                rows+=ExplorerIndexedEntry(path,folder,explorerEntryKind(path,folder),child.sizeBytes.coerceAtLeast(-1L),child.modifiedAt.toEpochMilli())
                if(folder){
                    if(!includeGenerated&&child.name.lowercase(Locale.ROOT) in explorerGenerated)skipped++
                    else if(depth<20&&pending.size+visited<maximum)pending.add(path to depth+1)
                    else bounded=true
                }
            }
            if(visited>maximum)break
        }
        ExplorerIndex(rows,visited.coerceAtMost(maximum),skipped,unreadable,bounded||pending.isNotEmpty())
    }
}

/** Name and folder tokens prefer exact/prefix/substring matches, then bounded subsequences.
 * Recent files/pins get only a modest tie-break, never hide stronger matches. */
private fun explorerTokenScore(token:String,value:String):Int?{
    if(token==value)return 160
    if(value.startsWith(token))return 110
    val at=value.indexOf(token)
    if(at>=0)return 85-at.coerceAtMost(40)
    var last=-1;var gap=0;var boundaries=0
    for(c in token){
        val pos=value.indexOf(c,last+1)
        if(pos<0)return null
        gap+=if(last<0)pos else pos-last-1
        if(pos==0||value[pos-1] in "/_- .")boundaries++
        last=pos
    }
    return (32+boundaries*5-gap.coerceAtMost(25)).coerceAtLeast(1)
}
internal fun rankExplorer(index:List<ExplorerIndexedEntry>,query:String,kind:ExplorerKind?,recent:List<String>,pinned:Set<String>,max:Int=80):List<ExplorerIndexedEntry>{
    require(query.length<=140&&max in 1..160&&index.size<=8000)
    val tokens=query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter{it.isNotBlank()}.take(12)
    val recentRank=recent.take(20).mapIndexed{i,path->path to (20-i)}.toMap()
    val matches=index.asSequence().filter{kind==null||it.kind==kind}.mapNotNull{entry->
        val name=entry.name.lowercase(Locale.ROOT);val path=entry.path.lowercase(Locale.ROOT)
        var score=0
        for(token in tokens){
            val a=explorerTokenScore(token,name)
            val b=explorerTokenScore(token,path)?.minus(12)
            if(a==null&&b==null)return@mapNotNull null
            score+=maxOf(a?:Int.MIN_VALUE,b?:Int.MIN_VALUE)
        }
        if(tokens.isEmpty())score+=when(entry.kind){ExplorerKind.ENTRY->40;ExplorerKind.CONFIG->34;ExplorerKind.DOC->25;ExplorerKind.TEST->18;else->0}
        score+=(recentRank[entry.path]?:0)+(if(entry.path in pinned)14 else 0)
        entry to score
    }.sortedWith(compareByDescending<Pair<ExplorerIndexedEntry,Int>>{it.second}
        .thenBy{it.first.path.count{c->c=='/'}}.thenBy{it.first.path.lowercase(Locale.ROOT)}).take(max).map{it.first}.toList()
    return matches
}

internal data class ExplorerFavorite(val path:String,val directory:Boolean,val title:String){
    init{
        require(explorerSafePath(path)&&title.length in 1..64&&title==safeExplorerLabel(title,64)&&title.isNotBlank())
    }
    fun encode()=JSONObject().put("path",path).put("directory",directory).put("title",title).toString()
    companion object{
        fun decode(raw:String)=JSONObject(raw).let{ExplorerFavorite(it.getString("path"),it.getBoolean("directory"),it.getString("title"))}
    }
}
internal const val explorerFavoriteSlot="explorer-favorites-v1"
internal fun readExplorerFavorites(records:ProjectRecords):List<ExplorerFavorite>{
    val saved=records.read(explorerFavoriteSlot)
    if(saved.isEmpty())return emptyList()
    require(saved.keys==setOf("rows"))
    val raw=saved.getValue("rows");require(raw.length<=48_000)
    val rows=JSONArray(raw);require(rows.length()<=40)
    return List(rows.length()){ExplorerFavorite.decode(rows.getString(it))}.also{require(it.distinctBy{p->p.path}.size==it.size)}
}
internal fun saveExplorerFavorites(records:ProjectRecords,rows:List<ExplorerFavorite>){
    require(rows.size<=40&&rows.distinctBy{it.path}.size==rows.size)
    records.save(explorerFavoriteSlot,if(rows.isEmpty())emptyMap()else mapOf("rows" to JSONArray(rows.map{it.encode()}).toString()))
}

internal enum class ExplorerGitMark{STAGED,WORKING,CONFLICT}
internal data class ExplorerGitBadge(val marks:Set<ExplorerGitMark>,val descendants:Int=0){
    val compact:String get()=if(descendants>0)"Δ${descendants.coerceAtMost(999)}" else buildString{
        if(ExplorerGitMark.CONFLICT in marks)append("!")
        if(ExplorerGitMark.STAGED in marks)append("S")
        if(ExplorerGitMark.WORKING in marks)append("W")
    }
    val description:String get()=buildList{
        if(ExplorerGitMark.CONFLICT in marks)add("Conflict")
        if(ExplorerGitMark.STAGED in marks)add("Staged")
        if(ExplorerGitMark.WORKING in marks)add("Working tree change, untracked or missing")
        if(descendants>0)add("$descendants changed paths in this folder")
    }.joinToString(", ")
}
internal data class ExplorerGitSnapshot(val branch:String?,val paths:Map<String,Set<ExplorerGitMark>>,
    val folders:Map<String,ExplorerGitBadge>,val bounded:Boolean,val message:String){
    fun badge(path:String,directory:Boolean):ExplorerGitBadge?=if(directory)folders[path]else paths[path]?.let{ExplorerGitBadge(it)}
    companion object{fun unavailable(message:String)=ExplorerGitSnapshot(null,emptyMap(),emptyMap(),false,message)}
}
internal fun explorerGitSummary(summary:GitSummary,maximum:Int=4000):ExplorerGitSnapshot=
    explorerGitStatus(GitExplorerStatus(summary.branch,summary.staged,summary.changed,summary.conflicts,false),maximum)
internal fun explorerGitStatus(summary:GitExplorerStatus,maximum:Int=4000):ExplorerGitSnapshot{
    require(maximum in 32..5000)
    val marks=linkedMapOf<String,MutableSet<ExplorerGitMark>>()
    var bounded=summary.partial
    for((rows,mark) in listOf(summary.conflicts to ExplorerGitMark.CONFLICT,summary.staged to ExplorerGitMark.STAGED,summary.working to ExplorerGitMark.WORKING)){
        for(path in rows){
            if(!explorerSafePath(path))continue
            if(path !in marks&&marks.size>=maximum){bounded=true;continue}
            marks.getOrPut(path){linkedSetOf()}+=mark
        }
    }
    val counts=linkedMapOf<String,Int>();val aggregate=linkedMapOf<String,MutableSet<ExplorerGitMark>>()
    for((path,state) in marks){
        var parent=path.substringBeforeLast('/',"")
        while(true){
            counts[parent]=(counts[parent]?:0)+1
            aggregate.getOrPut(parent){linkedSetOf()}+=state
            if(parent.isEmpty())break
            parent=parent.substringBeforeLast('/',"")
        }
    }
    return ExplorerGitSnapshot(safeExplorerLabel(summary.branch,120),marks.mapValues{it.value.toSet()},
        counts.mapValues{(path,count)->ExplorerGitBadge(aggregate.getValue(path).toSet(),count)},bounded,
        if(bounded)"Changed-path list bounded to $maximum eligible paths" else "Local Git index and working tree")
}
/** The automatically visible decoration must not launch a full Git tree walk
 * on huge repositories every few hundred milliseconds. Bound the metadata-only
 * preflight without following symlinks or reading source, and keep Git station
 * available for projects that exceed it. */
private fun explorerGitBudget(root:File,metadata:File):Boolean{
    val files=listOf("HEAD" to 4096L,"config" to 131072L,"index" to 8L*1024*1024,"packed-refs" to 2L*1024*1024)
    if(files.any{(name,maximum)->File(metadata,name).let{it.exists()&&(!it.isFile||it.length()>maximum)}})return false
    val pack=File(metadata,"objects/pack")
    if(pack.isDirectory){
        if(pack.canonicalFile!=pack.absoluteFile)return false
        var total=0L;var count=0
        Files.newDirectoryStream(pack.toPath()).use{rows->
            for(path in rows){
                if(Thread.currentThread().isInterrupted)throw InterruptedException("Git decoration cancelled")
                if(++count>256)return false
                if(Files.isSymbolicLink(path))return false
                if(path.fileName.toString().endsWith(".idx")){
                    total+=Files.size(path);if(total>16L*1024*1024)return false
                }
            }
        }
    }
    // No automatic status walk through nested symlinked refs/objects or
    // redirected Git metadata. This is deliberately narrower than Git workstation.
    var metadataCount=0;var metadataBytes=0L;var metadataUnsafe=false
    fun stopMetadata():FileVisitResult{metadataUnsafe=true;return FileVisitResult.TERMINATE}
    Files.walkFileTree(metadata.toPath(),emptySet<java.nio.file.FileVisitOption>(),12,object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Git decoration cancelled")
            if(++metadataCount>20_000)return stopMetadata()
            return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Git decoration cancelled")
            if(++metadataCount>20_000||!attrs.isRegularFile||attrs.size()>128L*1024*1024)return stopMetadata()
            metadataBytes+=attrs.size()
            return if(metadataBytes>256L*1024*1024)stopMetadata()else FileVisitResult.CONTINUE
        }
        override fun visitFileFailed(file:Path,exc:java.io.IOException):FileVisitResult=stopMetadata()
    })
    if(metadataUnsafe)return false
    val config=File(metadata,"config")
    if(config.isFile){
        val raw=config.readText()
        // Includes and worktree overrides can resolve paths outside the selected root.
        if(Regex("(?im)^\\s*\\[\\s*include(?:if)?(?:\\s|\\]|\\.)").containsMatchIn(raw)||
            Regex("(?im)^\\s*worktree\\s*=").containsMatchIn(raw))return false
    }
    if(File(metadata,"commondir").exists()||File(metadata,"gitdir").exists())return false
    var count=0;var worktreeBytes=0L;var bounded=false
    fun record():FileVisitResult{
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Git decoration cancelled")
        return if(++count>15_000){bounded=true;FileVisitResult.TERMINATE}else FileVisitResult.CONTINUE
    }
    Files.walkFileTree(root.toPath(),emptySet<java.nio.file.FileVisitOption>(),25,object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(dir!=root.toPath()&&(dir.fileName.toString()==".git"||WorkspaceSafety.isReservedPath(root.toPath().relativize(dir).toString().replace(File.separatorChar,'/'))))
                return FileVisitResult.SKIP_SUBTREE
            return record()
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(attrs.isDirectory){bounded=true;return FileVisitResult.TERMINATE}
            if(attrs.isRegularFile){
                worktreeBytes+=attrs.size()
                if(attrs.size()>32L*1024*1024||worktreeBytes>256L*1024*1024){bounded=true;return FileVisitResult.TERMINATE}
            }
            return record()
        }
        override fun visitFileFailed(file:Path,exc:java.io.IOException):FileVisitResult{
            bounded=true;return FileVisitResult.TERMINATE
        }
    })
    return !bounded
}
internal fun readExplorerGit(storage:WorkspaceStorage):ExplorerGitSnapshot{
    val root=(storage as? FileManagementSystem)?.rootDirectory?.toFile()
        ?:return ExplorerGitSnapshot.unavailable("Git decoration requires a private file-backed repository.")
    require(root.canonicalFile==root.absoluteFile)
    val gitDir=File(root,".git")
    if(!gitDir.exists())return ExplorerGitSnapshot.unavailable("No local Git repository.")
    // JGit is read-only here; avoid redirected metadata and alternate object databases.
    require(gitDir.isDirectory&&gitDir.canonicalFile==gitDir.absoluteFile&&!Files.isSymbolicLink(gitDir.toPath()))
    for(name in listOf("HEAD","config","index","objects","objects/info","refs","packed-refs","logs")){
        val file=File(gitDir,name)
        if(file.exists()||Files.isSymbolicLink(file.toPath()))require(file.canonicalFile==file.absoluteFile&&!Files.isSymbolicLink(file.toPath()))
    }
    require(!File(gitDir,"objects/info/alternates").exists()&&!File(gitDir,"objects/info/http-alternates").exists()){"Alternate object databases are not supported in Explorer."}
    if(!explorerGitBudget(root,gitDir))return ExplorerGitSnapshot.unavailable("Repository is above Explorer's automatic status budget. Use the Git workstation for larger projects.")
    val git=WorkspaceGit(root)
    if(!git.initialized())return ExplorerGitSnapshot.unavailable("No initialized local Git repository.")
    return explorerGitStatus(git.explorerStatus())
}

internal data class ExplorerCopyRequest(val source:String,val destination:String)
internal data class ExplorerCopyItem(val source:String,val destination:String,val bytes:Long,val digest:String){
    init{
        require(explorerSafePath(source)&&explorerSafePath(destination)&&source!=destination)
        require(bytes in 0..EXPLORER_COPY_FILE_LIMIT&&digest.matches(Regex("[a-f0-9]{64}")))
    }
    fun encode()=JSONObject().put("source",source).put("destination",destination).put("bytes",bytes).put("sha256",digest)
    companion object{fun decode(value:JSONObject)=ExplorerCopyItem(value.getString("source"),value.getString("destination"),value.getLong("bytes"),value.getString("sha256"))}
}
internal const val EXPLORER_COPY_FILE_LIMIT=4L*1024*1024
private const val EXPLORER_COPY_TOTAL_LIMIT=16L*1024*1024
internal const val EXPLORER_COPY_SLOT="explorer-copy-journal-v1"
internal const val EXPLORER_COPY_STAGE=".astracode-operations/explorer-copy"
internal enum class ExplorerCopyPhase{WAITING,PUBLISHED,TRASHED,ABANDONED}
internal data class ExplorerCopyPlan(val id:String,val createdAt:Long,val items:List<ExplorerCopyItem>){
    init{
        require(runCatching{UUID.fromString(id).toString()==id}.getOrDefault(false)&&createdAt>0&&items.size in 1..12&&items.sumOf{it.bytes}<=EXPLORER_COPY_TOTAL_LIMIT)
        require(items.distinctBy{it.source}.size==items.size&&items.distinctBy{it.destination}.size==items.size)
        require(items.map{it.source}.toSet().intersect(items.map{it.destination}.toSet()).isEmpty())
    }
}
internal data class ExplorerCopyJournal(val plan:ExplorerCopyPlan,val phases:List<ExplorerCopyPhase>){
    init{require(phases.size==plan.items.size)}
    fun encode():String=JSONObject().put("id",plan.id).put("created",plan.createdAt)
        .put("items",JSONArray(plan.items.map{it.encode()})).put("phases",JSONArray(phases.map{it.name})).toString()
    fun phase(index:Int,value:ExplorerCopyPhase)=copy(phases=phases.toMutableList().also{it[index]=value})
    companion object{
        fun initial(plan:ExplorerCopyPlan)=ExplorerCopyJournal(plan,List(plan.items.size){ExplorerCopyPhase.WAITING})
        fun decode(raw:String):ExplorerCopyJournal{
            require(raw.length<=32_000)
            val obj=JSONObject(raw);val items=obj.getJSONArray("items");val phases=obj.getJSONArray("phases")
            require(items.length() in 1..12&&phases.length()==items.length())
            return ExplorerCopyJournal(ExplorerCopyPlan(obj.getString("id"),obj.getLong("created"),
                List(items.length()){ExplorerCopyItem.decode(items.getJSONObject(it))}),
                List(phases.length()){ExplorerCopyPhase.valueOf(phases.getString(it))})
        }
    }
}
internal data class ExplorerCopyObserved(val item:ExplorerCopyItem,val phase:ExplorerCopyPhase,val destination:String,val staging:String)
private val explorerCopyMutex=Any()

private fun explorerPrivate(storage:WorkspaceStorage):FileManagementSystem=
    storage as? FileManagementSystem?:error("Use a private file-backed workspace for exact copy recovery.")
private fun explorerRegularBytes(storage:WorkspaceStorage,path:String,max:Long=EXPLORER_COPY_FILE_LIMIT):ByteArray{
    require(explorerSafePath(path))
    val file=findWorkspaceEntry(storage,path)?:error("Selected file is missing: $path")
    require(file.type==FileEntryType.FILE&&file.sizeBytes in 0..max){"Choose a regular file within the copy byte limit."}
    val bytes=storage.readBytes(path)
    require(bytes.size.toLong()==file.sizeBytes&&bytes.size.toLong()<=max){"File changed or exceeded the copy limit while reading."}
    return bytes
}
private fun verifyExplorerParent(storage:WorkspaceStorage,path:String){
    require(explorerSafePath(path))
    val parent=path.substringBeforeLast('/',"")
    if(parent.isNotEmpty())require(findWorkspaceEntry(storage,parent)?.type==FileEntryType.DIRECTORY){"Destination folder no longer exists: $parent"}
}
internal fun prepareExplorerCopies(storage:WorkspaceStorage,requests:List<ExplorerCopyRequest>,guard:(List<String>)->Unit={}):ExplorerCopyPlan{
    explorerPrivate(storage);require(requests.size in 1..12)
    require(requests.all{explorerSafePath(it.source)&&explorerSafePath(it.destination)})
    require(requests.map{it.source}.distinct().size==requests.size&&requests.map{it.destination}.distinct().size==requests.size)
    require(requests.map{it.source}.toSet().intersect(requests.map{it.destination}.toSet()).isEmpty())
    guard(requests.flatMap{listOf(it.source,it.destination)})
    var total=0L
    val items=requests.map{req->
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Copy preview cancelled.")
        verifyExplorerParent(storage,req.destination)
        require(!storage.exists(req.destination)){"Destination already exists: "+req.destination}
        val bytes=explorerRegularBytes(storage,req.source)
        total+=bytes.size;require(total<=EXPLORER_COPY_TOTAL_LIMIT){"Copy plan exceeds 16 MiB."}
        ExplorerCopyItem(req.source,req.destination,bytes.size.toLong(),contentId(bytes))
    }
    return ExplorerCopyPlan(UUID.randomUUID().toString(),System.currentTimeMillis(),items)
}
internal fun readExplorerCopyJournal(records:ProjectRecords):ExplorerCopyJournal?{
    val saved=records.read(EXPLORER_COPY_SLOT)
    if(saved.isEmpty())return null
    require(saved.keys==setOf("journal")){"Copy recovery data is invalid; nothing overwritten."}
    return ExplorerCopyJournal.decode(saved.getValue("journal"))
}
private fun saveExplorerCopyJournal(records:ProjectRecords,journal:ExplorerCopyJournal?)=
    records.save(EXPLORER_COPY_SLOT,if(journal==null)emptyMap()else mapOf("journal" to journal.encode()))

private fun explorerStageFolder(plan:ExplorerCopyPlan)="$EXPLORER_COPY_STAGE/${plan.id}"
private fun explorerStage(plan:ExplorerCopyPlan,index:Int)="${explorerStageFolder(plan)}/payload-${index}.bin"
private fun stageBytes(storage:WorkspaceStorage,path:String,item:ExplorerCopyItem):ByteArray?{
    if(!storage.exists(path))return null
    val parent=path.substringBeforeLast('/')
    val row=storage.listDirectory(parent).singleOrNull{it.path==path}
    require(row!=null&&row.type==FileEntryType.FILE&&row.sizeBytes==item.bytes){"Unverified staging file; preserve and inspect recovery record."}
    val bytes=storage.readBytes(path)
    require(bytes.size.toLong()==item.bytes&&contentId(bytes)==item.digest){"Staging bytes differ from receipt; preserved."}
    return bytes
}
private fun targetDigestMatches(storage:WorkspaceStorage,item:ExplorerCopyItem):Boolean=
    runCatching{val bytes=explorerRegularBytes(storage,item.destination);bytes.size.toLong()==item.bytes&&contentId(bytes)==item.digest}.getOrDefault(false)
private fun inspectExplorerStageInventory(storage:WorkspaceStorage,plan:ExplorerCopyPlan){
    val folder=explorerStageFolder(plan)
    if(!storage.exists(folder))return
    val items=storage.listDirectory(folder)
    require(items.size<=plan.items.size&&items.all{row->
        row.type==FileEntryType.FILE&&plan.items.indices.any{index->row.path==explorerStage(plan,index)}
    }){"Unexpected staging contents; preserved at $folder"}
}
private fun ensureExplorerStageFolder(storage:WorkspaceStorage,plan:ExplorerCopyPlan){
    val folder=explorerStageFolder(plan)
    if(!storage.exists(folder))storage.createDirectory(folder)
    inspectExplorerStageInventory(storage,plan)
}
private fun removeEmptyExplorerStage(storage:WorkspaceStorage,plan:ExplorerCopyPlan){
    val folder=explorerStageFolder(plan)
    if(storage.exists(folder)){
        require(storage.listDirectory(folder).isEmpty()){"Staging directory contains unknown or pending items; preserved."}
        storage.delete(folder,recursive=false)
    }
}

internal fun beginExplorerCopy(records:ProjectRecords,plan:ExplorerCopyPlan):ExplorerCopyJournal=synchronized(explorerCopyMutex){
    require(readExplorerCopyJournal(records)==null){"Finish or explicitly forget existing copy recovery first."}
    ExplorerCopyJournal.initial(plan).also{saveExplorerCopyJournal(records,it)}
}

/** Resume only from an exact encrypted plan. Every new destination is published
 * from verified stage bytes with no-overwrite; sources are never deleted. */
internal fun resumeExplorerCopy(storage:WorkspaceStorage,records:ProjectRecords,expected:ExplorerCopyJournal,
    guard:(List<String>)->Unit={}):ExplorerCopyJournal=synchronized(explorerCopyMutex){
    explorerPrivate(storage);require(readExplorerCopyJournal(records)==expected){"Copy receipt changed; inspect again."}
    require(expected.phases.all{it==ExplorerCopyPhase.WAITING||it==ExplorerCopyPhase.PUBLISHED}){"Rollback has started; do not resume copying."}
    var journal=expected
    val plan=journal.plan
    WorkspaceSafety.withPathLocks(storage,plan.items.flatMap{listOf(it.source,it.destination)}){
        inspectExplorerStageInventory(storage,plan)
        guard(plan.items.flatMap{listOf(it.source,it.destination)})
        // Preflight all pending targets before publication; do not infer ownership
        // of a destination that appeared before the journal recorded a publish.
        for((index,item) in plan.items.withIndex()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Copy stopped before next publication.")
            if(journal.phases[index]==ExplorerCopyPhase.PUBLISHED){
                require(targetDigestMatches(storage,item)){"Previously published copy changed or disappeared: "+item.destination}
            }else{
                verifyExplorerParent(storage,item.destination)
                require(!storage.exists(item.destination)){"An unconfirmed destination now exists; preserve it and inspect recovery: "+item.destination}
                val current=explorerRegularBytes(storage,item.source)
                require(current.size.toLong()==item.bytes&&contentId(current)==item.digest){"Source changed after review: "+item.source}
            }
        }
        if(journal.phases.any{it==ExplorerCopyPhase.WAITING})ensureExplorerStageFolder(storage,plan)
        for((index,item) in plan.items.withIndex()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Copy stopped; verified receipt retained.")
            if(journal.phases[index]==ExplorerCopyPhase.PUBLISHED)continue
            guard(listOf(item.source,item.destination));verifyExplorerParent(storage,item.destination)
            val source=explorerRegularBytes(storage,item.source)
            require(source.size.toLong()==item.bytes&&contentId(source)==item.digest){"Source changed after review: "+item.source}
            val stage=explorerStage(plan,index)
            if(stageBytes(storage,stage,item)==null){
                require(!storage.exists(stage))
                storage.writeBytes(stage,source)
                requireNotNull(stageBytes(storage,stage,item))
            }
            guard(listOf(item.source,item.destination))
            require(!storage.exists(item.destination)){"Destination appeared after review: "+item.destination}
            storage.move(stage,item.destination,replaceExisting=false)
            require(targetDigestMatches(storage,item)){"Published copy not yet verified; keep recovery receipt."}
            // A crash between move and receipt update is ambiguous and will not be overwritten or removed.
            journal=journal.phase(index,ExplorerCopyPhase.PUBLISHED);saveExplorerCopyJournal(records,journal)
        }
        removeEmptyExplorerStage(storage,plan)
    }
    journal
}

internal fun inspectExplorerCopy(storage:WorkspaceStorage,journal:ExplorerCopyJournal):List<ExplorerCopyObserved>{
    explorerPrivate(storage)
    return journal.plan.items.mapIndexed{index,item->
        val destination=if(!storage.exists(item.destination))"Absent"
            else if(targetDigestMatches(storage,item))"Exact bytes present" else "Different or unreadable"
        val staging=runCatching{if(stageBytes(storage,explorerStage(journal.plan,index),item)==null)"Absent"else"Verified stage"}
            .getOrDefault("Unknown staging bytes; preserved")
        ExplorerCopyObserved(item,journal.phases[index],destination,staging)
    }
}

/** Roll back only published, exact verified copies recorded as ours. An ambiguous
 * pending destination, altered file or unexpected stage is never deleted. */
internal fun rollbackExplorerCopy(storage:WorkspaceStorage,records:ProjectRecords,expected:ExplorerCopyJournal,
    guard:(List<String>)->Unit={}):ExplorerCopyJournal=synchronized(explorerCopyMutex){
    explorerPrivate(storage);require(readExplorerCopyJournal(records)==expected){"Copy receipt changed; inspect again."}
    var journal=expected
    val plan=journal.plan
    inspectExplorerStageInventory(storage,plan)
    // Preflight every row; no partly reviewed rollback of altered or ambiguous data.
    for((index,item) in plan.items.withIndex()){
        if(journal.phases[index]==ExplorerCopyPhase.PUBLISHED){
            require(targetDigestMatches(storage,item)){"Changed/missing copy preserved: "+item.destination}
            guard(listOf(item.destination))
        }else if(journal.phases[index]==ExplorerCopyPhase.WAITING){
            require(!storage.exists(item.destination)){"Unconfirmed destination preserved: "+item.destination}
            stageBytes(storage,explorerStage(plan,index),item)
        }
    }
    for((index,item) in plan.items.withIndex()){
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Rollback interrupted; inspect receipt.")
        when(journal.phases[index]){
            ExplorerCopyPhase.PUBLISHED->{
                guard(listOf(item.destination))
                val bytes=explorerRegularBytes(storage,item.destination)
                require(bytes.size.toLong()==item.bytes&&contentId(bytes)==item.digest){"Changed copy preserved."}
                // This helper verifies the expected bytes under its own path lock.
                WorkspaceSafety.moveToTrash(storage,item.destination,expectedBytes=bytes)
                journal=journal.phase(index,ExplorerCopyPhase.TRASHED);saveExplorerCopyJournal(records,journal)
            }
            ExplorerCopyPhase.WAITING->{
                val stage=explorerStage(plan,index)
                if(stageBytes(storage,stage,item)!=null)storage.delete(stage,recursive=false)
                journal=journal.phase(index,ExplorerCopyPhase.ABANDONED);saveExplorerCopyJournal(records,journal)
            }
            else->Unit
        }
    }
    removeEmptyExplorerStage(storage,plan)
    journal
}

/** Keep every destination/source file. Remove only exact abandoned temporary
 * copies, never an unknown stage, and clear the encrypted journal after cleanup. */
internal fun forgetExplorerCopy(storage:WorkspaceStorage,records:ProjectRecords,expected:ExplorerCopyJournal)=synchronized(explorerCopyMutex){
    explorerPrivate(storage);require(readExplorerCopyJournal(records)==expected){"Copy receipt changed; inspect again."}
    val plan=expected.plan
    inspectExplorerStageInventory(storage,plan)
    for((index,item) in plan.items.withIndex())stageBytes(storage,explorerStage(plan,index),item)
    for((index,item) in plan.items.withIndex()){
        val stage=explorerStage(plan,index)
        if(stageBytes(storage,stage,item)!=null)storage.delete(stage,recursive=false)
    }
    removeEmptyExplorerStage(storage,plan)
    saveExplorerCopyJournal(records,null)
}
