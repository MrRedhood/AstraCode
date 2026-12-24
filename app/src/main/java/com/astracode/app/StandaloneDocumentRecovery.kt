package com.astracode.app

import com.astracode.filesystem.WorkspaceTextConflictException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** A single authorized document URI is not a tree: do not attempt sibling
 * creation, rename, or extra grants. Preserve an exact private recovery copy
 * before opening the provider's destructive output stream. */
internal class StandaloneDocumentRecovery(private val directory: File) {
    private fun digest()=MessageDigest.getInstance("SHA-256")
    private fun ByteArray.hex()=joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
    fun checksum(bytes:ByteArray)=digest().digest(bytes).hex()
    private fun validKey(key:String)=require(key.matches(Regex("[a-f0-9]{64}")))
    fun key(uri:String)=checksum(uri.toByteArray(Charsets.UTF_8))
    private fun root():java.nio.file.Path{
        val path=directory.toPath()
        if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)){
            check(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)){"Standalone recovery storage is not a safe directory."}
        }else Files.createDirectory(path)
        return path
    }
    private fun target(key:String,expected:String)=root().resolve("$key.$expected.original")
    private fun pendingPath(key:String):java.nio.file.Path?{
        validKey(key)
        return Files.newDirectoryStream(root(),"$key.*.original").use{entries->
            val found=entries.take(2)
            check(found.size<=1){"More than one recovery copy exists; no automatic replacement is safe."}
            found.firstOrNull()?.also{path->
                check(path.fileName.toString().matches(Regex("$key\\.[a-f0-9]{64}\\.original"))&&exists(path)){
                    "Invalid standalone recovery copy."
                }
            }
        }
    }
    private fun exists(path:java.nio.file.Path):Boolean {
        if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))return false
        check(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){"Unsafe standalone recovery entry."}
        return true
    }
    fun pending(key:String):Boolean=synchronized(lock){pendingPath(key)!=null}
    private fun streamedHash(input:InputStream,copy:OutputStream?=null):String{
        val digest=digest();val buffer=ByteArray(16*1024);var count=0L
        input.use{stream->while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Document read interrupted")
            val n=stream.read(buffer);if(n<0)break;if(n==0)continue
            count+=n; if(count>MAX_BYTES)throw IOException("Files larger than 8 MB are not supported.")
            digest.update(buffer,0,n);copy?.write(buffer,0,n)
        }}
        return digest.digest().hex()
    }
    private fun verifiedDelete(path:java.nio.file.Path,expected:String){
        if(exists(path)&&streamedHash(Files.newInputStream(path,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS))==expected)
            Files.delete(path)
        else throw IOException("The private recovery copy was changed; it has not been cleared.")
    }
    /**
     * No true CAS is offered by general document providers. Compare exact raw
     * bytes immediately before opening the output, verify read-back, and never
     * force rollback over unknown concurrent contents. A write attempt with
     * uncertain outcome retains the original private backup for explicit export.
     */
    fun save(key:String,label:String,expected:String,replacement:ByteArray,read:()->InputStream,write:()->OutputStream):String=synchronized(lock){
        validKey(key);require(expected.matches(Regex("[a-f0-9]{64}")))
        require(replacement.size.toLong()<=MAX_BYTES){"Files larger than 8 MB are not supported."}
        val original=target(key,expected)
        if(pendingPath(key)!=null)throw WorkspaceTextConflictException(label,"has an earlier unresolved recovery copy. Export the original first")
        val dir=root()
        // Orphan stages can only precede backup publication and provider
        // output. With the in-process lock no current writer owns one here.
        Files.newDirectoryStream(dir,".pending-*.tmp").use{stages->
            stages.forEach{stage->if(Files.isRegularFile(stage,LinkOption.NOFOLLOW_LINKS))Files.delete(stage)}
        }
        Files.newDirectoryStream(dir,"*.original").use{entries->
            if(entries.take(MAX_PENDING).count()>=MAX_PENDING)throw IOException("Standalone recovery storage is full; export previous recovery copies before saving.")
        }
        val temp=Files.createTempFile(dir,".pending-",".tmp")
        var published=false
        var attempted=false
        try{
            val actual=try{FileOutputStream(temp.toFile()).use{out->
                val hash=streamedHash(read(),out);out.fd.sync();hash
            }}catch(error:Exception){
                if(error is InterruptedException||error is java.util.concurrent.CancellationException)throw error
                throw WorkspaceTextConflictException(label,"could not be verified before saving",error)
            }
            if(actual!=expected)throw WorkspaceTextConflictException(label)
            if(pendingPath(key)!=null)throw WorkspaceTextConflictException(label,"has an unresolved recovery copy")
            Files.move(temp,original,StandardCopyOption.ATOMIC_MOVE)
            published=true
            // The private backup has also been independently read back.
            if(streamedHash(Files.newInputStream(original,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS))!=expected)
                throw IOException("Could not verify the private recovery copy. The document was not overwritten.")
            val finalSource=try{streamedHash(read())}catch(error:Exception){
                if(error is InterruptedException||error is java.util.concurrent.CancellationException)throw error
                throw WorkspaceTextConflictException(label,"could not be verified immediately before saving",error)
            }
            if(finalSource!=expected)throw WorkspaceTextConflictException(label,"changed during the final save check")
            val newDigest=checksum(replacement)
            attempted=true // opening a destructive output can itself truncate
            write().use{out->out.write(replacement);out.flush()}
            if(streamedHash(read())!=newDigest)
                throw IOException("The provider's saved bytes could not be verified.")
            verifiedDelete(original,expected)
            newDigest
        }catch(error:Exception){
            // Once published, the original is retained until a verified new
            // write or a user-selected verified export. No additional provider
            // read or automatic rollback is attempted after a write failure.
            if(error is InterruptedException||error is java.util.concurrent.CancellationException)throw error
            if(published){
                if(!attempted&&error is WorkspaceTextConflictException)throw error
                throw IOException(if(attempted)
                    "Save could not be verified. The original bytes are retained in a private recovery copy; export it before another save. Your draft remains open."
                    else "The external document was not overwritten; export its retained original before another save.",error)
            }
            throw error
        }finally{Files.deleteIfExists(temp)}
    }
    /** Called only for an explicitly chosen new export URI. Retain backup
     * unless the destination bytes and current backup both verify exactly. */
    fun export(key:String,readDestination:()->InputStream,writeDestination:()->OutputStream):Unit=synchronized(lock){
        val original=pendingPath(key)?:throw IOException("No original recovery copy is available.")
        val expected=original.fileName.toString().split('.')[1]
        check(streamedHash(Files.newInputStream(original,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS))==expected){
            "Private recovery bytes no longer match the original digest. The copy is retained."
        }
        val copyHash=writeDestination().use{out->
            streamedHash(Files.newInputStream(original,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS),out).also{out.flush()}
        }
        check(copyHash==expected&&streamedHash(readDestination())==expected){"Recovery export could not be verified; the private copy is retained."}
        verifiedDelete(original,expected)
    }
    companion object {
        const val MAX_BYTES=8L*1024*1024
        private const val MAX_PENDING=16
        private val lock=Any()
    }
}
