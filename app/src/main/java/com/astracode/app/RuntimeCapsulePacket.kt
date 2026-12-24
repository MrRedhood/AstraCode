package com.astracode.app

import java.io.*
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

internal enum class RuntimePacketKind{APT,WHEEL,GRADLE,SDK}
private const val RUNTIME_PACKET_CHUNK=64*1024
private const val RUNTIME_PACKET_LIMIT=1024L*1024*1024
private const val RUNTIME_PACKET_ITEM_LIMIT=512L*1024*1024
private val runtimePacketMagic="ASTRARP1".toByteArray(Charsets.US_ASCII)
private val runtimePacketName=Regex("[A-Za-z0-9][A-Za-z0-9_.+%~-]{0,199}")
private val runtimePacketSha=Regex("[a-f0-9]{64}")
private val runtimePacketAbi=Regex("[A-Za-z0-9_-]{1,40}")
internal data class RuntimePacketEntry(val name:String,val bytes:Long,val sha:String){
    init{require(runtimePacketName.matches(name)&&!name.endsWith(".key")&&bytes in 1..RUNTIME_PACKET_ITEM_LIMIT&&runtimePacketSha.matches(sha))}
}
internal data class RuntimePacketManifest(val kind:RuntimePacketKind,val abi:String,val receipt:String,val files:List<RuntimePacketEntry>){
    val total get()=files.sumOf{it.bytes}
    fun validate(){
        require(runtimePacketAbi.matches(abi)&&receipt.length<=24000&&cleaned(receipt)==receipt)
        require(files.size in 1..501&&files.map{it.name}.distinct().size==files.size&&total in 1..RUNTIME_PACKET_LIMIT)
        val list=files.associateBy{it.name}
        when(kind){
            RuntimePacketKind.APT->{
                val pack=OfflineRuntimePack.decode(receipt)
                require(list["manifest.sha256"]?.sha==pack.manifest&&files.size==pack.packages.size+1)
                require(files.filter{it.name!="manifest.sha256"}.all{it.name.endsWith(".deb")})
            }
            RuntimePacketKind.WHEEL->{
                val pack=WheelPoolReceipt.decode(receipt)
                require(list["manifest.sha256"]?.sha==pack.manifest&&files.size==pack.count+1)
                require(files.filter{it.name!="manifest.sha256"}.all{it.name.endsWith(".whl")})
            }
            RuntimePacketKind.GRADLE->{
                val identity=runtimeGradleIdentity(receipt)
                require(files.size==1&&files.single().name==identity.second+".zip"&&files.single().sha==identity.second)
            }
            RuntimePacketKind.SDK->{
                val component=runtimeSdkIdentity(receipt)
                require(files.size==1&&files.single().name==component.archiveName&&files.single().sha==component.sha)
            }
        }
    }
    fun encode():String{
        validate()
        return JSONObject().put("format","astra-runtime-packet-1").put("kind",kind.name).put("abi",abi)
            .put("receipt",receipt).put("files",JSONArray(files.map{JSONObject().put("name",it.name).put("bytes",it.bytes).put("sha",it.sha)})).toString()
    }
    companion object{
        fun decode(raw:String):RuntimePacketManifest{
            val obj=ContractJson(raw,100000).parse() as? Map<*,*>?:error("Invalid packet manifest")
            require(obj.keys==setOf("format","kind","abi","receipt","files")&&obj["format"]=="astra-runtime-packet-1")
            val entries=(obj["files"] as? List<*>?:error("Invalid packet inventory")).map{
                val row=it as? Map<*,*>?:error("Invalid file entry")
                require(row.keys==setOf("name","bytes","sha"))
                RuntimePacketEntry(row["name"] as String,(row["bytes"] as java.math.BigDecimal).longValueExact(),row["sha"] as String)
            }
            return RuntimePacketManifest(RuntimePacketKind.valueOf(obj["kind"] as String),obj["abi"] as String,obj["receipt"] as String,entries).also{it.validate()}
        }
    }
}
internal fun runtimeGradleIdentity(raw:String):Pair<String,String>{
    val obj=ContractJson(raw,1000).parse() as? Map<*,*>?:error("Invalid Gradle packet identity")
    require(obj.keys==setOf("version","sha"))
    val version=obj["version"] as String;val sha=obj["sha"] as String
    require(version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}"))&&runtimePacketSha.matches(sha))
    return version to sha
}
internal fun runtimeSdkIdentity(raw:String):PocketSdkComponent{
    val obj=ContractJson(raw,1000).parse() as? Map<*,*>?:error("Invalid SDK packet identity")
    require(obj.keys==setOf("name","sha"))
    return pocketSdkComponents.singleOrNull{it.archiveName==obj["name"]&&it.sha==obj["sha"]}?:error("SDK archive identity is not supported and pinned.")
}
internal fun runtimePacketDigest(file:File,checkActive:()->Unit={}):RuntimePacketEntry{
    require(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.absoluteFile==file.canonicalFile)
    val size=file.length();require(size in 1..RUNTIME_PACKET_ITEM_LIMIT)
    val d=MessageDigest.getInstance("SHA-256")
    var count=0L
    Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        val b=ByteArray(RUNTIME_PACKET_CHUNK)
        while(true){
            checkActive()
            val n=input.read(b);if(n<0)break
            require(n>0&&n<=size-count);d.update(b,0,n);count+=n
        }
    }
    require(count==size&&file.length()==size)
    return RuntimePacketEntry(file.name,count,d.digest().joinToString(""){"%02x".format(it)})
}
internal fun packetManifestInventory(raw:String):Map<String,String>{
    require(raw.length<=100000)
    val pairs=raw.lines().filter(String::isNotBlank).map{line->
        val match=Regex("""([a-f0-9]{64}) [ *](?:\./)?([A-Za-z0-9][A-Za-z0-9_.+%~-]{0,199})""").matchEntire(line)
            ?:error("Invalid private cache manifest line.")
        match.groupValues[2] to match.groupValues[1]
    }
    require(pairs.size in 1..500&&pairs.map{it.first}.distinct().size==pairs.size)
    return pairs.toMap()
}
internal fun verifyRuntimePacketFiles(manifest:RuntimePacketManifest,files:List<File>,checkActive:()->Unit={}){
    manifest.validate()
    require(files.map{it.name}.toSet()==manifest.files.map{it.name}.toSet()&&files.size==manifest.files.size)
    val expected=manifest.files.associateBy{it.name}
    for(file in files)require(runtimePacketDigest(file,checkActive)==expected[file.name]){"Cache file changed: "+file.name}
    if(manifest.kind in setOf(RuntimePacketKind.APT,RuntimePacketKind.WHEEL)){
        val index=files.single{it.name=="manifest.sha256"}
        require(index.length()<=100000)
        val parsed=packetManifestInventory(index.readText(Charsets.UTF_8))
        require(parsed==manifest.files.filter{it.name!="manifest.sha256"}.associate{it.name to it.sha})
    }
}
private fun runtimePacketKey(password:CharArray,header:ByteArray):ByteArray{
    require(password.size in 12..256)
    val spec=PBEKeySpec(password,header.copyOfRange(8,24),600_000,256)
    return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
}
private fun runtimePacketCipher(mode:Int,key:ByteArray,header:ByteArray,index:Int):Cipher{
    require(index>=0)
    val nonce=header.copyOfRange(24,32)+ByteBuffer.allocate(4).putInt(index).array()
    return Cipher.getInstance("AES/GCM/NoPadding").apply{
        init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(128,nonce))
        updateAAD(header);updateAAD(ByteBuffer.allocate(4).putInt(index).array())
    }
}
/** Per-chunk AES-GCM with authenticated inventory and unique nonce counter.
 * Keeps only one 64KiB packet block in memory; every expected byte/chunk,
 * digest and final EOF must verify. No plaintext archive on export. */
