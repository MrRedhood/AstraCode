package com.astracode.app

import androidx.compose.runtime.*
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*

internal data class ProjectCompletionReceipt(val path:String,val source:String,val caret:Int,val labels:List<String>) {
    fun matches(path:String,source:String,caret:Int)=this.path==path && this.source==source && this.caret==caret
}
private val completionSkippedFolders=setOf(".git",".gradle",".idea",".dart_tool","node_modules","build","dist",".next",".venv","__pycache__")

/** Bounded saved-source scan, no API or external tool calls. */
internal suspend fun scanWorkspaceJvmIndex(storage:WorkspaceStorage):JvmProjectIndex {
    val queue=ArrayDeque<String>();queue.add("")
    val sources=linkedMapOf<String,String>()
    var metadata=0;var bytes=0L
    while(queue.isNotEmpty() && metadata<6000 && sources.size<400 && bytes<2*1024*1024) {
        currentCoroutineContext().ensureActive()
        val folder=queue.removeFirst()
        val entries=try { storage.listDirectory(folder) }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){continue}
        for(entry in entries) {
            currentCoroutineContext().ensureActive()
            if(++metadata>6000 || sources.size>=400)break
            if(WorkspaceSafety.isReservedPath(entry.path))continue
            if(entry.type==FileEntryType.DIRECTORY && entry.name !in completionSkippedFolders && queue.size<6000)queue.add(entry.path)
            if(entry.type!=FileEntryType.FILE || !isJvmProjectSource(entry.path) ||
                entry.sizeBytes !in 1..98304L || bytes+entry.sizeBytes>2*1024*1024)continue
            val text=try { projectText(storage,entry.path) }
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){null} ?:continue
            val size=text.toByteArray().size
            if(size<=98304 && bytes+size<=2*1024*1024) { sources[entry.path]=text;bytes+=size }
        }
    }
    currentCoroutineContext().ensureActive()
    return JvmProjectIndex(sources)
}
@Composable
internal fun rememberWorkspaceJvmIndex(storage:WorkspaceStorage,workspace:String,enabled:Boolean):JvmProjectIndex? {
    val scope=rememberCoroutineScope()
    var generation by remember(storage,workspace) { mutableIntStateOf(0) }
    var indexed by remember(storage,workspace) { mutableStateOf<Pair<Int,JvmProjectIndex>?>(null) }
    DisposableEffect(storage,workspace,enabled) {
        val listener=if(enabled)runCatching { storage.addChangeListener { scope.launch { generation++ } } }.getOrNull() else null
        onDispose { listener?.close() }
    }
    LaunchedEffect(storage,workspace,enabled,generation) {
        indexed=null
        if(!enabled)return@LaunchedEffect
        val captured=generation
        delay(350)
        val index=try { withContext(Dispatchers.IO) { scanWorkspaceJvmIndex(storage) } }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){null}
        if(index!=null)indexed=captured to index
    }
    return indexed?.takeIf { enabled && it.first==generation }?.second
}
@Composable
internal fun rememberJvmProjectSuggestions(index:JvmProjectIndex?,path:String?,source:String?,caret:Int):ProjectCompletionReceipt? {
    var receipt by remember(index,path) { mutableStateOf<ProjectCompletionReceipt?>(null) }
    LaunchedEffect(index,path,source,caret) {
        receipt=null
        if(index==null || path==null || source==null || source.length>512*1024 || !isJvmProjectSource(path))return@LaunchedEffect
        val range=codeCompletionPrefixRange(source,caret,path) ?:return@LaunchedEffect
        // Prefix range stores an exclusive end. Recompute the substring before background work.
        val prefix=source.substring(range.start,range.end)
        if(prefix.length<2)return@LaunchedEffect
        delay(120)
        val labels=withContext(Dispatchers.Default) {
            val masked=maskJvmSource(source.take(range.end),path.endsWith(".kt"))
            if(masked.substring(range.start,range.end)!=prefix)emptyList() else index.completions(path,source,prefix)
        }
        receipt=ProjectCompletionReceipt(path,source,caret,labels)
    }
    return receipt
}
