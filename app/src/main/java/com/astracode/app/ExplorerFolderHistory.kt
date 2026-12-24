package com.astracode.app

import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import java.nio.file.Files
import java.nio.file.LinkOption

internal const val EXPLORER_FOLDER_HISTORY_SLOT="explorer-folder-history-v1"
private const val FOLDER_HISTORY_LIMIT=40
private const val RECENT_FOLDER_LIMIT=24

internal fun historyFolderPath(path:String)=path.isEmpty()||explorerSafePath(path)

/** Browser-style visited folders and an independent, most-recent-first list.
 * Empty path denotes the selected workspace root, never a host filesystem path. */
internal data class ExplorerFolderHistory(val entries:List<String> = emptyList(),val cursor:Int = -1,
    val recent:List<String> = emptyList()){
    init{
        require(entries.size<=FOLDER_HISTORY_LIMIT&&recent.size<=RECENT_FOLDER_LIMIT)
        require(if(entries.isEmpty())cursor==-1 else cursor in entries.indices)
        require((entries+recent).all(::historyFolderPath)&&recent.distinct().size==recent.size)
        require(entries.zipWithNext().none{(a,b)->a==b})
    }
    val current:String? get()=entries.getOrNull(cursor)
    private fun touched(path:String)=(listOf(path)+recent.filterNot{it==path}).take(RECENT_FOLDER_LIMIT)

    fun visit(path:String):ExplorerFolderHistory{
        if(!historyFolderPath(path))return this
        if(path==current)return copy(recent=touched(path))
        val prior=entries.take(cursor+1)+path
        val kept=prior.takeLast(FOLDER_HISTORY_LIMIT)
        return ExplorerFolderHistory(kept,kept.lastIndex,touched(path))
    }
    fun jump(index:Int,path:String):ExplorerFolderHistory{
        require(index in entries.indices&&entries[index]==path)
        return copy(cursor=index,recent=touched(path))
    }
    fun backIndex(actual:String):Int? = if(actual==current)(cursor-1).takeIf{it in entries.indices} else cursor.takeIf{it in entries.indices}
    fun forwardIndex(actual:String):Int? = if(actual==current)(cursor+1).takeIf{it in entries.indices} else null

    /** Remove only saved metadata, not a directory. Collapse adjacent repeats
     * created by removal and keep the closest surviving cursor before the old one. */
    fun forget(path:String,active:String):ExplorerFolderHistory{
        require(path!=active){"The currently open folder stays in history."}
        val kept=mutableListOf<String>();var selected=-1
        for((index,entry) in entries.withIndex()){
            if(entry==path)continue
            if(kept.lastOrNull()!=entry)kept+=entry
            if(index<=cursor)selected=kept.lastIndex
        }
        if(selected<0&&kept.isNotEmpty())selected=0
        return ExplorerFolderHistory(kept,selected,recent.filterNot{it==path})
    }
    fun encoded():Map<String,String> = if(entries.isEmpty()&&recent.isEmpty())emptyMap() else mapOf(
        "entries" to JSONArray(entries).toString(),"cursor" to cursor.toString(),"recent" to JSONArray(recent).toString())
    companion object{
        fun decode(rows:Map<String,String>):ExplorerFolderHistory{
            if(rows.isEmpty())return ExplorerFolderHistory()
            require(rows.keys==setOf("entries","cursor","recent"))
            fun list(key:String,cap:Int):List<String>{
                val raw=rows.getValue(key);require(raw.length<=100_000)
                val array=JSONArray(raw);require(array.length()<=cap)
                return List(array.length()){array.getString(it)}
            }
            return ExplorerFolderHistory(list("entries",FOLDER_HISTORY_LIMIT),
                rows.getValue("cursor").toInt(),list("recent",RECENT_FOLDER_LIMIT))
        }
    }
}
internal data class FolderHistoryIntent(val expected:ExplorerFolderHistory,val index:Int,val path:String){
    init{require(index in expected.entries.indices&&expected.entries[index]==path)}
}
internal fun transitionFolderHistory(before:ExplorerFolderHistory,actual:String,intent:FolderHistoryIntent?):ExplorerFolderHistory =
    if(intent!=null&&intent.expected==before&&intent.path==actual)before.jump(intent.index,actual)
    else before.visit(actual)

private val folderHistoryLock=Any()
internal fun loadFolderHistory(records:ProjectRecords)=synchronized(folderHistoryLock){
    ExplorerFolderHistory.decode(records.read(EXPLORER_FOLDER_HISTORY_SLOT))
}
internal fun observeFolderHistory(records:ProjectRecords,actual:String,intent:FolderHistoryIntent?=null,
    active:()->Boolean={true}):ExplorerFolderHistory=synchronized(folderHistoryLock){
    if(!active())throw CancellationException("Folder observation stopped.")
    val before=ExplorerFolderHistory.decode(records.read(EXPLORER_FOLDER_HISTORY_SLOT))
    val next=transitionFolderHistory(before,actual,intent)
    if(!active())throw CancellationException("Folder observation stopped.")
    if(before!=next)records.save(EXPLORER_FOLDER_HISTORY_SLOT,next.encoded())
    next
}
internal fun forgetFolderHistory(records:ProjectRecords,expected:ExplorerFolderHistory,path:String,actual:String):ExplorerFolderHistory=
    synchronized(folderHistoryLock){
        val current=ExplorerFolderHistory.decode(records.read(EXPLORER_FOLDER_HISTORY_SLOT))
        require(current==expected){"Folder history changed; refresh and retry."}
        current.forget(path,actual).also{records.save(EXPLORER_FOLDER_HISTORY_SLOT,it.encoded())}
    }
internal fun clearFolderHistory(records:ProjectRecords,expected:ExplorerFolderHistory,actual:String):ExplorerFolderHistory=
    synchronized(folderHistoryLock){
        val current=ExplorerFolderHistory.decode(records.read(EXPLORER_FOLDER_HISTORY_SLOT))
        require(current==expected){"Folder history changed; refresh and retry."}
        ExplorerFolderHistory().visit(actual).also{records.save(EXPLORER_FOLDER_HISTORY_SLOT,it.encoded())}
    }

/** Verify a navigation target at the time the user requests it. Never create
 * directories or resolve a symlink target. SAF reads respect the offline gate. */
internal suspend fun verifyHistoryFolder(storage:WorkspaceStorage,path:String):Boolean{
    require(historyFolderPath(path)){"Protected or invalid folder path."}
    if(storage is FileManagementSystem){
        val root=storage.rootDirectory
        if(root.toFile().canonicalFile!=root.toFile().absoluteFile||!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))return false
        if(path.isEmpty())return true
        val target=root.resolve(path).normalize()
        if(!target.startsWith(root)||target==root)return false
        var current=root
        for(part in root.relativize(target)){
            current=current.resolve(part)
            if(!Files.isDirectory(current,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(current))return false
        }
        return target.toFile().canonicalFile==target.toFile().absoluteFile
    }
    return explorerRead(storage){
        if(path.isEmpty()){storage.listDirectory("");true}
        else findWorkspaceEntry(storage,path)?.let{it.path==path&&it.type==FileEntryType.DIRECTORY}==true
    }
}
