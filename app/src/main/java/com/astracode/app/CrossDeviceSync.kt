package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val syncMetaLimits=mapOf("settings:architecture" to 600,"settings:coding" to 600,"settings:testing" to 600,
    "settings:quality" to 5000,"progress:goal" to 6000,"progress:build" to 1800,"progress:tests" to 1800,"progress:notes" to 5000,"progress:phase" to 200)
internal fun syncPairName(raw:String):String=raw.also{require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,31}")))}
internal fun syncItemKey(key:String):String{
    if(key in syncMetaLimits)return key
    if(key.startsWith("asset:")){syncAssetPath(key.removePrefix("asset:"));return key}
    require(key.startsWith("source:") && isAiWorkspaceTextFile(remoteDevPath(key.removePrefix("source:"))))
    return key
}
internal fun syncHash(value:String)=cacheDigest(value.byteInputStream())
internal fun syncHashes(values:Map<String,String>)=values.mapValues{syncHash(it.value)}
internal fun syncBaselineId(hashes:Map<String,String>)=sourceFingerprint(hashes)
internal data class CrossDeviceSyncPacket(val pair:String,val base:Map<String,String>,val current:Map<String,String>,val assetsIncluded:Boolean=false,val removedAssets:Set<String> = emptySet(),val sourceRemovalsDeclared:Boolean=false,val removedSources:Set<String> = emptySet()){
    fun validate(){
        syncPairName(pair);require(base.size in 1..2030 && current.size in 1..2030 && syncMetaLimits.keys.all{it in current})
        require(assetsIncluded || (base.keys+current.keys).none{it.startsWith("asset:")})
        require(removedSources.size<=2000 && (sourceRemovalsDeclared || removedSources.isEmpty()) && removedSources.all{it.startsWith("source:") && it in base && it !in current})
        require(removedAssets.size<=16 && (assetsIncluded || removedAssets.isEmpty()) && removedAssets.all{it.startsWith("asset:") && it in base && it !in current})
        require(current.keys.count{it.startsWith("asset:")}<=16 && base.keys.count{it.startsWith("asset:")}<=16)
        base.forEach{(key,hash)->syncItemKey(key);require(hash.matches(Regex("[a-f0-9]{64}")))}
        require(current.values.sumOf{it.toByteArray().size.toLong()}<=2L*1024*1024)
        current.forEach{(key,value)->
            syncItemKey(key)
            if(key.startsWith("asset:"))syncAssetBytes(key.removePrefix("asset:"),value)
            else{
                require(cleaned(value)==value && value.toByteArray().size<=524288)
                syncMetaLimits[key]?.let{limit->require(value.length<=limit && ExternalInstructionGuard.detect(value).isEmpty())}
            }
        }
    }
    fun encode():ByteArray{validate();return JSONObject().put("format",if(sourceRemovalsDeclared)"astra-sync-v3" else if(assetsIncluded)"astra-sync-v2" else "astra-sync-v1").put("pair",pair).put("base",JSONObject(base)).put("current",JSONObject(current)).apply{if(assetsIncluded || sourceRemovalsDeclared)put("removedAssets",org.json.JSONArray(removedAssets.sorted()));if(sourceRemovalsDeclared){put("assetsIncluded",assetsIncluded);put("removedSources",org.json.JSONArray(removedSources.sorted()))}}.toString().toByteArray().also{require(it.size<=4*1024*1024)}}
    companion object{
        fun decode(bytes:ByteArray):CrossDeviceSyncPacket{
            require(bytes.size in 1..4*1024*1024)
            val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            val doc=ContractJson(raw,maxChars=4*1024*1024).parse() as? Map<*,*> ?:error("Invalid sync packet.")
            val format=doc["format"] as? String ?:error("Invalid sync format.")
            require(format in setOf("astra-sync-v1","astra-sync-v2","astra-sync-v3"))
            val v2=format=="astra-sync-v2";val v3=format=="astra-sync-v3"
            val requiredKeys=setOf("format","pair","base","current")+(if(v3)setOf("removedAssets","assetsIncluded","removedSources") else if(v2)setOf("removedAssets") else emptySet())
            require(doc.keys==requiredKeys)
            fun map(name:String):Map<String,String>{
                val obj=doc[name] as? Map<*,*> ?:error("Invalid sync map.")
                require(obj.size<=2030)
                return obj.entries.associate{(key,value)->(key as? String ?:error("Invalid sync key.")) to (value as? String ?:error("Invalid sync value."))}
            }
            fun deleted(key:String,limit:Int):Set<String>{
                val rows=doc[key] as? List<*> ?:error("Invalid removal list.")
                require(rows.size<=limit)
                return rows.map{it as? String ?:error("Invalid removed path.")}.also{require(it.distinct().size==it.size)}.toSet()
            }
            val assetMode=if(v3)doc["assetsIncluded"] as? Boolean ?:error("Invalid asset mode.") else v2
            return CrossDeviceSyncPacket(doc["pair"] as? String ?:error("Invalid pair."),map("base"),map("current"),assetMode,if(v2||v3)deleted("removedAssets",16) else emptySet(),v3,if(v3)deleted("removedSources",2000) else emptySet()).also{it.validate()}
        }
    }
}
internal enum class SyncDecision{KEEP_LOCAL,TAKE_REMOTE,CONFLICT}
internal data class SyncDifference(val key:String,val local:String?,val remote:String?,val decision:SyncDecision)
internal fun crossDeviceSyncDiff(local:Map<String,String>,localBase:Map<String,String>,packet:CrossDeviceSyncPacket):List<SyncDifference>{
    packet.validate()
    val current=packet.current
    return (local.keys+current.keys+localBase.keys+packet.base.keys).sorted().mapNotNull{key->
        syncItemKey(key)
        if(key.startsWith("asset:") && !packet.assetsIncluded)return@mapNotNull null
        val l=local[key];val r=current[key]
        if(l==r)return@mapNotNull null
        val a=localBase[key];val b=packet.base[key]
        val lh=l?.let(::syncHash);val rh=r?.let(::syncHash)
        val decision=when{
            key.startsWith("asset:") && r==null && key !in packet.removedAssets->SyncDecision.KEEP_LOCAL
            key.startsWith("source:") && r==null && key !in packet.removedSources->SyncDecision.KEEP_LOCAL
            a!=b->SyncDecision.CONFLICT
            rh==b->SyncDecision.KEEP_LOCAL
            lh==a->SyncDecision.TAKE_REMOTE
            else->SyncDecision.CONFLICT
        }
        SyncDifference(key,l,r,decision)
    }
}
private val syncRandom=SecureRandom()
private fun syncCipher(invite:ProjectTransferInvite,nonce:ByteArray,iv:ByteArray,mode:Int):Cipher{
    val key=invite.proof("cross-device-sync-v1",nonce)
    return try{Cipher.getInstance("AES/GCM/NoPadding").apply{
        init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv));updateAAD("ASTRA-SYNC-V1".toByteArray());updateAAD(nonce)
    }}finally{key.fill(0)}
}
internal fun sealCrossDeviceSync(invite:ProjectTransferInvite,packet:CrossDeviceSyncPacket):ByteArray{
    val nonce=ByteArray(32).also(syncRandom::nextBytes);val iv=ByteArray(12).also(syncRandom::nextBytes);val plain=packet.encode()
    return try{nonce+iv+syncCipher(invite,nonce,iv,Cipher.ENCRYPT_MODE).doFinal(plain)}finally{plain.fill(0)}
}
internal fun openCrossDeviceSync(invite:ProjectTransferInvite,bytes:ByteArray):CrossDeviceSyncPacket{
    require(bytes.size in 61..4*1024*1024+60)
    val nonce=bytes.copyOfRange(0,32);val iv=bytes.copyOfRange(32,44)
    val plain=syncCipher(invite,nonce,iv,Cipher.DECRYPT_MODE).doFinal(bytes,44,bytes.size-44)
    return try{CrossDeviceSyncPacket.decode(plain)}finally{plain.fill(0)}
}
internal fun crossSyncInvite(invite:ProjectTransferInvite)=invite.encode().replaceFirst("astra-p2p-1:","astra-sync-1:")
internal fun parseCrossSyncInvite(raw:String,allowLoopback:Boolean=false):ProjectTransferInvite{
    require(raw.startsWith("astra-sync-1:"));return ProjectTransferInvite.parse(raw.replaceFirst("astra-sync-1:","astra-p2p-1:"),allowLoopback)
}
internal suspend fun DevelopmentRun.crossSyncSnapshot(includeAssets:Boolean=false):Map<String,String>{
    check(!dirty() && !pending)
    val rules=withContext(Dispatchers.IO){ProjectAiRuleMemory(app,workspace).read()}
    val source=withContext(Dispatchers.IO){projectSources(storage).filterKeys{runCatching{remoteDevPath(it)}.isSuccess && it !in setOf("astra-build-receipt.json","astra-build-provenance.dsse.json")}}
    val assets=if(includeAssets)withContext(Dispatchers.IO){syncAssetInventory(storage)} else emptyMap()
    val snapshot=source.mapKeys{"source:"+it.key}+assets+mapOf("settings:architecture" to rules.architecture,"settings:coding" to rules.coding,"settings:testing" to rules.testing,
        "settings:quality" to benchSettings["rules"].orEmpty(),"progress:goal" to goal,"progress:build" to build,"progress:tests" to tests,"progress:notes" to notes,
        "progress:phase" to (mission?.phase?.title ?: withContext(Dispatchers.IO){records.read("cross-sync-history")["phase"]} ?: "Draft"))
    CrossDeviceSyncPacket("validate",syncHashes(snapshot),snapshot,includeAssets).validate()
    return snapshot
}
/** Positive missing-path evidence only. Files.exists(false) alone also means inaccessible or indeterminate. */
internal fun confirmedPrivateSyncAbsence(storage:com.astracode.filesystem.WorkspaceStorage,path:String):Boolean{
    if(storage !is com.astracode.filesystem.FileManagementSystem)return false
    return try{
        val safe=remoteDevPath(path)
        val target=storage.rootDirectory.resolve(safe).normalize()
        require(target.startsWith(storage.rootDirectory))
        if(storage.exists(safe))false
        else java.nio.file.Files.notExists(target,java.nio.file.LinkOption.NOFOLLOW_LINKS) && !storage.exists(safe)
    }catch(_:SecurityException){false}catch(_:java.io.IOException){false}
}
internal fun confirmedSyncSourceRemovals(storage:com.astracode.filesystem.WorkspaceStorage,base:Map<String,String>,snapshot:Map<String,String>):Set<String>{
    if(storage !is com.astracode.filesystem.FileManagementSystem)return emptySet()
    return base.keys.filter{it.startsWith("source:") && it !in snapshot && confirmedPrivateSyncAbsence(storage,it.removePrefix("source:"))}.toSet()
}
internal suspend fun DevelopmentRun.syncRemovedSources(base:Map<String,String>,snapshot:Map<String,String>):Set<String> = withContext(Dispatchers.IO){confirmedSyncSourceRemovals(storage,base,snapshot)}
internal suspend fun DevelopmentRun.syncRemovedAssets(base:Map<String,String>,snapshot:Map<String,String>):Set<String> = withContext(Dispatchers.IO){
    if(storage !is com.astracode.filesystem.FileManagementSystem)emptySet() else base.keys.filter{it.startsWith("asset:") && it !in snapshot && confirmedPrivateSyncAbsence(storage,syncAssetPath(it.removePrefix("asset:")))}.toSet()
}
internal suspend fun DevelopmentRun.syncBase(pair:String):Map<String,String> = withContext(Dispatchers.IO){records.read("cross-sync-"+syncPairName(pair))}
internal suspend fun DevelopmentRun.saveSyncBase(pair:String,snapshot:Map<String,String>):String{
    val hashes=syncHashes(snapshot)
    withContext(Dispatchers.IO){records.save("cross-sync-"+syncPairName(pair),hashes)}
    return syncBaselineId(hashes)
}
internal suspend fun DevelopmentRun.applyCrossSyncSources(changes:List<SyncDifference>,confirmedRemovals:Set<String> = emptySet()){
    require(ChatTool.READ in enabled())
    require(changes.size in 1..20 && changes.all{it.key.startsWith("source:") && (it.remote!=null || it.key in confirmedRemovals)}){"Missing source entries are not inferred deletions."}
    val revisions=changes.map{row->
        val path=remoteDevPath(row.key.removePrefix("source:"))
        require((if(row.local==null)ChatTool.CREATE else if(row.remote==null)ChatTool.DELETE else ChatTool.WRITE) in enabled())
        Revision(path,row.local,row.remote)
    }
    val current=withContext(Dispatchers.IO){revisions.associate{it.path to projectText(storage,it.path)}}
    require(revisions.all{current[it.path]==it.before}){"Current source changed; refresh reconciliation."}
    check(gate.review("Apply selected cross-device source changes?",revisions.joinToString("\n\n"){it.path+" · before "+(it.before?.let(::syncHash)?:"absent")+" · after "+(it.after?.let(::syncHash)?:"absent")+"\n"+it.diff().take(1800)}+"\nDiff excerpts; complete selected contents are inspectable in the reconciliation preview. Only selected reviewed source changes; settings/progress separate.","Apply source"))
    checkpoint();applyBatch(revisions,true)
}
internal suspend fun DevelopmentRun.applyCrossSyncMetadata(changes:List<SyncDifference>){
    require(ChatTool.READ in enabled())
    require(changes.isNotEmpty()&&changes.all{it.key in syncMetaLimits && it.remote!=null})
    check(mission==null && !dirty() && !pending){"Finish or clear local mission and save drafts before importing settings/progress."}
    val current=crossSyncSnapshot()
    require(changes.all{current[it.key]==it.local}){"Local settings or progress changed; refresh reconciliation."}
    val values=changes.associate{it.key to requireNotNull(it.remote)}
    check(gate.review("Stage selected peer settings and progress?",changes.joinToString("\n\n"){it.key+"\nLocal: "+it.local+"\nIncoming: "+it.remote}+
        "\nNever inherits model accounts, permissions, protected paths or execution status. Changed AI rules sharing is switched off until reapproved locally. New commands are drafts, no execution.","Stage selected fields"))
    require(ChatTool.READ in enabled())
    val afterReview=crossSyncSnapshot()
    require(changes.all{afterReview[it.key]==it.local}){"Local metadata changed while reviewing; refresh reconciliation."}
    val memory=ProjectAiRuleMemory(app,workspace)
    if(values.keys.any{it in setOf("settings:architecture","settings:coding","settings:testing")}){
        withContext(Dispatchers.IO){
            val old=memory.read()
            memory.save(old.copy(architecture=values["settings:architecture"]?:old.architecture,coding=values["settings:coding"]?:old.coding,testing=values["settings:testing"]?:old.testing,share=false))
        }
    }
    values["settings:quality"]?.let{configureBench(mapOf("rules" to it))}
    values["progress:goal"]?.let{goal=it};values["progress:build"]?.let{build=it};values["progress:tests"]?.let{tests=it};values["progress:notes"]?.let{notes=it}
    values["progress:phase"]?.let{withContext(Dispatchers.IO){records.save("cross-sync-history",mapOf("phase" to it))}}
    persist(false)
}
