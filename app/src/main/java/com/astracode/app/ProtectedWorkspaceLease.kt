package com.astracode.app

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal const val protectedLeaseSlot="protected-lease-v1"
internal const val protectedLeaseBacklink="protected-lease-origin-v1"
internal val protectedLeaseMutex=Mutex()
private val leaseIdPattern=Regex("managed-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
internal data class ProtectedLease(val targetId:String,val name:String,val opened:Long,val expires:Long,
    val baseDigest:String,val phase:String,val sealedDigest:String=""){
    fun encode():Map<String,String>{
        require(leaseIdPattern.matches(targetId)&&name.length in 1..80&&cleaned(name)==name&&name.none(Char::isISOControl))
        require(opened>0&&expires>opened&&expires-opened<=60*60_000L)
        require(baseDigest.matches(Regex("[a-f0-9]{64}"))&&phase in setOf("RESERVED","OPEN","SEALED"))
        require(if(phase=="SEALED")sealedDigest.matches(Regex("[a-f0-9]{64}"))else sealedDigest=="")
        return mapOf("target" to targetId,"name" to name,"opened" to opened.toString(),"expires" to expires.toString(),
            "base" to baseDigest,"phase" to phase,"sealed" to sealedDigest)
    }
    companion object{
        fun decode(data:Map<String,String>):ProtectedLease?{
            if(data.isEmpty())return null
            require(data.keys==setOf("target","name","opened","expires","base","phase","sealed"))
            return ProtectedLease(data.getValue("target"),data.getValue("name"),data.getValue("opened").toLong(),
                data.getValue("expires").toLong(),data.getValue("base"),data.getValue("phase"),data.getValue("sealed")).also{it.encode()}
        }
    }
}
internal enum class ProtectedLeaseAction{UNLOCK,REVIEW,LOCK,RECOVER}
internal data class ProtectedLeaseRequest(val origin:String,val action:ProtectedLeaseAction,val name:String="",
    val reviewedDigest:String="",val minutes:Int=30)
internal data class ProtectedLeaseResult(val summary:String,val digest:String="",val lease:ProtectedLease?=null)
internal fun protectedLeaseRead(records:ProjectRecords)=ProtectedLease.decode(records.read(protectedLeaseSlot))
internal fun isProtectedLeaseWorkspace(context:Context,workspace:String):Boolean{
    return runCatching{
        val records=ProjectRecords(context,workspace)
        records.read(protectedLeaseSlot).isNotEmpty() || records.read(protectedLeaseBacklink).isNotEmpty()
    }.getOrDefault(true) // fail closed on damaged encrypted journal
}
internal fun leaseRoot(parent:File,lease:ProtectedLease):File{
    require(leaseIdPattern.matches(lease.targetId)&&parent.isDirectory&&parent.absoluteFile==parent.canonicalFile)
    val file=File(parent,lease.targetId).absoluteFile
    require(file.parentFile==parent.absoluteFile&&file.canonicalFile==file)
    return file
}
private fun leaseQuarantine(parent:File,lease:ProtectedLease):File{
    val root=File(parent,".vault-cleanup-"+lease.targetId).absoluteFile
    require(root.parentFile==parent.absoluteFile&&root.canonicalFile==root)
    return root
}
private fun strictLeaseBytes(value:String):ByteArray{
    val encoded=Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value))
    return ByteArray(encoded.remaining()).also{encoded.get(it)}
}
/** Exact read-back of every regular text file, including hidden files. No
 * exclusions are interpreted as deletions. Unknown binary/build artifacts
 * cause refusal, not data loss. */
