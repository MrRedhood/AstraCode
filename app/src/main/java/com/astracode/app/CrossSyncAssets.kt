package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.util.Base64
import kotlinx.coroutines.*

internal const val PeerAssetLimit=262144
private const val AssetUndoSlot="cross-sync-asset-undo"
internal fun syncAssetPath(path:String):String{
    val safe=remoteDevPath(path)
    require(safe.substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg","webp","gif","ttf","otf","woff","woff2"))
    require(!isAiWorkspaceTextFile(safe))
    return safe
}
internal fun syncAssetBytes(path:String,encoded:String):ByteArray{
    syncAssetPath(path)
    require(encoded.length in 4..((PeerAssetLimit+2)/3)*4)
    val bytes=Base64.getDecoder().decode(encoded)
    require(bytes.size in 12..PeerAssetLimit && Base64.getEncoder().encodeToString(bytes)==encoded)
    fun starts(vararg prefix:Int)=bytes.size>=prefix.size && prefix.indices.all{(bytes[it].toInt() and 255)==prefix[it]}
    fun textAt(start:Int,count:Int)=bytes.copyOfRange(start,start+count).toString(Charsets.US_ASCII)
    val valid=when(path.substringAfterLast('.').lowercase()){
        "png"->starts(137,80,78,71,13,10,26,10)&&bytes.size>=24&&textAt(12,4)=="IHDR"
        "jpg","jpeg"->starts(255,216,255)&&(bytes[bytes.size-2].toInt() and 255)==255&&(bytes.last().toInt() and 255)==217
        "webp"->textAt(0,4)=="RIFF"&&textAt(8,4)=="WEBP"
        "gif"->textAt(0,6) in setOf("GIF87a","GIF89a")
        "ttf"->starts(0,1,0,0)||textAt(0,4)=="true"
        "otf"->textAt(0,4)=="OTTO"
        "woff"->textAt(0,4)=="wOFF"
        "woff2"->textAt(0,4)=="wOF2"
        else->false
    }
    require(valid){"Unsupported asset signature at "+path}
    return bytes
}
private fun encodedAsset(storage:WorkspaceStorage,path:String):String?{
    syncAssetPath(path)
    if(!storage.exists(path))return null
    val entry=requireNotNull(findWorkspaceEntry(storage,path))
    require(entry.sizeBytes in 12L..PeerAssetLimit.toLong()){"Asset exceeds the small sync limit or is not regular: "+path}
    val bytes=storage.readBytes(path)
    require(bytes.size.toLong()==entry.sizeBytes)
    val encoded=Base64.getEncoder().encodeToString(bytes)
    syncAssetBytes(path,encoded)
    return encoded
}
internal fun syncAssetInventory(storage:WorkspaceStorage):Map<String,String>{
    val entries=requireNotNull(chatSnapshot(storage))
    val paths=entries.keys.filter{runCatching{syncAssetPath(it)}.isSuccess && entries.getValue(it).sizeBytes in 12L..PeerAssetLimit.toLong()}
    require(paths.size<=16){"Sync up to 16 small image/font assets; use encrypted project backup for larger sets."}
    return paths.associate{path->"asset:"+path to requireNotNull(encodedAsset(storage,path))}
}
internal fun syncAssetDescription(key:String,value:String?):String{
    if(value==null)return "[absent]"
    val bytes=syncAssetBytes(key.removePrefix("asset:"),value)
    return bytes.size.toString()+" bytes · SHA-256 "+contentId(bytes)
}
internal data class SyncAssetJournal(val path:String,val before:String?,val after:String?){
    init{
        syncAssetPath(path);require(before!=after)
        before?.let{syncAssetBytes(path,it)};after?.let{syncAssetBytes(path,it)}
    }
    fun encode()=mapOf("path" to path,"before" to before.orEmpty(),"after" to after.orEmpty())
    companion object{
        fun restore(data:Map<String,String>):SyncAssetJournal?{
            if(data.isEmpty())return null
            require(data.keys==setOf("path","before","after"))
            return SyncAssetJournal(data.getValue("path"),data.getValue("before").ifEmpty{null},data.getValue("after").ifEmpty{null})
        }
    }
}
internal fun applySyncAsset(storage:WorkspaceStorage,change:SyncAssetJournal,undo:Boolean=false){
    require(storage is FileManagementSystem){"Use a private project for binary asset reconciliation."}
    val from=if(undo)change.after else change.before
    val to=if(undo)change.before else change.after
    if(to==null){
        // Trash itself acquires the same path lock, so compare exact bytes inside its operation.
        WorkspaceSafety.moveToTrash(storage,change.path,expectedBytes=syncAssetBytes(change.path,requireNotNull(from)))
    }else WorkspaceSafety.withPathLocks(storage,listOf(change.path)){
        require(encodedAsset(storage,change.path)==from){"Asset changed since review; no overwrite."}
        storage.writeBytes(change.path,syncAssetBytes(change.path,to))
    }
    require(encodedAsset(storage,change.path)==to){"Asset write or removal not verified; inspect recovery."}
}
internal suspend fun DevelopmentRun.assetSyncJournal():SyncAssetJournal?=withContext(Dispatchers.IO){SyncAssetJournal.restore(records.read(AssetUndoSlot))}
internal suspend fun DevelopmentRun.applyCrossSyncAsset(row:SyncDifference,confirmedPeerRemoval:Boolean){
    require(ChatTool.READ in enabled())
    require(row.key.startsWith("asset:") && (row.remote!=null || confirmedPeerRemoval))
    check(!dirty() && !pending && mission==null){"Save drafts and clear current mission before asset reconciliation."}
    require(assetSyncJournal()==null){"Resolve or explicitly forget the previous asset recovery receipt first."}
    val path=syncAssetPath(row.key.removePrefix("asset:"))
    val journal=SyncAssetJournal(path,row.local,row.remote)
    val tool=if(row.remote==null)ChatTool.DELETE else if(row.local==null)ChatTool.CREATE else ChatTool.WRITE
    require(tool in enabled())
    check(gate.review("Apply one peer asset change?","Path: "+path+"\nLocal "+syncAssetDescription(row.key,row.local)+"\nIncoming "+syncAssetDescription(row.key,row.remote)+"\nBinary data is not text scanned. Removal is moved to workspace Trash. Retain exact encrypted previous bytes and compare before undo.","Apply one asset"))
    authorize(tool,"Reviewed cross-device asset reconciliation: "+path)
    withContext(NonCancellable+Dispatchers.IO){
        ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(path))
        require(encodedAsset(storage,path)==journal.before)
        records.save(AssetUndoSlot,journal.encode())
        applySyncAsset(storage,journal)
    }
    refresh(mapOf(path to if(row.remote==null)ActivityKind.DELETED else if(row.local==null)ActivityKind.CREATED else ActivityKind.EDITED))
}
internal suspend fun DevelopmentRun.undoCrossSyncAsset(journal:SyncAssetJournal){
    check(!dirty() && !pending && mission==null)
    val path=journal.path
    val tool=if(journal.before==null)ChatTool.DELETE else if(journal.after==null)ChatTool.CREATE else ChatTool.WRITE
    require(tool in enabled())
    check(gate.review("Restore previous peer asset?","Only restore "+path+" if it still matches the recorded post-change bytes or has already returned to its exact prior state. Any intervening change blocks restore. Newly imported assets are moved to Trash.","Restore prior asset"))
    authorize(tool,"Restore reviewed peer asset "+path)
    withContext(NonCancellable+Dispatchers.IO){
        require(SyncAssetJournal.restore(records.read(AssetUndoSlot))==journal)
        ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(path))
        val actual=encodedAsset(storage,path)
        require(actual==journal.after || actual==journal.before){"Asset has a different value; no overwrite."}
        if(actual==journal.after)applySyncAsset(storage,journal,true)
        records.save(AssetUndoSlot,emptyMap())
    }
    refresh(mapOf(path to if(journal.before==null)ActivityKind.DELETED else if(journal.after==null)ActivityKind.CREATED else ActivityKind.EDITED))
}
internal suspend fun DevelopmentRun.forgetCrossSyncAssetJournal(journal:SyncAssetJournal){
    check(gate.review("Forget this asset recovery receipt?","Discard encrypted prior bytes for "+journal.path+". The current file and workspace Trash are not changed.","Forget recovery"))
    withContext(Dispatchers.IO){
        require(SyncAssetJournal.restore(records.read(AssetUndoSlot))==journal)
        records.save(AssetUndoSlot,emptyMap())
    }
}
