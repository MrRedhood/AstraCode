package com.astracode.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes

internal data class LargeFileIdentity(val size:Long,val modified:Long,val fileKey:String?)
internal data class LargeFilePage(val identity:LargeFileIdentity,val start:Long,val end:Long,val text:String,val repaired:Boolean)
internal object BufferedLargeFile{
    const val PAGE_BYTES=32*1024
    private const val MAX_FILE=2L*1024*1024*1024
    fun supports(path:String)=detectSyntaxLanguage(path)!=null||LocalTextMateGrammars.match(path)!=null||
        path.substringAfterLast('.').lowercase() in setOf("txt","log","csv","tsv","out","err","md")
    private fun identity(path:java.nio.file.Path):LargeFileIdentity{
        val attrs=Files.readAttributes(path,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
        require(attrs.isRegularFile&&attrs.size() in 0..MAX_FILE){"Only regular text files up to 2 GiB are supported"}
        return LargeFileIdentity(attrs.size(),attrs.lastModifiedTime().toMillis(),attrs.fileKey()?.toString())
    }
    fun page(root:File,path:String,requested:Long,expected:LargeFileIdentity?=null):LargeFilePage{
        require(supports(path)){"Choose a recognized source or log file"}
        com.astracode.app.storage.WorkspaceSafety.validatePath(path)
        val base=root.canonicalFile
        val file=File(base,path).absoluteFile
        require(file.canonicalFile==file&&file.toPath().startsWith(base.toPath())&&file!=base){"Linked or outside-workspace path"}
        val target=file.toPath()
        val before=identity(target)
        if(expected!=null)require(expected==before){"File changed; reopen the buffered viewer"}
        require(requested in 0..before.size)
        if(requested==before.size)return LargeFilePage(before,requested,requested,"",false)
        val bytes=ByteArray(PAGE_BYTES+4)
        var count=0
        FileChannel.open(target,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{channel->
            channel.position(requested)
            val buf=ByteBuffer.wrap(bytes)
            while(buf.hasRemaining()){
                val n=channel.read(buf);if(n<0)break
                if(n==0)break
                count+=n
            }
            require(channel.size()==before.size)
        }
        require(identity(target)==before&&file.canonicalFile==file){"File changed while reading; reopen the viewer"}
        fun continuation(value:Byte)=(value.toInt() and 0xC0)==0x80
        // A manually requested byte position may fall inside a UTF-8 character.
        var from=0
        if(requested>0)while(from<minOf(3,count)&&continuation(bytes[from]))from++
        var end=minOf(count,PAGE_BYTES+from)
        if(end<count)while(end>from&&continuation(bytes[end]))end--
        require(end>from){"No complete text bytes available at this offset"}
        val content=bytes.copyOfRange(from,end)
        require(content.none{it==0.toByte()}){"Binary content is not displayed as text"}
        val strict=runCatching{content.decodeToString(throwOnInvalidSequence=true)}
        return LargeFilePage(before,requested+from,requested+end,
            strict.getOrElse{content.decodeToString()},strict.isFailure)
    }
}
