package com.astracode.app

import java.io.DataInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile

internal data class DroidArchiveEntry(val path:String,val bytes:Long,val compressedBytes:Long,val sha256:String?)
internal data class DroidDexMethod(val owner:String,val signature:String,val flags:Int)
internal data class DroidDexClass(val name:String,val source:String?,val methods:List<DroidDexMethod>)
internal data class DroidElf(val bits:Int,val littleEndian:Boolean,val machine:Int,val architecture:String,val valid:Boolean)
internal data class DroidNative(val path:String,val header:DroidElf?,val expectedAbi:String?,val matchesAbi:Boolean?)
internal data class DroidArtifact(val entries:List<DroidArchiveEntry>,val classes:List<DroidDexClass>,val native:List<DroidNative>,val warnings:List<String>,val size:Long) {
    val resources get()=entries.filter{droidResource(it.path)}
    val completeResources get()=resources.all{it.sha256!=null}
}
internal data class DroidResourceChange(val path:String,val kind:String,val oldBytes:Long?,val newBytes:Long?)
internal fun droidResource(path:String):Boolean =
    path.startsWith("res/") || path.startsWith("assets/") || path=="resources.arsc" || path=="AndroidManifest.xml" ||
        path.matches(Regex("""[^/]+/(?:res|assets)/.+""")) ||
        path.matches(Regex("""[^/]+/(?:resources\.pb|manifest/AndroidManifest\.xml)"""))

