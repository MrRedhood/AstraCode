package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*

private val indexedLanguages=setOf("kt","java","js","mjs","cjs","ts","tsx","jsx","py")
private const val LargeIndexFileLimit=10000
private const val LargeIndexByteLimit=64L*1024*1024
private const val LargeIndexSymbolLimit=100000
internal data class IndexedSource(val path:String,val digest:String,val bytes:Long,val symbols:List<ScopedProjectSymbol>,val declarationLimit:Boolean)
internal data class LargeSymbolSearch(val total:Int,val displayed:List<ScopedProjectSymbol>)
internal data class LargeScopedReferences(val hits:List<ScopedSymbolReference>,val ambiguous:Boolean,val truncated:Boolean,val staleFiles:Int,val sameLanguageOnly:Boolean=false,val unindexedEligibleFiles:Int=0,val excludedLanguageFiles:Int=0)
internal class LargeScopedProjectIndex(val files:List<IndexedSource>,val candidates:Int,val skipped:Int,val capped:Boolean,val refreshed:Int,val reused:Int){
    val declarations=files.sumOf{it.symbols.size}
    val inputBytes=files.sumOf{it.bytes}
    val completeInventory get()=!capped && skipped==0 && files.size==candidates && files.none{it.declarationLimit}
    private val names by lazy{files.asSequence().flatMap{it.symbols.asSequence()}.groupingBy{it.name}.eachCount()}
    fun search(query:String):LargeSymbolSearch{
        val shown=mutableListOf<ScopedProjectSymbol>();var total=0
        files.forEach{file->file.symbols.forEach{symbol->
            if(symbol.qualified.contains(query,true)||symbol.path.contains(query,true)){total++;if(shown.size<200)shown+=symbol}
        }}
        return LargeSymbolSearch(total,shown)
    }
    fun expectedDigest(path:String):String?=files.firstOrNull{it.path==path}?.digest
    suspend fun references(storage:WorkspaceStorage,symbol:ScopedProjectSymbol,limit:Int=150,sameLanguageOnly:Boolean=false):LargeScopedReferences{
        require(limit in 1..250)
        require(files.any{it.path==symbol.path && symbol in it.symbols})
        val expected=requireNotNull(expectedDigest(symbol.path))
        require(currentScopedDigest(storage,symbol.path)==expected){"Selected declaration changed. Refresh the project index before finding references."}
        val family=scopedReferenceFamily(symbol.path)
        val eligibleFiles=if(sameLanguageOnly)files.filter{scopedReferenceFamily(it.path)==family}else files
        val ambiguous=if(sameLanguageOnly)eligibleFiles.sumOf{file->file.symbols.count{it.name==symbol.name}}>1 else (names[symbol.name]?:0)>1
        val pattern=Regex("(?<![A-Za-z0-9_\$])"+Regex.escape(symbol.name)+"(?![A-Za-z0-9_\$])")
        val owner=symbol.owner.substringAfterLast('.')
        val hits=mutableListOf(ScopedSymbolReference(symbol.path,symbol.line,symbol.column,"Indexed declaration"))
        var truncated=false;var stale=0
        val currentInventory=requireNotNull(chatSnapshot(storage)){"Could not refresh the reference inventory."}
        val indexedPaths=files.mapTo(hashSetOf()){it.path}
        val unindexed=currentInventory.keys.count{path->path !in indexedPaths&&scopedLanguage(path) in indexedLanguages&&isAiWorkspaceTextFile(path)&&(!sameLanguageOnly||scopedReferenceFamily(path)==family)}
        for(file in eligibleFiles){
            currentCoroutineContext().ensureActive()
            val currentEntry=currentInventory[file.path]
            if(currentEntry==null){stale++;continue}
            val body=try{readScopedSource(storage,file.path,currentEntry.sizeBytes)}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){null}
            if(body==null || contentId(body.toByteArray())!=file.digest){stale++;continue}
            val masked=scopedMasked(file.path,body)
            for((index,line) in masked.lineSequence().withIndex()){
                for(hit in pattern.findAll(line)){
                    if(index+1==symbol.line&&file.path==symbol.path&&hit.range.first+1==symbol.column)continue
                    if(hits.size>=limit){truncated=true;break}
                    val prefix=line.substring(0,hit.range.first).trimEnd()
                    val confidence=when{
                        owner.isNotBlank()&&prefix.endsWith(owner+".")->"Owner-qualified token candidate"
                        ambiguous->"Ambiguous same-name token"
                        file.path==symbol.path->"Same-source token candidate"
                        else->"Project token candidate"
                    }
                    hits+=ScopedSymbolReference(file.path,index+1,hit.range.first+1,confidence)
                }
                if(truncated)break
            }
            if(truncated)break
        }
        return LargeScopedReferences(hits,ambiguous,truncated,stale,sameLanguageOnly,unindexed,files.size-eligibleFiles.size)
    }
}
private fun readScopedSource(storage:WorkspaceStorage,path:String,declaredBytes:Long):String?{
    WorkspaceSafety.validatePath(path)
    if(!isAiWorkspaceTextFile(path) || scopedLanguage(path) !in indexedLanguages || declaredBytes !in 0..524288L)return null
    val snapshot=storage.readTextFresh(path)
    if(snapshot.wasRepaired||snapshot.hadLeadingBom||snapshot.text!=cleaned(snapshot.text))return null
    // Restrict decoded text too; the read is streamed file by file and never cached by this index.
    if(snapshot.text.toByteArray().size>524288)return null
    return snapshot.text
}
internal fun currentScopedDigest(storage:WorkspaceStorage,path:String):String?{
    val entry=findWorkspaceEntry(storage,path)?:return null
    return readScopedSource(storage,path,entry.sizeBytes)?.let{contentId(it.toByteArray())}
}
internal suspend fun buildLargeScopedIndex(storage:WorkspaceStorage,previous:LargeScopedProjectIndex?=null):LargeScopedProjectIndex{
    val inventory=requireNotNull(chatSnapshot(storage)){"Project inventory exceeds the safe scan or could not be read."}
    val candidates=inventory.values.filter{scopedLanguage(it.path) in indexedLanguages && isAiWorkspaceTextFile(it.path)}.sortedBy{it.path}
    val old=previous?.files?.associateBy{it.path}.orEmpty()
    val rows=mutableListOf<IndexedSource>()
    var total=0L;var declarations=0;var skipped=0;var capped=false;var reused=0;var refreshed=0
    for(entry in candidates){
        currentCoroutineContext().ensureActive()
        if(entry.sizeBytes !in 0..524288L){skipped++;continue}
        if(rows.size>=LargeIndexFileLimit || declarations>=LargeIndexSymbolLimit || total+entry.sizeBytes>LargeIndexByteLimit){capped=true;break}
        val source=try{readScopedSource(storage,entry.path,entry.sizeBytes)}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){null}
        if(source==null){skipped++;continue}
        val digest=contentId(source.toByteArray())
        val cached=old[entry.path]?.takeIf{it.digest==digest && !it.declarationLimit}
        val symbols=if(cached!=null){reused++;cached.symbols}else{refreshed++;ScopedProjectSymbolIndex(mapOf(entry.path to source)).symbols}
        val remaining=LargeIndexSymbolLimit-declarations
        val subset=symbols.take(remaining)
        val limit=symbols.size>=40000 || subset.size!=symbols.size || source.lineSequence().any{it.length>3000}
        rows+=IndexedSource(entry.path,digest,entry.sizeBytes,subset,limit)
        declarations+=subset.size;total+=entry.sizeBytes
        if(limit)capped=true
    }
    return LargeScopedProjectIndex(rows,candidates.size,skipped,capped,refreshed,reused)
}
