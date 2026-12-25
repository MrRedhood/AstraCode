package com.astracode.app

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

private const val toolDownloadLimit=384L*1024*1024
// Keep space for recovery metadata and unrelated app writes. This is a download
// margin on the actual cache volume, not a promise of enough extraction space.
internal const val toolArchiveSpaceReserve=8L*1024*1024
private const val toolArchiveSpaceInterval=1024L*1024
internal class ToolArchiveSpaceException(val availableBytes:Long,val requiredBytes:Long):
    IOException("Insufficient cache storage: need ${requiredBytes/1024} KiB free including the 8 MiB safety margin; measured ${availableBytes/1024} KiB available. Free space and resume. SDK extraction requires additional space.")
private fun checkToolArchiveSpace(parent:File,remaining:Long,usableBytes:(File)->Long){
    require(remaining in 0..toolDownloadLimit)
    val available=usableBytes(parent).coerceAtLeast(0)
    val required=remaining+toolArchiveSpaceReserve
    if(available<required)throw ToolArchiveSpaceException(available,required)
}
private fun noFollowFile(file:File){
    require(file.absoluteFile==file.canonicalFile&&!Files.isSymbolicLink(file.toPath())&&
        (!file.exists()||file.isFile)){"Tool cache path redirects."}
}
private fun toolDownloadInterrupted(){
    if(Thread.currentThread().isInterrupted)throw InterruptedException("Download paused or cancelled")
}
private fun archiveDigest(file:File):String{
    val digest=MessageDigest.getInstance("SHA-256")
    Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        val bytes=ByteArray(64*1024)
        var total=0L
        while(true){
            toolDownloadInterrupted()
            val n=input.read(bytes)
            if(n<0)break
            if(n>0){
                require(n.toLong()<=toolDownloadLimit-total){"Archive changed or exceeded its bound during verification."}
                total+=n;digest.update(bytes,0,n)
            }
        }
    }
    return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
private fun strongToolTag(raw:String?):String?=raw?.takeIf{
    it.length in 2..256&&it.startsWith('"')&&it.endsWith('"')&&
        it.substring(1,it.length-1).all{ch->ch.code in 0x21..0x7e&&ch!='"'&&ch!='\\'}
}

internal data class ToolContentRange(val start:Long,val end:Long,val total:Long)
internal fun parseToolContentRange(raw:String?):ToolContentRange?{
    val match=Regex("bytes ([0-9]{1,12})-([0-9]{1,12})/([0-9]{1,12})").matchEntire(raw?:return null)?:return null
    val(start,end,total)=match.groupValues.drop(1).map{it.toLong()}
    return if(start<=end&&end<total&&total in 1..toolDownloadLimit) ToolContentRange(start,end,total) else null
}

/**
 * The application supplies a known official SDK URL and pinned digest. The HTTP function is injectable
 * only for the private JVM fixture; production uses AstraOfflineNetwork.openHttp/closeHttp.
 * Retain only private .astra-part bytes; resume requires the same strong validator and exact byte range.
 * Never publish an archive until its pinned SHA-256 matches, even when a server reports 100%.
 */
