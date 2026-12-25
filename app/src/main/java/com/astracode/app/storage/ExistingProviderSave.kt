package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceTextConflictException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * SAF cannot compare-and-set a document or conditionally delete a recovery copy.
 * Confirm the unique observed identity and exact bytes before opening the
 * target for writing, and confirm both after the write. If a write fails,
 * never write the old data back to a URI that another editor may now own.
 */
internal fun saveExistingProviderDocument(
    path:String,
    name:String,
    originalUri:String,
    backupName:String,
    backupParentPath:String,
    extension:String?,
    desiredBytes:ByteArray,
    expectedSourceSha256:String?,
    matchingChildren:(Set<String>)->List<ProviderRenameIdentity>,
    read:(String)->ByteArray,
    createBackup:()->String,
    canWrite:()->Boolean,
    write:(String,ByteArray)->Unit,
    verify:(String,ByteArray)->Unit,
    refreshUncertain:(String?)->Unit,
    recoveryRetained:(String)->Unit={},
):String {
    val backupNames=setOfNotNull(backupName,extension?.let{"$backupName.$it"})
    require(name !in backupNames){"Recovery name must differ from the original."}
    val allNames=backupNames+name
    fun recoveryPath(actual:String)=if(backupParentPath.isEmpty())actual else "$backupParentPath/$actual"
    fun exactFile(candidates:List<ProviderRenameIdentity>,names:Set<String>,uri:String,role:String):ProviderRenameIdentity{
        val actual=candidates.filter{it.name in names}.singleOrNull()
        if(actual==null||actual.uri!=uri||uri.isBlank()||actual.type!=FileEntryType.FILE)
            throw IOException("The provider did not confirm the exact $role regular document.")
        return actual
    }
    fun destination(list:List<ProviderRenameIdentity>)=exactFile(list,setOf(name),originalUri,"original")
    fun backup(list:List<ProviderRenameIdentity>,uri:String)=exactFile(list,backupNames,uri,"recovery")
    fun refused(detail:String,cause:Exception?=null):Nothing{
        if(expectedSourceSha256!=null)throw WorkspaceTextConflictException(path,detail,cause)
        throw IOException("File '$path' $detail. Reopen it before saving again.",cause)
    }
    fun cancellation(error:Exception)=error is CancellationException||error is InterruptedException
    val previous=try{
        val listing=matchingChildren(allNames)
        destination(listing)
        if(listing.any{it.name in backupNames})throw IOException("The recovery name is already occupied.")
        if(!canWrite())throw IOException("The provider no longer allows writing this file.")
        read(originalUri).also{
            destination(matchingChildren(allNames))
            if(expectedSourceSha256!=null){
                val actual=MessageDigest.getInstance("SHA-256").digest(it)
                    .joinToString(""){byte->(byte.toInt() and 255).toString(16).padStart(2,'0')}
                if(actual!=expectedSourceSha256)throw IOException("The original bytes changed.")
            }
        }
    }catch(error:Exception){
        if(cancellation(error))throw error
        refused("could not be confirmed unchanged before saving",error)
    }

    // A save of identical bytes needs no new recovery. Confirm current
    // content again before returning rather than opening a write stream.
    if(previous.contentEquals(desiredBytes)){
        try{
            verify(originalUri,previous)
            destination(matchingChildren(allNames))
        }catch(error:Exception){
            if(cancellation(error))throw error
            refused("could not be confirmed unchanged before saving",error)
        }
        return name
    }

    // Never open a newly returned URI until a strict folder listing confirms
    // its distinct identity and actual name, including valid MIME suffixes.
    var recovery:ProviderRenameIdentity?=null
    var recoveryVerified=false
    var attempted=false
    try{
        val before=matchingChildren(allNames)
        destination(before)
        if(before.any{it.name in backupNames})throw IOException("The recovery name appeared before creation.")
        val recoveryUri=createBackup()
        if(recoveryUri==originalUri)throw IOException("The provider returned the original URI for the recovery document.")
        val created=matchingChildren(allNames)
        destination(created)
        val candidate=backup(created,recoveryUri)
        recovery=candidate
        write(recoveryUri,previous)
        verify(recoveryUri,previous)
        if(backup(matchingChildren(allNames),recoveryUri)!=candidate)
            throw IOException("The recovery identity changed while verifying its bytes.")
        recoveryVerified=true

        // Reverify the saved recovery before the final read of the target.
        // A provider may still race between the final check and opening a
        // write stream; this is deliberately not an atomic CAS guarantee.
        verify(recoveryUri,previous)
        val beforeWrite=matchingChildren(allNames)
        destination(beforeWrite)
        if(backup(beforeWrite,recoveryUri)!=candidate||!canWrite())throw IOException("The recovery or original access changed.")
        verify(originalUri,previous)
        val lastCheck=matchingChildren(allNames)
        destination(lastCheck)
        if(backup(lastCheck,recoveryUri)!=candidate)throw IOException("The recovery identity changed before saving.")
        attempted=true
        write(originalUri,desiredBytes)
        val afterWrite=matchingChildren(allNames)
        destination(afterWrite)
        if(backup(afterWrite,recoveryUri)!=candidate)throw IOException("The recovery identity changed after saving.")
        verify(recoveryUri,previous)
        verify(originalUri,desiredBytes)
        val confirmed=matchingChildren(allNames)
        destination(confirmed)
        if(backup(confirmed,recoveryUri)!=candidate)throw IOException("The recovery identity changed during final verification.")
        // We cannot safely delete even an apparently verified backup by URI:
        // another process could replace it after inspection. Retain it.
        // A journal or observer failure must not turn a confirmed write
        // into an ambiguous failed save.
        runCatching{recoveryRetained(recoveryPath(candidate.name!!))}
        return name
    }catch(error:Exception){
        // No restore write, no automatic deletion, no success receipt.
        // A failed verification cannot establish current target ownership.
        var verifiedRecovery=false
        val known=recovery
        if(known!=null&&recoveryVerified&&!cancellation(error)){
            verifiedRecovery=runCatching{
                val uri=known.uri
                if(backup(matchingChildren(backupNames),uri)!=known)false
                else{
                    verify(uri,previous)
                    backup(matchingChildren(backupNames),uri)==known
                }
            }.getOrDefault(false)
        }
        val location=recoveryPath(known?.name?:backupName)
        val recoveryNote=if(verifiedRecovery)"A verified earlier copy remains at '$location'."
            else "Inspect the recovery document '$location' (the provider may append a suffix); its current contents could not be confirmed."
        // Even a failed attempt can leave a changed target or new recovery
        // document. Refresh consumers without reporting a successful save.
        runCatching{refreshUncertain(known?.name?.let(::recoveryPath))}.exceptionOrNull()?.let(error::addSuppressed)
        if(cancellation(error)){
            error.addSuppressed(IOException("Save interrupted. $recoveryNote No automatic restoration or deletion was attempted."))
            throw error
        }
        if(!attempted)refused("was not overwritten; the final save checks failed. $recoveryNote",error)
        // Editor digest-guarded saves must stop automatic retry on an
        // uncertain write, not treat it as an ordinary transient I/O error.
        if(expectedSourceSha256!=null)
            throw WorkspaceTextConflictException(path,"could not be verified after a write attempt. Inspect the current file before retrying. $recoveryNote No automatic restoration or deletion was attempted",error)
        throw IOException("Save of '$path' could not be verified. Inspect the current file before retrying. $recoveryNote No automatic restoration or deletion was attempted.",error)
    }
}