internal fun readLeaseTree(root:File,allowEmptyDirs:Boolean=false):Map<String,String>{
    require(root.isDirectory&&root.absoluteFile==root.canonicalFile&&!Files.isSymbolicLink(root.toPath()))
    val base=root.toPath()
    val out=linkedMapOf<String,String>()
    val directories=linkedSetOf<String>()
    var total=0L
    var entries=0
    Files.walk(base).use{paths->
        paths.iterator().forEachRemaining{file->
            if(file==base)return@forEachRemaining
            require(++entries<=4000&&!Files.isSymbolicLink(file)&&file.toFile().canonicalFile==file.toFile().absoluteFile){"Working copy contains an unsupported link or too many items; preserve it and review."}
            val path=base.relativize(file).toString().replace(File.separatorChar,'/')
            if(Files.isDirectory(file,LinkOption.NOFOLLOW_LINKS)){directories+=path;return@forEachRemaining}
            require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)){"Unsupported working-copy item: $path"}
            require(protectedWorkspacePath(path)==path){"Unsupported working-copy path: $path"}
            val size=Files.size(file)
            require(size in 0..524288&&total+size<=4L*1024*1024&&out.size<2000){"Working copy exceeds encrypted text limits at $path. Export or remove generated artifacts explicitly before relocking."}
            val bytes=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS).use{input->
                val buffer=ByteArray(size.toInt())
                var n=0
                while(n<buffer.size){val count=input.read(buffer,n,buffer.size-n);require(count>0){"Working file changed"};n+=count}
                require(input.read()==-1){"Working file changed"};buffer
            }
            try{
                val decoded=try{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()}
                    catch(_:java.nio.charset.CharacterCodingException){error("Binary working-copy file at $path; export or remove it before relocking.")}
                require(decoded.none{it=='\u0000'}&&strictLeaseBytes(decoded).contentEquals(bytes)){"Non-text working-copy file at $path; no files removed."}
                total+=size;out[path]=decoded
            }finally{bytes.fill(0)}
        }
    }
    if(!allowEmptyDirs)require(directories.all{dir->out.keys.any{it.startsWith(dir+"/")}}){"Working copy contains empty directories not represented in the text vault; review and remove/export them explicitly before relocking."}
    return out.toSortedMap()
}
internal fun materializeLeaseTree(parent:File,lease:ProtectedLease,sources:Map<String,String>):File{
    val target=leaseRoot(parent,lease)
    require(!target.exists()&&sources.isNotEmpty())
    Files.createDirectory(target.toPath())
    // On failure the allocated copy remains recoverable under RESERVED;
    // no deletion of partially written user data happens here.
    for((path,text) in sources.toSortedMap()){
        protectedWorkspacePath(path)
        val output=File(target,path)
        require(output.canonicalFile==output.absoluteFile&&output.toPath().startsWith(target.toPath()))
        Files.createDirectories(output.parentFile!!.toPath())
        val bytes=strictLeaseBytes(text)
        try{Files.newOutputStream(output.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE).use{it.write(bytes)}}finally{bytes.fill(0)}
    }
    require(readLeaseTree(target)==sources)
    return target
}
internal fun describeLeaseReview(before:Map<String,String>,after:Map<String,String>,lease:ProtectedLease):String{
    val changes=sourceChanges(before,after)
    val lines=changes.take(40).joinToString("\n"){(when{it.before==null->"New";it.after==null->"Remove in vault";else->"Changed"})+" · "+it.path}
    return "Working copy "+lease.name+"\n"+after.size+" regular text files · "+changes.size+" changed paths\n"+lines+
        if(changes.size>40)"\nMore changes are included; exact content digest is bound to review." else ""
}
internal fun beginProtectedLease(context:Context,origin:String,parent:File,name:String,minutes:Int):ProtectedLease{
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==null&&records.read(protectedLeaseBacklink).isEmpty())
    require(ProtectedPreviewStore(records).read()==null){"Save or discard the encrypted protected preview before unlocking."}
    require(minutes in setOf(15,30,60))
    val files=ProtectedTextWorkspace(records).leaseSnapshot()
    require(files.isNotEmpty())
    val now=System.currentTimeMillis()
    val lease=ProtectedLease("managed-"+UUID.randomUUID().toString(),name,now,now+minutes*60_000L,sourceFingerprint(files),"RESERVED")
    records.save(protectedLeaseSlot,lease.encode())
    ProjectRecords(context,lease.targetId).save(protectedLeaseBacklink,mapOf("origin" to origin))
    materializeLeaseTree(parent,lease,files)
    return lease
}
/** Complete a RESERVED materialization only by filling missing encrypted
 * originals. Never overwrite a partial file or any intervening edit. */
