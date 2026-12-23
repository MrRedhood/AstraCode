package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.File
import java.io.InputStream
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import org.json.JSONObject

private val cacheExcludedDirs=setOf(".git",".gradle",".idea",".dart_tool","node_modules","build","dist",".next",".venv","venv","__pycache__","target")
internal fun cacheDigest(input:InputStream):String{
    val md=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536)
    while(true){if(Thread.currentThread().isInterrupted)throw InterruptedException();val n=input.read(buffer);if(n<0)break;require(n>0);md.update(buffer,0,n)}
    return md.digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
}
private const val cacheInputLimit=256L*1024*1024
internal const val cacheArtifactLimit=96L*1024*1024
internal data class ArtifactInputFingerprint(val digest:String,val files:Int,val bytes:Long)
internal fun artifactInputFingerprint(root:File):ArtifactInputFingerprint{
    val canonical=root.canonicalFile;require(canonical.isDirectory)
    val seen=linkedMapOf<String,String>();var total=0L
    Files.walkFileTree(canonical.toPath(),object:SimpleFileVisitor<java.nio.file.Path>(){
        override fun preVisitDirectory(dir:java.nio.file.Path,attrs:BasicFileAttributes):FileVisitResult{
            if(dir!=canonical.toPath() && dir.fileName.toString() in cacheExcludedDirs)return FileVisitResult.SKIP_SUBTREE
            require(!attrs.isSymbolicLink)
            return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:java.nio.file.Path,attrs:BasicFileAttributes):FileVisitResult{
            val path=canonical.toPath().relativize(file).toString().replace(File.separatorChar,'/')
            require(attrs.isRegularFile && !attrs.isSymbolicLink && path.length<=240 && path.none(Char::isISOControl))
            require(!isSigningMaterial(path) && !WorkspaceSafety.isReservedPath(path)){"Protected input present; cache not eligible."}
            require(seen.size<10_000 && attrs.size()>=0 && attrs.size()<=cacheInputLimit-total){"Cache input scan exceeds limit."}
            val digest=Files.newInputStream(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{cacheDigest(it)}
            val after=Files.readAttributes(file,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
            require(after.isRegularFile && attrs.size()==after.size() && attrs.lastModifiedTime()==after.lastModifiedTime()){"Input changed during scan."}
            seen[path]=digest;total+=attrs.size()
            return FileVisitResult.CONTINUE
        }
    })
    require(seen.isNotEmpty())
    return ArtifactInputFingerprint(contentId(seen.toSortedMap().entries.joinToString("\n"){(path,hash)->path.length.toString()+":"+path+":"+hash}.toByteArray()),seen.size,total)
}
internal fun artifactCacheKey(inputs:ArtifactInputFingerprint,script:String,tools:String,output:String,platform:String):String{
    require(cleaned(script)==script && script.length<=10000 && cleaned(tools)==tools && tools.length<=20000)
    return contentId(listOf(inputs.digest,inputs.files.toString(),inputs.bytes.toString(),script,tools,checkedOutput(output),platform).joinToString("\u0000").toByteArray())
}
internal data class VerifiedArtifactCacheReceipt(val key:String,val input:String,val output:String,val hash:String,val size:Long,val at:Long){
    init{require(listOf(key,input,hash).all{it.matches(Regex("[a-f0-9]{64}"))} && size in 1..cacheArtifactLimit && at>0);checkedOutput(output)}
    fun encode()=JSONObject().put("key",key).put("input",input).put("output",output).put("hash",hash).put("size",size).put("at",at).toString()
    companion object{
        fun decode(raw:String):VerifiedArtifactCacheReceipt{
            val o=JSONObject(raw)
            return VerifiedArtifactCacheReceipt(o.getString("key"),o.getString("input"),o.getString("output"),o.getString("hash"),o.getLong("size"),o.getLong("at"))
        }
    }
}
internal fun verifiedCacheArtifact(root:File,receipt:VerifiedArtifactCacheReceipt):File{
    val file=File(root,receipt.key+".artifact")
    require(file.canonicalFile==file.absoluteFile && file.isFile && file.length()==receipt.size)
    require(file.inputStream().use{cacheDigest(it)}==receipt.hash){"Cached artifact checksum differs."}
    return file
}
internal fun saveVerifiedArtifact(root:File,source:File,receipt:VerifiedArtifactCacheReceipt){
    require(source.canonicalFile==source.absoluteFile && source.isFile && source.length()==receipt.size)
    require(root.canonicalFile==root.absoluteFile)
    if(!root.exists())require(root.mkdirs())
    require(root.isDirectory)
    val target=File(root,receipt.key+".artifact")
    if(target.exists()){verifiedCacheArtifact(root,receipt);return}
    val tmp=Files.createTempFile(root.toPath(),"artifact-", ".tmp").toFile()
    try{
        Files.copy(source.toPath(),tmp.toPath(),StandardCopyOption.REPLACE_EXISTING)
        require(tmp.length()==receipt.size && tmp.inputStream().use{cacheDigest(it)}==receipt.hash)
        require(!target.exists() && target.canonicalFile==target.absoluteFile)
        Files.move(tmp.toPath(),target.toPath())
    }finally{tmp.delete()}
}
internal fun artifactCacheDestination(receipt:VerifiedArtifactCacheReceipt)="build/astracode/cache-"+receipt.key.take(12)+"-"+receipt.output.substringAfterLast('/')
internal fun restoreVerifiedArtifact(cache:File,project:File,receipt:VerifiedArtifactCacheReceipt):String{
    val source=verifiedCacheArtifact(cache,receipt)
    val path=artifactCacheDestination(receipt)
    val root=project.canonicalFile;val target=File(root,path)
    require(target.canonicalFile==target.absoluteFile && !target.exists()){"Cache output destination exists or redirects."}
    require(target.parentFile?.let{it.isDirectory || it.mkdirs()}==true)
    require(target.canonicalFile==target.absoluteFile)
    val tmp=Files.createTempFile(target.parentFile!!.toPath(),"cache-copy-", ".tmp").toFile()
    try{
        Files.copy(source.toPath(),tmp.toPath(),StandardCopyOption.REPLACE_EXISTING)
        require(tmp.length()==receipt.size && tmp.inputStream().use{cacheDigest(it)}==receipt.hash)
        require(!target.exists() && target.canonicalFile==target.absoluteFile)
        Files.move(tmp.toPath(),target.toPath())
    }finally{tmp.delete()}
    return path
}
internal fun cacheHasRecognizedLock(paths:Set<String>):Boolean=paths.any{path->
    val name=path.substringAfterLast('/')
    name in setOf("package-lock.json","npm-shrinkwrap.json","pubspec.lock","gradle.lockfile","poetry.lock","uv.lock","verification-metadata.xml") || name.endsWith(".lockfile")
}
