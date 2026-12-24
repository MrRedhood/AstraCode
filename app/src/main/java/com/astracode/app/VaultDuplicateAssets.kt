package com.astracode.app

import com.astracode.app.storage.EncryptedProjectBackup
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

internal data class VaultDuplicateReport(val groups:List<VaultDuplicate>,val inspected:Int,val bounded:Boolean)
private data class VaultAsset(val path:Path,val relative:String,val attributes:BasicFileAttributes,val sha:String)
private val duplicateAssetExt=setOf("png","jpg","jpeg","gif","webp","wav","ogg","flac","ttf","otf","woff","woff2")
private val duplicateIgnored=setOf("build","out","dist","target","node_modules","vendor","cache","caches","tmp","temp","signing","keystore","keys","secrets","credentials","__pycache__","bin","obj")
private fun duplicateSafePath(relative:String):Boolean =
    relative.length in 1..512&&relative.none(Char::isISOControl)&&cleaned(relative)==relative&&
    relative.split('/').none{it.startsWith(".")||it.lowercase(java.util.Locale.ROOT) in duplicateIgnored}&&
    !EncryptedProjectBackup.sensitiveBackupPath(relative)&&
    relative.substringAfterLast('/').lowercase(java.util.Locale.ROOT).let{!it.contains("secret")&&!it.contains("credential")&&!it.contains("keystore")&&!it.contains("signing")&&!it.endsWith(".jks")}