internal fun recoverReservedProtectedLease(context:Context,origin:String,parent:File,lease:ProtectedLease):Boolean{
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==lease&&lease.phase=="RESERVED")
    val expected=ProtectedTextWorkspace(records).leaseSnapshot()
    require(sourceFingerprint(expected)==lease.baseDigest)
    val root=leaseRoot(parent,lease);val quarantine=leaseQuarantine(parent,lease)
    require(!(root.exists()&&quarantine.exists()))
    if(quarantine.exists())Files.move(quarantine.toPath(),root.toPath(),StandardCopyOption.ATOMIC_MOVE)
    if(!root.exists()){materializeLeaseTree(parent,lease,expected);return true}
    val current=try{readLeaseTree(root,allowEmptyDirs=true)}catch(_:Exception){return false}
    if(current.any{(path,text)->expected[path]!=text})return false
    for((path,text) in expected.filterKeys{it !in current}){
        protectedWorkspacePath(path)
        val output=File(root,path)
        require(output.canonicalFile==output.absoluteFile&&output.toPath().startsWith(root.toPath()))
        Files.createDirectories(output.parentFile!!.toPath())
        val bytes=strictLeaseBytes(text)
        try{Files.newOutputStream(output.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE).use{it.write(bytes)}}finally{bytes.fill(0)}
    }
    return readLeaseTree(root)==expected
}

internal fun markProtectedLeaseOpen(context:Context,origin:String,expected:ProtectedLease){
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==expected&&expected.phase=="RESERVED")
    records.save(protectedLeaseSlot,expected.copy(phase="OPEN").encode())
}
internal fun reviewProtectedLease(context:Context,origin:String,parent:File):ProtectedLeaseResult{
    val records=ProjectRecords(context,origin)
    val lease=protectedLeaseRead(records)?:error("No unlocked working copy.")
    require(lease.phase!="RESERVED"){"Complete or recover the reserved copy before relocking."}
    val before=ProtectedTextWorkspace(records).leaseSnapshot()
    val root=leaseRoot(parent,lease);val quarantine=leaseQuarantine(parent,lease)
    require(!(root.exists()&&quarantine.exists())){"Both working and cleanup folders exist; investigate manually. No data changed."}
    if(lease.phase=="SEALED"&&!root.exists()){
        if(quarantine.exists())verifyLeaseSubset(quarantine,before)
        return ProtectedLeaseResult("Encrypted copy is sealed. Any remaining cleanup files must match protected contents.",sourceFingerprint(before),lease)
    }
    val after=readLeaseTree(root)
    return ProtectedLeaseResult(describeLeaseReview(before,after,lease),sourceFingerprint(after),lease)
}
/** After encryption succeeds, a partial cleanup retry can delete only paths
 * still present and byte-identical to the complete sealed record. */