internal fun downloadPinnedToolArchive(
    target:File,expectedSha:String,url:URL,
    open:(URL)->HttpURLConnection,close:(HttpURLConnection)->Unit,
    observe:(ToolTransferProgress)->Unit,usableBytes:(File)->Long={it.usableSpace}
):File{
    require(expectedSha.matches(Regex("[a-f0-9]{64}")))
    val parent=requireNotNull(target.parentFile)
    require(parent.isDirectory&&parent.absoluteFile==parent.canonicalFile)
    require(target.name.matches(Regex("[A-Za-z0-9_.-]{1,100}\\.zip")))
    val part=File(parent,target.name+".astra-part")
    val validator=File(parent,target.name+".astra-etag")
    val lock=File(parent,target.name+".astra-lock")
    listOf(target,part,validator,lock).forEach(::noFollowFile)
    FileChannel.open(lock.toPath(),StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{channel->
        val held=channel.tryLock()?:error("This SDK archive is already being downloaded.")
        held.use{
            fun verified(file:File)=file.isFile&&file.length() in 1..toolDownloadLimit&&archiveDigest(file)==expectedSha
            fun publish():File{
                toolDownloadInterrupted();listOf(target,part,validator).forEach(::noFollowFile)
                check(verified(part)){"Downloaded archive SHA-256 mismatch."}
                toolDownloadInterrupted()
                Files.move(part.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                validator.delete()
                observe(ToolTransferProgress(100.0,target.length(),target.length()))
                return target
            }
            if(verified(target)){
                observe(ToolTransferProgress(100.0,target.length(),target.length()));return target
            }
            // A process may have stopped after the last byte but before promotion.
            if(verified(part))return publish()
            var retryFresh=false
            repeat(2){
                toolDownloadInterrupted()
                listOf(target,part,validator).forEach(::noFollowFile)
                val tag=if(!retryFresh&&validator.isFile&&validator.length() in 2..256)
                    Files.newInputStream(validator.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
                        val bounded=ByteArray(257)
                        var n=0
                        while(n<bounded.size){val read=input.read(bounded,n,bounded.size-n);if(read<=0)break;n+=read}
                        if(n in 2..256)strongToolTag(String(bounded,0,n,Charsets.US_ASCII)) else null
                    } else null
                val offset=part.length().takeIf{tag!=null&&it in 1 until toolDownloadLimit}?:0L
                if(offset==0L){
                    check(!part.exists()||part.delete()){"Could not reset the private partial archive."}
                    check(!validator.exists()||validator.delete()){"Could not reset the private archive validator."}
                }
                val connection=open(url)
                try{
                    connection.instanceFollowRedirects=false
                    connection.connectTimeout=15_000
                    connection.readTimeout=5_000
                    connection.setRequestProperty("Accept-Encoding","identity")
                    if(offset>0L){
                        connection.setRequestProperty("Range","bytes=$offset-")
                        connection.setRequestProperty("If-Range",requireNotNull(tag))
                    }
                    val status=connection.responseCode
                    val responseTag=strongToolTag(connection.getHeaderField("ETag"))
                    val contentEncoding=connection.getHeaderField("Content-Encoding")
                    require(contentEncoding.isNullOrBlank()||contentEncoding.equals("identity",true)){
                        "Unexpected encoding for the pinned SDK archive."
                    }
                    val responseLength=connection.getHeaderField("Content-Length")?.toLongOrNull()
                    require(responseLength==null||responseLength in 0..toolDownloadLimit){"Archive length exceeds the download bound."}
                    val range=parseToolContentRange(connection.getHeaderField("Content-Range"))
                    val resume=status==206&&offset>0&&responseTag==tag&&range!=null&&range.start==offset&&
                        range.end==range.total-1&&(responseLength==null||responseLength==range.total-offset)
                    // A changed validator, range mismatch or rejected range requires a fresh response.
                    // A full 200 response after If-Range already is that fresh representation.
                    if(offset>0&&status!=200&&!resume){
                        require(status in setOf(206,416)){"SDK server returned HTTP $status"}
                        retryFresh=true
                        return@repeat
                    }
                    require(status==200||resume){"SDK server returned HTTP $status"}
                    if(status==200)require(connection.getHeaderField("Content-Range")==null){"Unexpected partial archive response."}
                    val total=if(resume)range!!.total else responseLength
                    val start=if(resume)offset else 0L
                    if(!resume){check(!part.exists()||part.delete()){"Could not restart partial archive."}}
                    // For a resumed response require only bytes not yet present.
                    // Unknown-size responses still need a margin plus one buffer.
                    // Don't touch a valid resumable partial/validator on low space.
                    checkToolArchiveSpace(parent,total?.minus(start)?:64L*1024,usableBytes)
                    if(responseTag!=null){
                        // No external path or URL is stored; the sidecar is tied to the fixed target filename.
                        noFollowFile(validator)
                        Files.newOutputStream(validator.toPath(),StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{it.write(responseTag.toByteArray(Charsets.US_ASCII))}
                    }else check(!validator.exists()||validator.delete())
                    val opts=if(resume)arrayOf<java.nio.file.OpenOption>(StandardOpenOption.WRITE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS)
                        else arrayOf<java.nio.file.OpenOption>(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)
                    var received=start
                    var nextSpaceCheck=start+toolArchiveSpaceInterval
                    fun report(){observe(ToolTransferProgress(total?.takeIf{it>0}?.let{received.toDouble()*100.0/it},received,total))}
                    report()
                    connection.inputStream.use{input->
                        Files.newOutputStream(part.toPath(),*opts).use{output->
                            val bytes=ByteArray(64*1024)
                            while(true){
                                toolDownloadInterrupted()
                                val n=input.read(bytes)
                                if(n<0)break
                                if(n==0)continue
                                require(n.toLong()<=toolDownloadLimit-received&&(total==null||n.toLong()<=total-received)){
                                    "SDK response exceeded its declared or allowed length."
                                }
                                if(total==null||received>=nextSpaceCheck){
                                    checkToolArchiveSpace(parent,total?.minus(received)?:n.toLong(),usableBytes)
                                    nextSpaceCheck=received+toolArchiveSpaceInterval
                                }
                                output.write(bytes,0,n)
                                received+=n
                                report()
                            }
                        }
                    }
                    require(received>0&&(total==null||received==total)){"SDK response ended before its declared length."}
                    if(!verified(part)){
                        check(part.delete());validator.delete()
                        throw IOException("Downloaded archive SHA-256 mismatch; discarded untrusted partial bytes.")
                    }
                    return publish()
                }finally{close(connection)}
            }
            error("Server did not provide a compatible archive response.")
        }
    }
}
