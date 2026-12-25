package com.astracode.app

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.zip.ZipFile
import java.util.zip.CRC32

internal data class PocketGradleDistribution(val version:String,val home:File,val source:String)
private val pocketVersionPattern=Regex("[0-9]+(?:\\.[0-9]+){1,2}")
private const val pocketArchiveLimit=384L*1024*1024
private const val pocketExpandedLimit=900L*1024*1024
private fun requireLocalToolSpace(volume:File,payload:Long,operation:String,usableBytes:(File)->Long={it.usableSpace}){
    require(payload in 0..pocketExpandedLimit)
    val required=payload+toolArchiveSpaceReserve
    val available=usableBytes(volume).coerceAtLeast(0)
    require(available>=required){
        "Insufficient storage for $operation: needs ${required/1024} KiB free including an 8 MiB margin; measured ${available/1024} KiB available. Free space and retry."
    }
}
internal data class PocketSdkComponent(val archiveName:String,val sha:String,val prefix:String,val destination:String,val proof:String)
internal val pocketSdkComponents=listOf(
    PocketSdkComponent("platform-36_r02.zip","37607369a28c5b640b3a7998868d45898ebcb777565a0e85f9acf36f29631d2e","android-36","platforms/android-36","android.jar"),
    PocketSdkComponent("build-tools_r36_linux.zip","5d9ac77fb6ff43d9da518a337b4fcf8f9097113df531d99ccefe80ef7ce8250b","android-16","build-tools/36.0.0","lib/d8.jar")
)
internal fun pocketPrivateDirectory(root:File,relative:String,create:Boolean):File{
    require(root.isDirectory&&root.canonicalFile==root.absoluteFile)
    require(relative.split('/').all{it.matches(Regex("[A-Za-z0-9_.-]{1,120}"))&&it !in setOf(".","..")})
    var current=root
    for(part in relative.split('/')){
        val next=File(current,part)
        require(!Files.isSymbolicLink(next.toPath())&&next.canonicalFile==next.absoluteFile){"Local tool path redirects."}
        if(!next.exists()&&create)require(next.mkdir()){"Could not create private tool directory."}
        if(next.exists())require(next.isDirectory)
        current=next
    }
    return current
}
private fun validPocketGradleHome(home:File):Boolean{
    return home.isDirectory&&home.canonicalFile==home.absoluteFile&&File(home,"bin/gradle").let{it.isFile&&it.canonicalFile==it.absoluteFile}
        && File(home,"lib").let{it.isDirectory&&it.canonicalFile==it.absoluteFile}
}
internal fun pocketGradleDistributions(home:File):List<PocketGradleDistribution>{
    require(home.isDirectory&&home.canonicalFile==home.absoluteFile)
    val result=mutableListOf<PocketGradleDistribution>()
    fun children(dir:File):List<File>{
        if(!dir.isDirectory||dir.canonicalFile!=dir.absoluteFile)return emptyList()
        return dir.listFiles().orEmpty().sortedBy{it.name}.take(80).filter{it.isDirectory&&it.canonicalFile==it.absoluteFile}
    }
    children(pocketPrivateDirectory(home,".astra-gradle/distributions",false)).forEach{folder->
        val version=folder.name.removePrefix("gradle-")
        if(folder.name=="gradle-$version"&&pocketVersionPattern.matches(version)&&validPocketGradleHome(folder))
            result+=PocketGradleDistribution(version,folder,"Imported local archive")
    }
    children(pocketPrivateDirectory(home,".gradle/wrapper/dists",false)).forEach{folder->
        val match=Regex("gradle-([0-9]+(?:\\.[0-9]+){1,2})-(bin|all)").matchEntire(folder.name)?:return@forEach
        val version=match.groupValues[1]
        children(folder).forEach{cache->
            val path=File(cache,"gradle-$version")
            if(validPocketGradleHome(path))result+=PocketGradleDistribution(version,path,"Existing wrapper cache")
        }
    }
    return result.distinctBy{it.home.path}.take(100)
}
internal fun copyPocketToolArchive(input:InputStream,target:File,limit:Long=pocketArchiveLimit,
    usableBytes:(File)->Long={it.usableSpace}):Long{
    require(limit in 1..pocketArchiveLimit&&target.canonicalFile==target.absoluteFile&&
        Files.isRegularFile(target.toPath(),LinkOption.NOFOLLOW_LINKS)&&target.length()==0L){"Use a newly created empty staging file."}
    var total=0L
    Files.newOutputStream(target.toPath(),StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{out->
        val bytes=ByteArray(64*1024)
        while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val n=input.read(bytes);if(n<0)break
            require(n>0&&n<=limit-total){"Archive exceeds the local import bound."}
            // Document providers may omit their length. Check the real staging
            // volume before each accepted buffer rather than guessing capacity.
            requireLocalToolSpace(requireNotNull(target.parentFile),n.toLong(),"archive staging",usableBytes)
            out.write(bytes,0,n);total+=n
        }
    }
    require(total>0);return total
}
internal fun extractPocketToolArchive(archive:File,stage:File,expectedSha:String,expectedPrefix:String,proof:String,
    expandedLimit:Long=pocketExpandedLimit,usableBytes:(File)->Long={it.usableSpace}):File{
    require(expandedLimit in 1..pocketExpandedLimit&&expectedSha.matches(Regex("[a-f0-9]{64}"))&&expectedPrefix.matches(Regex("[A-Za-z0-9_.-]{1,120}")))
    require(stage.isDirectory&&stage.canonicalFile==stage.absoluteFile&&stage.list().orEmpty().isEmpty())
    require(archive.isFile&&archive.absoluteFile==archive.canonicalFile&&archive.length() in 1..pocketArchiveLimit)
    require(archive.inputStream().use{cacheDigest(it)}==expectedSha){"Archive SHA-256 mismatch."}
    val seen=mutableSetOf<String>();var expanded=0L
    ZipFile(archive).use{zip->
        // The digest is already verified. Sum bounded declared expanded bytes
        // before writing any member; the extraction loop still validates paths,
        // exact member sizes and total actual bytes, independently.
        val declaredEntries=zip.entries()
        var declared=0L
        var declaredCount=0
        while(declaredEntries.hasMoreElements()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val entry=declaredEntries.nextElement()
            require(++declaredCount<=20000){"Too many tool archive entries."}
            require(entry.crc in 0L..0xffffffffL){"Tool archive entry has no valid CRC."}
            if(!entry.isDirectory){
                require(entry.size in 0..(expandedLimit-declared)){"Archive expanded size exceeds bound."}
                declared+=entry.size
            }else require(entry.size==0L&&entry.crc==0L){"Tool archive directory contains unexpected data."}
        }
        requireLocalToolSpace(stage,declared,"declared archive expansion",usableBytes)
        var nextSpaceCheck=4L*1024*1024
        val entries=zip.entries()
        while(entries.hasMoreElements()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val entry=entries.nextElement()
            val name=entry.name.trimEnd('/')
            val parts=name.split('/')
            require(parts.size<=40&&parts.firstOrNull()==expectedPrefix&&parts.all{
                it.isNotEmpty()&&it !in setOf(".","..")&&it.length<=200&&it.none{ch->ch.isISOControl()||ch=='\\'||ch==':'}
            }&&name.length<=500&&seen.add(name)&&seen.size<=20000){"Invalid or duplicate tool archive path."}
            val file=File(stage,name)
            require(file.canonicalFile==file.absoluteFile)
            if(entry.isDirectory){
                require(file.isDirectory||file.mkdirs())
            }else{
                require(file.parentFile!!.isDirectory||file.parentFile!!.mkdirs())
                require(!file.exists()&&!Files.isSymbolicLink(file.toPath()))
                require(entry.size in 0..(expandedLimit-expanded)){"Archive expanded size exceeds bound."}
                var count=0L
                val crc=CRC32()
                zip.getInputStream(entry).use{input->
                    Files.newOutputStream(file.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{out->
                        val buf=ByteArray(64*1024)
                        while(true){
                            if(Thread.currentThread().isInterrupted)throw InterruptedException()
                            val n=input.read(buf);if(n<0)break
                            require(n>0&&n<=expandedLimit-expanded-count&&n<=entry.size-count){"Archive exceeds declared expanded-byte bound."}
                            if(expanded+count>=nextSpaceCheck){
                                requireLocalToolSpace(stage,declared-expanded-count,"remaining archive expansion",usableBytes)
                                nextSpaceCheck=expanded+count+4L*1024*1024
                            }
                            out.write(buf,0,n);crc.update(buf,0,n);count+=n
                        }
                    }
                }
                require(count==entry.size){"Archive member size changed."}
                // ZipFile streams can return corrupt STORED data with the
                // expected size and an untouched central directory. The outer
                // SHA alone does not prove the archive itself is well formed.
                require(crc.value==entry.crc){"Archive member CRC mismatch."}
                expanded+=count
                // Entries are created as regular files, never restored as links. Enable known shell launchers only.
                if(parts.getOrNull(1)=="bin"||parts.last() in setOf("d8","apksigner","dx"))file.setExecutable(true,true)
            }
        }
    }
    val result=File(stage,expectedPrefix)
    val required=File(result,proof)
    require(required.isFile&&required.canonicalFile==required.absoluteFile&&required.length()>0){"Expected tool component missing."}
    if(proof.endsWith(".jar"))ZipFile(required).use{require(it.size()>0)}
    return result
}
internal fun installPocketGradleArchive(home:File,archive:File,version:String,sha:String):PocketGradleDistribution{
    require(pocketVersionPattern.matches(version))
    val cache=pocketPrivateDirectory(home,".astra-gradle/archives",true)
    val roots=pocketPrivateDirectory(home,".astra-gradle/distributions",true)
    val prefix="gradle-$version"
    val target=File(roots,prefix);require(!target.exists()&&!Files.isSymbolicLink(target.toPath())){"This Gradle version already exists; select it instead."}
    val cacheFile=File(cache,sha+".zip")
    require(sha.matches(Regex("[a-f0-9]{64}")))
    requireLocalToolSpace(cache,archive.length(),"Gradle archive staging")
    val stage=Files.createTempDirectory(roots.toPath(),"stage-").toFile()
    val temporary=Files.createTempFile(cache.toPath(),"archive-",".tmp").toFile()
    try{
        archive.inputStream().use{copyPocketToolArchive(it,temporary)}
        val extracted=extractPocketToolArchive(temporary,stage,sha,prefix,"bin/gradle")
        require(validPocketGradleHome(extracted))
        if(cacheFile.exists()){
            require(cacheFile.isFile&&cacheFile.absoluteFile==cacheFile.canonicalFile&&cacheFile.inputStream().use{cacheDigest(it)}==sha)
        }else{
            require(!Files.isSymbolicLink(cacheFile.toPath()))
            Files.move(temporary.toPath(),cacheFile.toPath())
        }
        require(!target.exists()&&!Files.isSymbolicLink(target.toPath()))
        Files.move(extracted.toPath(),target.toPath())
        return PocketGradleDistribution(version,target,"Verified imported archive")
    }finally{temporary.delete();stage.deleteRecursively()}
}
internal fun cachedPocketSdkArchive(home:File,component:PocketSdkComponent):File{
    require(component in pocketSdkComponents)
    val cache=pocketPrivateDirectory(home,".cache/astra-sdk",false)
    val archive=File(cache,component.archiveName)
    require(archive.isFile&&archive.canonicalFile==archive.absoluteFile&&archive.length() in 1..pocketArchiveLimit){"Pinned SDK cache archive unavailable. Download the SDK during online setup first."}
    return archive
}
internal fun installPocketSdkArchive(home:File,component:PocketSdkComponent):File{
    val archive=cachedPocketSdkArchive(home,component)
    val root=pocketPrivateDirectory(home,"android-sdk",true)
    val parent=pocketPrivateDirectory(root,component.destination.substringBeforeLast('/'),true)
    val destination=File(parent,component.destination.substringAfterLast('/'))
    require(!destination.exists()&&!Files.isSymbolicLink(destination.toPath())){"SDK component already exists; inspect it instead."}
    requireLocalToolSpace(parent,archive.length(),"SDK archive staging")
    val stage=Files.createTempDirectory(parent.toPath(),"stage-").toFile()
    val archiveCopy=Files.createTempFile(stage.parentFile!!.toPath(),"component-",".zip").toFile()
    try{
        archive.inputStream().use{copyPocketToolArchive(it,archiveCopy)}
        val result=extractPocketToolArchive(archiveCopy,stage,component.sha,component.prefix,component.proof)
        require(!destination.exists()&&!Files.isSymbolicLink(destination.toPath()))
        Files.move(result.toPath(),destination.toPath())
        return destination
    }finally{archiveCopy.delete();stage.deleteRecursively()}
}
internal fun pocketToolchainProbe():String{
    val d='$'
    return """for tool in javac kotlinc cc clang clang++ gcc g++ cmake ninja node npm python rustc cargo go dart flutter gradle aapt2 apksigner adb; do
    bin=${d}(command -v "${d}tool" 2>/dev/null || true)
    if [ -n "${d}bin" ]; then
        printf '\nASTRA_COMPILER %s\n' "${d}tool"
        if [ "${d}tool" = go ]; then "${d}tool" version 2>&1 | head -3
        elif [ "${d}tool" = kotlinc ]; then "${d}tool" -version 2>&1 | head -3
        elif [ "${d}tool" = adb ] || [ "${d}tool" = aapt2 ]; then "${d}tool" version 2>&1 | head -3
        elif [ "${d}tool" = flutter ]; then printf 'CLI located; version probe omitted because SDK may self-update.\n'
        else "${d}tool" --version 2>&1 | head -3
        fi
    else printf 'ASTRA_COMPILER_MISSING %s\n' "${d}tool"
    fi
done"""
}