internal fun writeRuntimePacket(out:OutputStream,manifest:RuntimePacketManifest,files:List<File>,password:CharArray,checkActive:()->Unit={}){
    verifyRuntimePacketFiles(manifest,files,checkActive)
    val header=runtimePacketMagic+ByteArray(24).also(SecureRandom()::nextBytes)
    val key=runtimePacketKey(password,header)
    val output=DataOutputStream(BufferedOutputStream(out))
    var index=0
    fun block(raw:ByteArray,length:Int){
        checkActive()
        val encrypted=runtimePacketCipher(Cipher.ENCRYPT_MODE,key,header,index++).doFinal(raw,0,length)
        output.writeInt(encrypted.size);output.write(encrypted)
    }
    try{
        output.write(header)
        val meta=manifest.encode().toByteArray(Charsets.UTF_8)
        require(meta.size in 1..100000)
        block(meta,meta.size)
        val byName=files.associateBy{it.name}
        for(entry in manifest.files){
            val file=byName.getValue(entry.name)
            val digest=MessageDigest.getInstance("SHA-256")
            Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
                var remaining=entry.bytes
                val buffer=ByteArray(RUNTIME_PACKET_CHUNK)
                while(remaining>0){
                    val size=minOf(remaining,RUNTIME_PACKET_CHUNK.toLong()).toInt()
                    var read=0
                    while(read<size){val n=input.read(buffer,read,size-read);require(n>0);read+=n}
                    digest.update(buffer,0,size);block(buffer,size);remaining-=size
                }
                require(input.read()==-1)
            }
            require(digest.digest().joinToString(""){"%02x".format(it)}==entry.sha){"Cache changed during export."}
        }
        output.flush()
    }finally{key.fill(0)}
}
/** Optional fresh private staging directory. Passing null performs verified
 * read-back without materializing any additional plaintext copy. */