internal fun droidElf(bytes:ByteArray):DroidElf? {
    if(bytes.size<20||!bytes.copyOfRange(0,4).contentEquals(byteArrayOf(0x7f,0x45,0x4c,0x46)))return null
    val klass=bytes[4].toInt() and 255
    val order=bytes[5].toInt() and 255
    if(klass !in 1..2 || order !in 1..2)return null
    val little=order==1
    fun u16(i:Int):Int {
        val a=bytes[i].toInt() and 255
        val b=bytes[i+1].toInt() and 255
        return if(little)a+(b shl 8) else b+(a shl 8)
    }
    val machine=u16(18)
    val abi=when(machine){3->"x86";40->"armeabi-v7a";62->"x86_64";183->"arm64-v8a";243->"riscv64";else->"unknown ($machine)"}
    val bits=if(klass==1)32 else 64
    val size=if(bits==32)52 else 64
    val headerLength=if(bits==32)40 else 52
    val type=u16(16)
    val valid=bytes.size>=size && bytes[6].toInt()==1 && u16(headerLength)==size &&
        type==3 && when(machine){3,40->bits==32;62,183,243->bits==64;else->false}
    return DroidElf(bits,little,machine,abi,valid)
}
private fun droidDigest(entry:java.util.zip.ZipEntry,zip:ZipFile,check:()->Unit):String {
    val digest=MessageDigest.getInstance("SHA-256")
    val crc=java.util.zip.CRC32()
    zip.getInputStream(entry).use{input->
        val block=ByteArray(32768);var actual=0L
        while(true){
            check()
            val n=input.read(block);if(n<0)break
            actual+=n;require(actual<=entry.size){"Archive entry size mismatch"}
            digest.update(block,0,n);crc.update(block,0,n)
        }
        require(actual==entry.size){"Archive entry truncated"}
        require(entry.crc>=0&&crc.value==entry.crc){"Archive entry CRC mismatch"}
    }
    return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
/** Does not extract, install or execute APKs. Bounds decompressed bytes, DEX class and method counts. */
internal fun droidArtifact(file:File,check:()->Unit={}):DroidArtifact {
    require(file.isFile && file.length() in 1..(256L*1024*1024)){"Choose an APK/AAB up to 256 MiB"}
    preflightLocalZip(file,60000,16L*1024*1024)
    val entries=ArrayList<DroidArchiveEntry>()
    val classes=ArrayList<DroidDexClass>()
    val native=ArrayList<DroidNative>()
    val warnings=linkedSetOf<String>()
    val seen=hashSetOf<String>()
    var bytesRemaining=64L*1024*1024
    var dexRemaining=32L*1024*1024
    var methodsRemaining=24000
    ZipFile(file).use{zip->
        val iterator=zip.entries()
        var count=0
        while(iterator.hasMoreElements()){
            check()
            val e=iterator.nextElement()
            require(++count<=60000 && e.name.length in 1..1024){"Archive exceeds inventory limit"}
            require(!e.name.startsWith("/") && '\\' !in e.name && !e.name.contains('\u0000') &&
                e.name.trimEnd('/').split('/').none{it.isEmpty()||it=="."||it==".."}){"Unsafe archive path"}
            require(seen.add(e.name)){"Duplicate archive entry"}
            if(e.isDirectory)continue
            require(e.size>=0 && e.compressedSize>=0){"Unknown archive entry size"}
            val hash=if(droidResource(e.name)&&e.size<=minOf(bytesRemaining,8L*1024*1024)){
                bytesRemaining-=e.size
                droidDigest(e,zip,check)
            }else{
                if(droidResource(e.name))warnings+="Some resource bytes exceed comparison budget"
                null
            }
            entries+=DroidArchiveEntry(e.name,e.size,e.compressedSize,hash)
            if(e.name.matches(Regex("""(?:[^/]+/)?lib/[^/]+/[^/]+\.so"""))){
                if(native.size>=1024){warnings+="Native inventory capped";continue}
                val size=minOf(e.size,64L).toInt()
                val header=ByteArray(size)
                DataInputStream(zip.getInputStream(e)).use{it.readFully(header)}
                val elf=droidElf(header)
                val abi=e.name.substringBeforeLast('/').substringAfterLast('/')
                native+=DroidNative(e.name,elf,abi,elf?.let{it.valid&&it.architecture==abi})
            }
            if(!e.name.matches(Regex("""(?:[^/]+/dex/)?classes\d*\.dex""")))continue
            if(e.size !in 112L..minOf(dexRemaining,16L*1024*1024)||classes.size>=10000||methodsRemaining==0){
                warnings+="DEX index is bounded; additional classes or methods omitted"
                continue
            }
            dexRemaining-=e.size
            val buffer=ByteArray(e.size.toInt())
            DataInputStream(zip.getInputStream(e)).use{it.readFully(buffer)}
            runCatching{verifyLocalZipCrc(e,buffer);checkLocalDexBounds(buffer);DexBackedDexFile(Opcodes.getDefault(),buffer)}.getOrElse{
                warnings+="Invalid or unsupported DEX: "+e.name.take(120);null
            }?.let{dex->
                try{
                    loop@ for(clazz in dex.classes){
                        check()
                        if(classes.size>=10000||methodsRemaining<=0){warnings+="DEX index is bounded";break@loop}
                        val methods=ArrayList<DroidDexMethod>()
                        for(m in clazz.methods){
                            if(methodsRemaining<=0){warnings+="DEX method index is bounded";break}
                            val sig=m.name+"("+m.parameterTypes.joinToString("")+")"+m.returnType
                            methods+=DroidDexMethod(clazz.type.take(250),sig.take(512),m.accessFlags)
                            methodsRemaining--
                        }
                        classes+=DroidDexClass(clazz.type.take(250),clazz.sourceFile?.take(200),methods)
                    }
                }catch(e:RuntimeException){
                    if(e is java.util.concurrent.CancellationException)throw e
                    warnings+="DEX parse stopped: malformed or unsupported definitions"
                }
            }
        }
    }
    require(entries.any{it.path=="AndroidManifest.xml"||it.path=="base/manifest/AndroidManifest.xml"}){"Missing Android package manifest"}
    return DroidArtifact(entries,classes,native,warnings.toList(),file.length())
}
internal fun droidCompareResources(old:DroidArtifact,new:DroidArtifact):List<DroidResourceChange>{
    val before=old.resources.associateBy{it.path};val after=new.resources.associateBy{it.path}
    return (before.keys+after.keys).sorted().mapNotNull{path->
        val a=before[path];val b=after[path]
        val kind=when{
            a==null->"Added"
            b==null->"Removed"
            a.sha256==null||b.sha256==null->"Not compared"
            a.sha256!=b.sha256->"Changed"
            else->return@mapNotNull null
        }
        DroidResourceChange(path,kind,a?.bytes,b?.bytes)
    }
}
internal fun droidSizeReport(a:DroidArtifact):List<String>{
    val groups=a.entries.groupBy{when{
        droidResource(it.path)->"Resources and assets"
        it.path.endsWith(".dex")->"DEX"
        it.path.endsWith(".so")->"Native libraries"
        else->"Other"
    }}
    val duplicates=a.resources.filter{it.sha256!=null&&it.bytes>1024}.groupBy{it.sha256}.values.filter{it.size>1}
    return buildList{
        groups.forEach{(group,entries)->add(group+": "+entries.sumOf{it.compressedBytes}+" compressed bytes")}
        add("Largest compressed entries:")
        a.entries.sortedByDescending{it.compressedBytes}.take(20).forEach{add(it.path+" · "+it.compressedBytes)}
        duplicates.sortedByDescending{it.first().bytes}.take(12).forEach{d->
            add("Identical content candidate ("+d.first().bytes+" bytes each): "+d.take(4).joinToString{it.path}+
                "; verify references before removing anything")
        }
        if(!a.completeResources)add("Resource duplicate analysis is incomplete.")
    }
}
