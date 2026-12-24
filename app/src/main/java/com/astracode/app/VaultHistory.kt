package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import org.json.JSONObject

// Within the existing encrypted ProjectRecords envelope; the entire rolling
// history is one AtomicFile record, so a crash cannot expose a split index.
internal const val vaultRollingSlot = "vault-rolling-v1"
internal const val vaultScheduleSlot = "vault-schedule-v1"
internal val vaultCaptureMutex=kotlinx.coroutines.sync.Mutex()
private const val VAULT_MAX_HISTORY = 3
private const val VAULT_MAX_SNAPSHOT = 2*1024*1024
private const val VAULT_MAX_ENVELOPE = 8*1024*1024
internal data class VaultVersion(val created:Long,val sources:Map<String,String>)

private fun validateVaultSources(sources:Map<String,String>){
    require(sources.isNotEmpty() && sources.size<=2000)
    var bytes=0L
    for((path,text) in sources){
        WorkspaceSafety.validatePath(path)
        require(isAiWorkspaceTextFile(path) && cleaned(text)==text)
        val size=text.toByteArray(Charsets.UTF_8).size
        require(size<=524288)
        bytes+=size+path.toByteArray(Charsets.UTF_8).size
        require(bytes<=VAULT_MAX_SNAPSHOT)
    }
}

internal fun decodeVaultHistory(rows:Map<String,String>):List<VaultVersion>{
    require(rows.size<=VAULT_MAX_HISTORY)
    return rows.map { (key,json) ->
        val created=key.toLongOrNull()?:error("Invalid backup timestamp")
        require(created>0 && json.length<=VAULT_MAX_ENVELOPE)
        val obj=JSONObject(json)
        val sources=obj.keys().asSequence().associateWith(obj::getString)
        validateVaultSources(sources)
        VaultVersion(created,sources)
    }.sortedByDescending{it.created}
}

internal fun appendVaultVersion(rows:Map<String,String>,sources:Map<String,String>,now:Long):Map<String,String>{
    validateVaultSources(sources)
    val prior=decodeVaultHistory(rows)
    if(prior.firstOrNull()?.sources==sources)return rows
    require(now>0)
    val latest=prior.firstOrNull()?.created?:0
    require(latest<Long.MAX_VALUE)
    val stamp=maxOf(now,latest+1)
    val payload=JSONObject(sources.toSortedMap()).toString()
    require(payload.toByteArray(Charsets.UTF_8).size<=VAULT_MAX_ENVELOPE)
    val next=linkedMapOf(stamp.toString() to payload)
    for(version in prior){
        if(next.size==VAULT_MAX_HISTORY)break
        val key=version.created.toString()
        val candidate=next+(key to rows.getValue(key))
        if(JSONObject(candidate).toString().toByteArray(Charsets.UTF_8).size<=VAULT_MAX_ENVELOPE)
            next[key]=rows.getValue(key)
        else break
    }
    require(JSONObject(next).toString().toByteArray(Charsets.UTF_8).size<=VAULT_MAX_ENVELOPE)
    return next
}

internal fun vaultReadAllowed(privateProject:Boolean,readEnabled:Boolean,dirty:Boolean,pending:Boolean)=privateProject&&readEnabled&&!dirty&&!pending

internal fun vaultDue(last:Long?,now:Long,minutes:Int):Boolean{
    require(minutes in setOf(15,60,1440))
    if(now<=0)return false
    // Clock moving backwards never starts a burst of backup activity.
    return last==null || (last>=0 && now>=last && now-last>=minutes*60_000L)
}

internal fun vaultVersionRestore(path:String,current:String?,selected:VaultVersion):Revision?{
    val saved=selected.sources[path]?:error("Selected backup does not contain that file")
    validateVaultSources(mapOf(path to saved))
    return if(saved==current)null else Revision(path,current,saved)
}

internal data class VaultDuplicate(val paths:List<String>,val bytesEach:Int,val candidateBytes:Long)
internal fun vaultDuplicates(sources:Map<String,String>):List<VaultDuplicate>{
    // Hash bucketing followed by exact content equality guards even against
    // improbable hash collisions. Zero-byte matches save no space.
    val groups=sources.entries.filter{it.value.isNotEmpty()}.groupBy{contentId(it.value.toByteArray(Charsets.UTF_8))}
    return groups.values.flatMap{bucket->
        bucket.groupBy{it.value}.values.filter{it.size>1}.map{matches->
            val bytes=matches.first().value.toByteArray(Charsets.UTF_8).size
            VaultDuplicate(matches.map{it.key}.sorted(),bytes,bytes.toLong()*(matches.size-1))
        }
    }.sortedWith(compareByDescending<VaultDuplicate>{it.candidateBytes}.thenBy{it.paths.first()})
}