internal fun readRuntimePacket(input:InputStream,password:CharArray,stage:File?=null,checkActive:()->Unit={}):RuntimePacketManifest{
    require(stage==null||(stage.isDirectory&&stage.absoluteFile==stage.canonicalFile&&stage.list().orEmpty().isEmpty()))
    val stream=DataInputStream(BufferedInputStream(input))
    val header=ByteArray(32);stream.readFully(header)
    require(header.copyOfRange(0,8).contentEquals(runtimePacketMagic)){"Invalid runtime capsule header"}
    val key=runtimePacketKey(password,header)
    var index=0
    fun block(expected:Int?,max:Int):ByteArray{
        checkActive()
        val size=stream.readInt()
        require(size in 17..(max+16)&&(expected==null||size==expected+16))
        val encoded=ByteArray(size);stream.readFully(encoded)
        return try{runtimePacketCipher(Cipher.DECRYPT_MODE,key,header,index++).doFinal(encoded)}
        catch(_:java.security.GeneralSecurityException){throw IOException("Runtime capsule failed authentication.")}
    }
    try{
        val meta=block(null,100000)
        val raw=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(meta)).toString()
        val manifest=RuntimePacketManifest.decode(raw)
        if(stage!=null)require(stage.usableSpace>manifest.total+64L*1024*1024){"Insufficient private storage for staging packet."}
        for(entry in manifest.files){
            val digest=MessageDigest.getInstance("SHA-256")
            val target=stage?.let{File(it,entry.name).also{file->require(file.canonicalFile==file.absoluteFile)}}
            val output=target?.let{Files.newOutputStream(it.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)}
            try{
                var remaining=entry.bytes
                while(remaining>0){
                    val n=minOf(remaining,RUNTIME_PACKET_CHUNK.toLong()).toInt()
                    val plain=block(n,n);require(plain.size==n)
                    try{digest.update(plain);output?.write(plain)}finally{plain.fill(0)}
                    remaining-=n
                }
                require(digest.digest().joinToString(""){"%02x".format(it)}==entry.sha)
            }finally{output?.close()}
        }
        require(stream.read()==-1){"Unexpected trailing packet data."}
        if(stage!=null)verifyRuntimePacketFiles(manifest,stage.listFiles().orEmpty().toList(),checkActive)
        return manifest
    }finally{key.fill(0)}
}