private fun verifyLeaseSubset(root:File,expected:Map<String,String>){
    val remaining=readLeaseTree(root,allowEmptyDirs=true)
    require(remaining.all{(path,text)->expected[path]==text}){"Cleanup folder has unexpected or changed content; preserved for manual recovery."}
}
internal fun sealProtectedLease(context:Context,origin:String,parent:File,reviewedDigest:String):ProtectedLease{
    val records=ProjectRecords(context,origin)
    val lease=protectedLeaseRead(records)?:error("No unlocked copy.")
    require(lease.phase!="RESERVED"){"Incomplete reserved copy cannot replace encrypted originals."}
    val root=leaseRoot(parent,lease);val quarantine=leaseQuarantine(parent,lease)
    require(!(root.exists()&&quarantine.exists()))
    val vault=ProtectedTextWorkspace(records)
    val before=vault.leaseSnapshot()
    if(lease.phase=="SEALED"){
        val protectedDigest=sourceFingerprint(before)
        if(protectedDigest!=lease.sealedDigest){
            // Recover process interruption after a repeat seal updated the
            // encrypted record but before the renewed SEALED journal.
            require(root.exists()&&!quarantine.exists()&&protectedDigest==reviewedDigest&&readLeaseTree(root)==before)
            val repaired=lease.copy(sealedDigest=protectedDigest)
            records.save(protectedLeaseSlot,repaired.encode());return repaired
        }
        if(!root.exists()){
            require(reviewedDigest==lease.sealedDigest)
            if(quarantine.exists())verifyLeaseSubset(quarantine,before)
            return lease
        }
        val current=readLeaseTree(root)
        require(readLeaseTree(root)==current&&sourceFingerprint(current)==reviewedDigest){"Working copy changed after review."}
        if(current==before)return lease
        // Root was not renamed/deleted yet; a fresh user-reviewed complete
        // working tree can replace the already sealed version.
        vault.replaceFromLease(lease.sealedDigest,current)
        require(vault.leaseSnapshot()==current)
        val resealed=lease.copy(sealedDigest=reviewedDigest)
        records.save(protectedLeaseSlot,resealed.encode());return resealed
    }
    require(root.exists()&&!quarantine.exists())
    val first=readLeaseTree(root)
    val second=readLeaseTree(root)
    require(first==second&&sourceFingerprint(second)==reviewedDigest){"Working copy changed after review; no files removed."}
    val base=sourceFingerprint(before)
    if(base!=reviewedDigest){
        require(base==lease.baseDigest){"Protected original changed while unlocked; review manually. No data removed."}
        vault.replaceFromLease(base,second)
    }
    require(vault.leaseSnapshot()==second)
    // If process exits after replacing but before this save, next reviewer sees
    // equal encrypted and working content and can safely finish.
    val sealed=lease.copy(phase="SEALED",sealedDigest=reviewedDigest)
    records.save(protectedLeaseSlot,sealed.encode())
    return sealed
}
internal fun cleanupSealedLease(context:Context,origin:String,parent:File,lease:ProtectedLease){
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==lease&&lease.phase=="SEALED")
    val complete=ProtectedTextWorkspace(records).leaseSnapshot()
    require(sourceFingerprint(complete)==lease.sealedDigest)
    val root=leaseRoot(parent,lease);val quarantine=leaseQuarantine(parent,lease)
    require(!(root.exists()&&quarantine.exists()))
    if(root.exists()){
        require(readLeaseTree(root)==complete){"Working data no longer matches sealed record; preserved."}
        // Rename same-filesystem private directory first. No new work should
        // enter the old working path during cleanup.
        Files.move(root.toPath(),quarantine.toPath(),StandardCopyOption.ATOMIC_MOVE)
    }
    if(quarantine.exists()){
        verifyLeaseSubset(quarantine,complete)
        val items=mutableListOf<Path>()
        Files.walk(quarantine.toPath()).use{stream->stream.forEach{items.add(it)}}
        items.sortByDescending{it.nameCount}
        for(path in items){
            if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){
                val key=quarantine.toPath().relativize(path).toString().replace(File.separatorChar,'/')
                val text=complete[key]?:error("Unexpected cleanup file")
                val expected=strictLeaseBytes(text)
                require(Files.size(path)==expected.size.toLong())
                val observed=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
                    val bytes=ByteArray(expected.size);var at=0
                    while(at<bytes.size){val n=input.read(bytes,at,bytes.size-at);require(n>0);at+=n}
                    require(input.read()==-1);bytes
                }
                try{require(observed.contentEquals(expected)){"Cleanup file changed; remaining data preserved."}}
                finally{expected.fill(0);observed.fill(0)}
            }
            require(!Files.isSymbolicLink(path))
            Files.delete(path)
        }
    }
    require(!root.exists()&&!quarantine.exists())
}
internal fun recoverCleanupProtectedLease(context:Context,origin:String,parent:File,lease:ProtectedLease):ProtectedLease{
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==lease&&lease.phase=="SEALED")
    require(sourceFingerprint(ProtectedTextWorkspace(records).leaseSnapshot())==lease.sealedDigest)
    val root=leaseRoot(parent,lease);val quarantine=leaseQuarantine(parent,lease)
    require(!root.exists()&&quarantine.exists()){"No incomplete cleanup folder to recover."}
    val reserved=lease.copy(phase="RESERVED",baseDigest=lease.sealedDigest,sealedDigest="")
    // Journal first; recoverReserved can complete the move after interruption.
    records.save(protectedLeaseSlot,reserved.encode())
    Files.move(quarantine.toPath(),root.toPath(),StandardCopyOption.ATOMIC_MOVE)
    return reserved
}
internal fun finishProtectedLease(context:Context,origin:String,parent:File,lease:ProtectedLease){
    val records=ProjectRecords(context,origin)
    require(protectedLeaseRead(records)==lease && lease.phase=="SEALED" && !leaseRoot(parent,lease).exists()&&!leaseQuarantine(parent,lease).exists())
    require(sourceFingerprint(ProtectedTextWorkspace(records).leaseSnapshot())==lease.sealedDigest)
    ProjectRecords(context,lease.targetId).save(protectedLeaseBacklink,emptyMap())
    records.save(protectedLeaseSlot,emptyMap())
}
