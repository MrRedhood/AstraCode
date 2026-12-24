package com.astracode.app

import com.astracode.app.storage.EncryptedProjectBackup
import com.astracode.app.storage.WorkspaceSafety
import java.io.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

internal data class PortableCapsule(val metadata:Map<String,String>,val encryptedSource:ByteArray)
internal const val CAPSULE_LIMIT=30*1024*1024
internal const val CAPSULE_EXTRA_LIMIT=3*1024*1024
private val capsuleMagic="ASTRACAP1".toByteArray(Charsets.US_ASCII)
private val capsuleRandom=SecureRandom()
private val capsuleFields=setOf("entry","key","history","run","workbench","rules","ui","checkpoint","mission","capsule-assets","capsule-config")
private fun capsuleCipher(mode:Int,pass:CharArray,header:ByteArray):Cipher{
    require(pass.size in 12..256)
    val salt=header.copyOfRange(capsuleMagic.size,capsuleMagic.size+16)
    val nonce=header.copyOfRange(capsuleMagic.size+16,header.size)
    val spec=PBEKeySpec(pass,salt,600_000,256)
    val key=try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
    return try{Cipher.getInstance("AES/GCM/NoPadding").apply{init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce));updateAAD(header)}}finally{key.fill(0)}
}

internal fun validateCapsuleMetadata(metadata:Map<String,String>){
    require(metadata.keys==capsuleFields && metadata["key"]!!.matches(Regex("[a-f0-9]{64}")))
    require(JSONObject(metadata).toString().toByteArray(Charsets.UTF_8).size<=6*1024*1024)
    for((key,value) in metadata)if(key!="key" && key!="capsule-assets"){
        require(cleaned(value)==value && !value.contains("-----BEGIN PRIVATE KEY-----")){"Recognized credential in archive metadata; inspect local history/settings first."}
    }
    decodeCapsuleExtras(metadata.getValue("capsule-assets"))
    val config=ContractJson(metadata.getValue("capsule-config"),200000).parse() as? Map<*,*>?:error("Invalid portable configuration")
    require(config.keys==setOf("offline-workflows","source-architecture","source-sdk"))
    require(config["source-architecture"] is String && config["source-sdk"] is String)
    val flows=config["offline-workflows"] as? Map<*,*>?:error("Invalid portable local workflows")
    require(flows.size<=12)
    flows.forEach{(name,raw)->require(name is String && raw is String && OfflineRecipe.decode(raw).name==name)}
}

internal fun sealPortableCapsule(capsule:PortableCapsule,pass:CharArray):ByteArray{
    validateCapsuleMetadata(capsule.metadata)
    val meta=JSONObject(capsule.metadata).toString().toByteArray(Charsets.UTF_8)
    require(capsule.encryptedSource.size in 1..EncryptedProjectBackup.MAX_BUNDLE_BYTES)
    require(meta.size+capsule.encryptedSource.size+64<CAPSULE_LIMIT)
    val raw=ByteBuffer.allocate(8+meta.size+capsule.encryptedSource.size)
        .putInt(meta.size).put(meta).putInt(capsule.encryptedSource.size).put(capsule.encryptedSource).array()
    val header=capsuleMagic+ByteArray(28).also(capsuleRandom::nextBytes)
    return try{header+capsuleCipher(Cipher.ENCRYPT_MODE,pass,header).doFinal(raw)}finally{raw.fill(0);meta.fill(0)}
}
internal fun openPortableCapsule(bytes:ByteArray,pass:CharArray):PortableCapsule{
    val size=capsuleMagic.size+28
    require(bytes.size in (size+24)..CAPSULE_LIMIT && bytes.copyOfRange(0,capsuleMagic.size).contentEquals(capsuleMagic))
    val header=bytes.copyOfRange(0,size)
    val raw=try{capsuleCipher(Cipher.DECRYPT_MODE,pass,header).doFinal(bytes,size,bytes.size-size)}
        catch(_:java.security.GeneralSecurityException){throw IOException("Capsule authentication failed. Check passphrase or file integrity.")}
    try{
        val data=ByteBuffer.wrap(raw)
        val metaSize=data.int
        require(metaSize in 1..6*1024*1024 && metaSize<=data.remaining()-4)
        val metaBytes=ByteArray(metaSize);data.get(metaBytes)
        val json=try{ContractJson(Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(metaBytes)).toString(),metaSize).parse() as? Map<*,*>?:error("Invalid capsule metadata")}finally{metaBytes.fill(0)}
        val meta=json.entries.associate{(key,value)->(key as? String?:error("Invalid field")) to (value as? String?:error("Invalid value"))}
        validateCapsuleMetadata(meta)
        val n=data.int
        require(n in 1..EncryptedProjectBackup.MAX_BUNDLE_BYTES && n==data.remaining())
        val bundle=ByteArray(n);data.get(bundle)
        return PortableCapsule(meta,bundle)
    }finally{raw.fill(0)}
}
internal fun readPortableCapsule(input:InputStream):ByteArray{
    val out=ByteArrayOutputStream()
    val buffer=ByteArray(32768)
    while(true){val n=input.read(buffer);if(n<0)break;require(n>0&&n<=CAPSULE_LIMIT-out.size());out.write(buffer,0,n)}
    return out.toByteArray()
}

