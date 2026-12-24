package com.astracode.app

import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val protectedDraftSlot="protected-document-preview-v1"
private const val protectedDraftMax=524288

/** Preserve all editor UTF-16 code units, including a transient unpaired
 * surrogate. Only the actual saved document requires well-formed UTF-16. */
private fun exactDraftBytes(value:String):ByteArray{
    require(value.length<=protectedDraftMax)
    val bytes=ByteArray(value.length*2)
    for(i in value.indices){val n=value[i].code;bytes[2*i]=(n ushr 8).toByte();bytes[2*i+1]=n.toByte()}
    return bytes
}
private fun exactDraftText(bytes:ByteArray):String{
    require(bytes.size<=protectedDraftMax*2&&bytes.size%2==0)
    val chars=CharArray(bytes.size/2)
    for(i in chars.indices)chars[i]=(((bytes[2*i].toInt() and 255) shl 8) or (bytes[2*i+1].toInt() and 255)).toChar()
    return String(chars)
}
internal fun protectedDraftBase(text:String?):String{
    if(text==null)return "missing"
    val bytes=exactDraftBytes(text)
    return try{"text:"+contentId(bytes)}finally{bytes.fill(0)}
}
internal fun wellFormedProtectedText(value:String):Boolean{
    var i=0
    while(i<value.length){
        val c=value[i++]
        if(Character.isHighSurrogate(c)){
            if(i>=value.length||!Character.isLowSurrogate(value[i++]))return false
        }else if(Character.isLowSurrogate(c))return false
    }
    return true
}
internal data class ProtectedPreviewDraft(val path:String,val base:String,val text:String){
    init{
        require(protectedWorkspacePath(path)==path&&text.length<=protectedDraftMax)
        require(base=="missing"||base.matches(Regex("text:[a-f0-9]{64}")))
    }
    fun matches(current:String?)=base==protectedDraftBase(current)
    fun encode():Map<String,String>{
        val bytes=exactDraftBytes(text)
        return try{mapOf("format" to "astra-protected-draft-1","path" to path,"base" to base,
            "text64" to Base64.getEncoder().encodeToString(bytes))}finally{bytes.fill(0)}
    }
    companion object{
        fun decode(map:Map<String,String>):ProtectedPreviewDraft?{
            if(map.isEmpty())return null
            require(map.keys==setOf("format","path","base","text64")&&map["format"]=="astra-protected-draft-1")
            val encoded=map.getValue("text64")
            require(encoded.length<=1_400_000)
            val bytes=Base64.getDecoder().decode(encoded)
            return try{ProtectedPreviewDraft(map.getValue("path"),map.getValue("base"),exactDraftText(bytes))}finally{bytes.fill(0)}
        }
    }
}
internal class ProtectedPreviewStore(private val records:ProjectRecords){
    fun read()=ProtectedPreviewDraft.decode(records.read(protectedDraftSlot))
    fun write(draft:ProtectedPreviewDraft){records.save(protectedDraftSlot,draft.encode());check(read()==draft)}
    fun clear(){records.save(protectedDraftSlot,emptyMap());check(read()==null)}
}
internal enum class ProtectedDraftDurability { ENCRYPTING, RETAINED, RETRY_NEEDED }

/** The latest preview is coalesced in process-owned memory and encrypted on
 * IO, not on the Compose input thread. Page/workspace disposal does not
 * cancel the durable write. No preview is applied to the stored document.
 * Explicit save/discard synchronously settle the exact draft under the same
 * writer mutex. Disk failure retains the latest pending preview for retry;
 * abrupt process kill before a write finishes is not guaranteed. */
internal object ProtectedDraftQueue{
    private data class Entry(val records:ProjectRecords,val draft:ProtectedPreviewDraft)
    private val pending=linkedMapOf<String,Entry>()
    private val failed=mutableSetOf<String>()
    private val mutex=Mutex()
    private val wake=Channel<Unit>(Channel.CONFLATED)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    init{scope.launch{
        for(signal in wake){
            val keys=synchronized(pending){pending.keys.toList()}
            for(workspace in keys)try{flush(workspace)}catch(_:Exception){}
        }
    }}
    fun enqueue(workspace:String,records:ProjectRecords,value:ProtectedPreviewDraft){
        synchronized(pending){pending[workspace]=Entry(records,value);failed.remove(workspace)}
        wake.trySend(Unit)
    }
    fun status(workspace:String):ProtectedDraftDurability=synchronized(pending){
        when{
            workspace in failed->ProtectedDraftDurability.RETRY_NEEDED
            workspace in pending->ProtectedDraftDurability.ENCRYPTING
            else->ProtectedDraftDurability.RETAINED
        }
    }
    private fun flushLocked(workspace:String){
        while(true){
            val item=synchronized(pending){pending[workspace]}?:return
            try{
                ProtectedPreviewStore(item.records).write(item.draft)
                synchronized(pending){
                    if(pending[workspace]===item)pending.remove(workspace)
                    failed.remove(workspace)
                }
            }catch(e:Exception){
                synchronized(pending){failed.add(workspace)}
                throw e
            }
        }
    }
    suspend fun flush(workspace:String)=withContext(Dispatchers.IO){mutex.withLock{flushLocked(workspace)}}
    suspend fun load(workspace:String,records:ProjectRecords):ProtectedPreviewDraft?=withContext(Dispatchers.IO){
        mutex.withLock{synchronized(pending){pending[workspace]?.draft}?:ProtectedPreviewStore(records).read()}
    }
    suspend fun settle(workspace:String,records:ProjectRecords,draft:ProtectedPreviewDraft)=withContext(NonCancellable+Dispatchers.IO){
        mutex.withLock{
            val stored=ProtectedPreviewStore(records).read()
            synchronized(pending){
                val latest=pending[workspace]?.draft?:stored
                require(latest==null||latest==draft){"A newer protected preview exists; reopen before saving."}
                pending[workspace]=Entry(records,draft);failed.remove(workspace)
            }
            flushLocked(workspace)
            check(ProtectedPreviewStore(records).read()==draft){"Protected preview changed during save."}
        }
    }
    suspend fun clearExact(workspace:String,records:ProjectRecords,expected:ProtectedPreviewDraft)=withContext(NonCancellable+Dispatchers.IO){
        mutex.withLock{
            // Never clear a newer in-memory preview. A closure from an older
            // page must not discard newer encrypted edits in another page.
            val snapshot=synchronized(pending){pending[workspace]}
            val visible=snapshot?.draft?:ProtectedPreviewStore(records).read()
            require(visible==null||visible==expected){"Protected preview changed. Reopen before discarding."}
            ProtectedPreviewStore(records).clear()
            synchronized(pending){
                if(pending[workspace]===snapshot)pending.remove(workspace)
                failed.remove(workspace)
            }
        }
    }
}