private fun knownAssetHeader(ext:String,bytes:ByteArray):Boolean{
    fun starts(vararg values:Int)=bytes.size>=values.size&&values.indices.all{(bytes[it].toInt() and 255)==values[it]}
    fun ascii(at:Int,text:String)=bytes.size>=at+text.length&&text.indices.all{bytes[at+it].toInt()==text[it].code}
    return when(ext){
        "png"->starts(137,80,78,71,13,10,26,10)
        "jpg","jpeg"->starts(255,216,255)
        "gif"->ascii(0,"GIF87a")||ascii(0,"GIF89a")
        "webp"->ascii(0,"RIFF")&&ascii(8,"WEBP")
        "wav"->ascii(0,"RIFF")&&ascii(8,"WAVE")
        "ogg"->ascii(0,"OggS")
        "flac"->ascii(0,"fLaC")
        "ttf"->starts(0,1,0,0)
        "otf"->ascii(0,"OTTO")
        "woff"->ascii(0,"wOFF")
        "woff2"->ascii(0,"wOF2")
        else->false
    }
}
private fun duplicateAttrs(path:Path)=Files.readAttributes(path,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
private fun duplicateSame(a:BasicFileAttributes,b:BasicFileAttributes)=
    a.isRegularFile&&b.isRegularFile&&a.size()==b.size()&&a.lastModifiedTime()==b.lastModifiedTime()&&a.fileKey()==b.fileKey()
private fun duplicateRead(input:InputStream,buffer:ByteArray,count:Int,active:()->Unit):Boolean{
    var read=0
    while(read<count){active();val n=input.read(buffer,read,count-read);if(n<=0)return false;read+=n}
    return true
}

/** Private, bounded no-follow inspection. Eligible text gets a recognized
 * secret filter; binary assets must match a known format header. No raw
 * contents leave this function, no files edited/deleted. */
internal fun scanVaultDuplicateAssets(root:File,active:()->Unit={}):VaultDuplicateReport{
    require(root.absoluteFile==root.canonicalFile&&root.isDirectory)
    val base=root.toPath()
    var budget=128L*1024*1024
    var visited=0
    var bounded=false
    val entries=mutableListOf<VaultAsset>()
    val directories=java.util.ArrayDeque<Path>();directories.add(base)
    fun eligible(path:Path,relative:String,a:BasicFileAttributes):VaultAsset?{
        if(!a.isRegularFile||a.size() !in 1..16L*1024*1024)return null
        val text=isAiWorkspaceTextFile(relative)
        val ext=relative.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        if(!text&&ext !in duplicateAssetExt)return null
        if(text&&a.size()>524288)return null
        if(a.size()>budget){bounded=true;return null}
        budget-=a.size()
        val digest=MessageDigest.getInstance("SHA-256")
        val textBytes=if(text)ByteArray(a.size().toInt())else null
        try{
            Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
                val buffer=ByteArray(64*1024)
                var at=0L
                while(at<a.size()){
                    val n=minOf(buffer.size.toLong(),a.size()-at).toInt()
                    if(!duplicateRead(input,buffer,n,active))return null
                    if(at==0L&&!text&&!knownAssetHeader(ext,buffer.copyOf(n.coerceAtMost(16))))return null
                    textBytes?.let{buffer.copyInto(it,at.toInt(),0,n)}
                    digest.update(buffer,0,n);at+=n
                }
                if(input.read()!=-1)return null
            }
            if(textBytes!=null&&EncryptedProjectBackup.sensitiveBackupBytes(relative,textBytes))return null
            if(path.toFile().canonicalFile!=path.toFile().absoluteFile||!duplicateSame(a,duplicateAttrs(path)))return null
            return VaultAsset(path,relative,a,digest.digest().joinToString(""){"%02x".format(it)})
        }finally{textBytes?.fill(0)}
    }
    outer@while(directories.isNotEmpty()){
        val dir=directories.removeFirst()
        if(dir.toFile().canonicalFile!=dir.toFile().absoluteFile||!duplicateAttrs(dir).isDirectory)continue
        Files.newDirectoryStream(dir).use{stream->
            for(path in stream){
                active()
                if(++visited>5000||entries.size>=400||budget<=0){bounded=true;break}
                val relative=base.relativize(path).toString().replace(File.separatorChar,'/')
                if(!duplicateSafePath(relative)||path.toFile().canonicalFile!=path.toFile().absoluteFile)continue
                val a=try{duplicateAttrs(path)}catch(_:java.io.IOException){continue}
                if(a.isDirectory&&!a.isSymbolicLink){if(path.nameCount-base.nameCount<=16)directories.add(path)else bounded=true;continue}
                if(a.isSymbolicLink)continue
                val candidate=try{eligible(path,relative,a)}catch(_:java.io.IOException){null}
                if(candidate!=null)entries.add(candidate)
            }
        }
        if(visited>5000||entries.size>=400||budget<=0)break@outer
    }
    fun exact(a:VaultAsset,b:VaultAsset):Boolean{
        if(a.attributes.size()!=b.attributes.size())return false
        if(a.attributes.size()*2>budget){bounded=true;return false}
        budget-=a.attributes.size()*2
        fun stable(x:VaultAsset)=x.path.toFile().canonicalFile==x.path.toFile().absoluteFile&&duplicateSame(x.attributes,duplicateAttrs(x.path))
        if(!stable(a)||!stable(b))return false
        val left=ByteArray(64*1024);val right=ByteArray(64*1024)
        val hash=MessageDigest.getInstance("SHA-256")
        val same=Files.newInputStream(a.path,LinkOption.NOFOLLOW_LINKS).use{ai->
            Files.newInputStream(b.path,LinkOption.NOFOLLOW_LINKS).use{bi->
                var remaining=a.attributes.size()
                while(remaining>0){
                    val n=minOf(remaining,left.size.toLong()).toInt()
                    if(!duplicateRead(ai,left,n,active)||!duplicateRead(bi,right,n,active))return false
                    for(i in 0 until n)if(left[i]!=right[i])return false
                    hash.update(left,0,n);remaining-=n
                }
                ai.read()==-1&&bi.read()==-1
            }
        }
        return same&&hash.digest().joinToString(""){"%02x".format(it)}==a.sha&&stable(a)&&stable(b)
    }
    val groups=entries.groupBy{it.attributes.size() to it.sha}.values.flatMap{bucket->
        val unmatched=bucket.sortedBy{it.relative}.toMutableList()
        val matches=mutableListOf<VaultDuplicate>()
        while(unmatched.size>1){
            val first=unmatched.removeAt(0)
            val equal=unmatched.filter{other->try{exact(first,other)}catch(_:java.io.IOException){false}}
            if(equal.isNotEmpty()){
                unmatched.removeAll(equal.toSet())
                val paths=(listOf(first)+equal).map{it.relative}.sorted()
                matches+=VaultDuplicate(paths,first.attributes.size().toInt(),first.attributes.size()*equal.size)
            }
        }
        matches
    }.sortedByDescending{it.candidateBytes}
    return VaultDuplicateReport(groups,entries.size,bounded)
}
