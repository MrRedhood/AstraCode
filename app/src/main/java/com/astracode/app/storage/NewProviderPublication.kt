package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import java.io.IOException

/** Verify a new provider document by identity as well as bytes. Providers
 * may change URI during rename or append an extension. This is deliberately
 * not an atomic no-replace guarantee: no deletion or rollback is attempted
 * when the provider cannot confirm the exact publication. */
internal fun <D> publishNewProviderDocument(
    requestedName:String,
    temporaryName:String,
    extension:String?,
    matchingChildren:(Set<String>)->List<ProviderRenameIdentity>,
    createTemporary:()->D,
    identity:(D)->String,
    writeAndVerify:(String)->Unit,
    renameTemporary:(D)->Boolean,
    verify:(String)->Unit,
    exactTargetRequired:Boolean=false,
    additionalTargetAliases:Set<String> = emptySet(),
):String {
    fun names(name:String)=setOfNotNull(name,extension?.let{"$name.$it"})
    val targets=names(requestedName)+additionalTargetAliases
    val stages=names(temporaryName)
    fun vacantTargets(){
        if(matchingChildren(targets).isNotEmpty())throw IOException("Destination appeared before publication; the existing item was kept: $requestedName")
    }
    fun exactFile(candidates:List<ProviderRenameIdentity>,allowed:Set<String>,uri:String,description:String):ProviderRenameIdentity{
        val actual=candidates.singleOrNull()
        if(actual==null||actual.name==null||actual.name !in allowed||actual.uri!=uri||uri.isBlank()||actual.type!=FileEntryType.FILE)
            throw IOException("The provider did not confirm the exact $description document.")
        return actual
    }
    vacantTargets()
    if(matchingChildren(stages).isNotEmpty())throw IOException("The temporary write name is not available.")
    try{
        val temporary=createTemporary()
        val stagedUri=identity(temporary)
        exactFile(matchingChildren(stages),stages,stagedUri,"temporary")
        writeAndVerify(stagedUri)
        exactFile(matchingChildren(stages),stages,stagedUri,"temporary")
        vacantTargets()
        if(!renameTemporary(temporary))throw IOException("The provider did not confirm publication by rename.")
        val publishedUri=identity(temporary)
        val published=exactFile(matchingChildren(targets),targets,publishedUri,"published")
        verify(publishedUri)
        if(exactFile(matchingChildren(targets),targets,publishedUri,"published")!=published)
            throw IOException("The published document changed during verification.")
        if(exactTargetRequired&&published.name!=requestedName)
            throw IOException("Provider published a different verified name: ${published.name}. The exact requested name was not created; the document was retained.")
        return published.name!!
    }catch(error:Exception){
        val note="Inspect '$requestedName' and the temporary document '$temporaryName' before retrying. No document was deleted."
        if(error is java.util.concurrent.CancellationException||error is InterruptedException){
            error.addSuppressed(IOException(note))
            throw error
        }
        throw IOException((error.message?:"Provider publication failed.")+" "+note,error)
    }
}
