package com.astracode.app

import java.io.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private val combinedMagic="ASTRACB1".toByteArray(Charsets.US_ASCII)
private const val combinedPacketLimit=1024L*1024*1024+4L*1024*1024
private const val combinedChunk=64*1024
internal data class CombinedCapsule(val source:ByteArray,val packets:List<File>)

private fun combinedMac(pass:CharArray,salt:ByteArray):Mac {
    require(pass.size in 12..256&&salt.size==16)
    val spec=PBEKeySpec(pass,salt,600_000,256)
    val key=try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
    return try{Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(key,"HmacSHA256"))}}finally{key.fill(0)}
}
private fun combinedCopy(input:InputStream,out:OutputStream?,size:Long,mac:Mac,active:()->Unit){
    val buffer=ByteArray(combinedChunk)
    var left=size
    while(left>0){
        active()
        val count=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
        if(count<=0)throw EOFException("Truncated capsule component")
        mac.update(buffer,0,count)
        out?.write(buffer,0,count);left-=count
    }
}
private fun combinedHeader(salt:ByteArray,source:Int,sizes:List<Long>):ByteArray=
    ByteArrayOutputStream().also{b->DataOutputStream(b).use{d->
        d.write(combinedMagic);d.write(salt);d.writeInt(source);d.writeInt(sizes.size);sizes.forEach{d.writeLong(it)}
    }}.toByteArray()

/** The outer MAC binds the exact already-encrypted source and runtime packets
 * together. Packet formats independently authenticate their own contents.
 * Never place unencrypted project or credential records in this envelope. */
internal fun writeCombinedCapsule(out:OutputStream,source:ByteArray,packets:List<File>,pass:CharArray,active:()->Unit={}){
    require(source.size in 1..CAPSULE_LIMIT&&packets.size in 1..4)
    val sizes=packets.map{file->
        require(file.absoluteFile==file.canonicalFile&&Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))
        file.length()
    }
    require(sizes.all{it in 1..combinedPacketLimit}&&sizes.sum()<=combinedPacketLimit)
    val salt=ByteArray(16).also(SecureRandom()::nextBytes)
    val header=combinedHeader(salt,source.size,sizes)
    val mac=combinedMac(pass,salt)
    mac.update(header);out.write(header)
    combinedCopy(source.inputStream(),out,source.size.toLong(),mac,active)
    packets.zip(sizes).forEach{(file,size)->
        Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
            combinedCopy(input,out,size,mac,active)
            require(input.read()==-1){"Packet changed while writing"}
        }
    }
    out.write(mac.doFinal());out.flush()
}

/** Stage only ciphertext until the complete outer MAC and exact EOF verify.
 * Caller owns a freshly created private directory and must remove it in finally. */
internal fun readCombinedCapsule(input:InputStream,stage:File,pass:CharArray,active:()->Unit={}):CombinedCapsule{
    require(stage.isDirectory&&stage.absoluteFile==stage.canonicalFile&&stage.list()?.isEmpty()==true)
    val stream=DataInputStream(BufferedInputStream(input))
    val magic=ByteArray(8);stream.readFully(magic);require(magic.contentEquals(combinedMagic))
    val salt=ByteArray(16);stream.readFully(salt)
    val sourceSize=stream.readInt();val count=stream.readInt()
    require(sourceSize in 1..CAPSULE_LIMIT&&count in 1..4)
    val sizes=List(count){stream.readLong()}
    require(sizes.all{it in 1..combinedPacketLimit}&&sizes.sum()<=combinedPacketLimit)
    require(stage.usableSpace>sizes.sum()+64L*1024*1024){"Insufficient private staging storage"}
    val mac=combinedMac(pass,salt);mac.update(combinedHeader(salt,sourceSize,sizes))
    val source=ByteArray(sourceSize)
    var success=false
    try{
        stream.readFully(source);mac.update(source)
        val packets=sizes.mapIndexed{index,size->
            val target=File(stage,"packet-"+index)
            Files.newOutputStream(target.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{
                combinedCopy(stream,it,size,mac,active)
            }
            target
        }
        val tag=ByteArray(32);stream.readFully(tag)
        require(MessageDigest.isEqual(tag,mac.doFinal())&&stream.read()==-1){"Combined capsule authentication failed or trailing data"}
        success=true
        return CombinedCapsule(source,packets)
    }finally{if(!success)source.fill(0)}
}