private fun checkedCapsuleExtra(name:String,bytes:ByteArray){
    WorkspaceSafety.validatePath(name)
    require('/' !in name && name.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,119}")))
    require(!EncryptedProjectBackup.sensitiveBackupPath(name)&&bytes.size in 1..CAPSULE_EXTRA_LIMIT)
    require(name.substringAfterLast('.').lowercase() in setOf("whl","jar","aar","zip","apk","aab","xml","json","md","txt"))
    require(!EncryptedProjectBackup.sensitiveBackupBytes(name,bytes))
    if(name.substringAfterLast('.').lowercase() in setOf("whl","jar","aar","zip","apk","aab")){
        require(bytes.size>=4 && bytes[0]==80.toByte() && bytes[1]==75.toByte())
        var count=0
        var total=0L
        val seen=hashSetOf<String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use{zip->
            while(true){
                val entry=zip.nextEntry?:break
                val member=entry.name.removeSuffix("/")
                WorkspaceSafety.validatePath(member)
                require(++count<=2048 && seen.add(member) && !EncryptedProjectBackup.sensitiveBackupPath(member))
                val content=ByteArrayOutputStream()
                val b=ByteArray(16384)
                while(true){
                    val n=zip.read(b);if(n<0)break
                    require(n>0&&total+n<=16L*1024*1024&&content.size()+n<=2*1024*1024)
                    total+=n;content.write(b,0,n)
                }
                val memberBytes=content.toByteArray()
                try{require(!EncryptedProjectBackup.sensitiveBackupBytes(member,memberBytes))}finally{memberBytes.fill(0)}
                zip.closeEntry()
            }
        }
        require(count>0)
    }
}
internal fun encodeCapsuleExtras(extras:Map<String,ByteArray>):String{
    require(extras.size<=24 && extras.values.sumOf{it.size.toLong()}<=CAPSULE_EXTRA_LIMIT)
    val obj=JSONObject()
    extras.toSortedMap().forEach{(name,bytes)->
        checkedCapsuleExtra(name,bytes)
        obj.put(name,JSONObject().put("sha",contentId(bytes)).put("bytes",Base64.getEncoder().encodeToString(bytes)))
    }
    return obj.toString()
}
internal fun decodeCapsuleExtras(raw:String):Map<String,ByteArray>{
    require(raw.length<=5*1024*1024)
    val obj=ContractJson(raw,5*1024*1024).parse() as? Map<*,*>?:error("Invalid capsule artifact manifest")
    require(obj.size<=24)
    var total=0L
    return obj.entries.associate{(key,value)->
        val name=key as? String?:error("Invalid artifact path")
        val row=value as? Map<*,*>?:error("Invalid artifact record")
        require(row.keys==setOf("sha","bytes"))
        val sha=row["sha"] as? String?:error("Invalid digest")
        val encoded=row["bytes"] as? String?:error("Invalid bytes")
        require(encoded.length<=4*1024*1024)
        val bytes=Base64.getDecoder().decode(encoded)
        total+=bytes.size;require(total<=CAPSULE_EXTRA_LIMIT && contentId(bytes)==sha)
        checkedCapsuleExtra(name,bytes)
        name to bytes
    }
}
