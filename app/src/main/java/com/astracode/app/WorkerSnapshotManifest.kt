package com.astracode.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption
import java.nio.file.SimpleFileVisitor
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

private const val workerInputFileLimit=4L*1024*1024
private const val workerInputTotalLimit=16L*1024*1024
private val workerBinaryExtensions=setOf("jar","aar","so","png","jpg","jpeg","webp","gif","ttf","otf","woff","woff2","mp3","wav","ogg","mp4")
private val workerExcludedDirs=setOf("build","dist","node_modules","vendor","target","venv","__pycache__")
private val workerExcludedReceipts=setOf("astra-build-receipt.json","astra-build-provenance.dsse.json")

internal data class WorkerInputManifest(val digests:Map<String,String>,val executable:Set<String>){
    init{
        require(digests.size in 1..2000&&digests.keys.containsAll(executable))
        require(digests.all{(path,digest)->remoteDevPath(path)==path&&digest.matches(Regex("[a-f0-9]{64}"))})
    }
    val fingerprint:String get()=contentId(digests.toSortedMap().entries.joinToString("\n"){(path,hash)->
        path.length.toString()+":"+path+":"+hash+":"+(if(path in executable) "x" else "-")
    }.toByteArray())
}
private fun workerInputEligible(path:String):Boolean{
    if(runCatching{remoteDevPath(path)}.isFailure)return false
    val leaf=path.substringAfterLast('/')
    if(leaf in workerExcludedReceipts)return false
    if(path.split('/').dropLast(1).any{it.lowercase() in workerExcludedDirs})return false
    return isAiWorkspaceTextFile(path)||leaf=="gradlew"||leaf.substringAfterLast('.',"").lowercase() in workerBinaryExtensions
}
private fun exactWorkerBytes(file:Path,before:BasicFileAttributes):ByteArray{
    require(before.isRegularFile&&!before.isSymbolicLink&&before.size() in 0L..workerInputFileLimit)
    val target=file.toFile()
    require(target.canonicalFile==target.absoluteFile){"Worker input redirects."}
    val result=ByteArray(before.size().toInt())
    Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS).use{input->
        var at=0
        while(at<result.size){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val count=input.read(result,at,result.size-at)
            require(count>0){"Worker input shrank during scan."};at+=count
        }
        require(input.read()==-1){"Worker input grew during scan."}
    }
    val after=Files.readAttributes(file,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    require(target.canonicalFile==target.absoluteFile&&after.isRegularFile&&before.size()==after.size()&&before.lastModifiedTime()==after.lastModifiedTime()&&before.fileKey()==after.fileKey()){"Worker input changed during scan."}
    return result
}
/** Capture and optionally copy the complete supported eligible input set, including binary assets and executable mode. */
internal fun workerSnapshotManifest(original:File,stage:File?=null):WorkerInputManifest{
    val root=original.canonicalFile
    require(root==original.absoluteFile&&root.isDirectory)
    if(stage!=null){
        require(stage.canonicalFile==stage.absoluteFile&&stage.isDirectory&&stage.list()?.isEmpty()==true)
        require(!stage.toPath().startsWith(root.toPath()))
    }
    val digest=linkedMapOf<String,String>();val executable=linkedSetOf<String>();var total=0L
    Files.walkFileTree(root.toPath(),object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            if(dir!=root.toPath()){
                val relative=root.toPath().relativize(dir).toString().replace(File.separatorChar,'/')
                if(runCatching{remoteDevPath(relative)}.isFailure||dir.fileName.toString().lowercase() in workerExcludedDirs)return FileVisitResult.SKIP_SUBTREE
            }
            require(attrs.isDirectory&&!attrs.isSymbolicLink&&dir.toFile().canonicalFile==dir.toFile().absoluteFile)
            return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val path=root.toPath().relativize(file).toString().replace(File.separatorChar,'/')
            if(!workerInputEligible(path))return FileVisitResult.CONTINUE
            require(attrs.isRegularFile&&!attrs.isSymbolicLink&&attrs.size() in 0L..workerInputFileLimit&&digest.size<2000&&attrs.size()<=workerInputTotalLimit-total){"Unsupported/oversized or redirected eligible worker input: "+path}
            val canExecute=Files.isExecutable(file)
            val bytes=exactWorkerBytes(file,attrs)
            require(Files.isExecutable(file)==canExecute){"Executable mode changed during scan: "+path}
            if(isAiWorkspaceTextFile(path)||path.substringAfterLast('/')=="gradlew"){
                val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                require(!text.startsWith('\uFEFF')&&cleaned(text)==text){"Protected or unsupported worker text: "+path}
            }
            if(stage!=null){
                val dest=File(stage,path)
                require(dest.canonicalFile==dest.absoluteFile&&!dest.exists())
                Files.createDirectories(requireNotNull(dest.parentFile).toPath())
                require(dest.canonicalFile==dest.absoluteFile&&!dest.exists())
                Files.newOutputStream(dest.toPath(),java.nio.file.StandardOpenOption.CREATE_NEW,java.nio.file.StandardOpenOption.WRITE).use{it.write(bytes)}
                if(canExecute)require(dest.setExecutable(true,true)){"Could not preserve executable mode: "+path}
                require(Files.isExecutable(dest.toPath())==canExecute)
            }
            digest[path]=cacheDigest(bytes.inputStream());if(canExecute)executable+=path
            total+=bytes.size
            return FileVisitResult.CONTINUE
        }
    })
    return WorkerInputManifest(digest,executable)
}

/** Distinct configured machine identities; DNS aliases cannot prove physical host separation. */
internal fun workerExclusiveKey(worker:BuildWorkerDestination):String=if(worker.host.isBlank()) "local-container" else worker.host.substringAfterLast('@').lowercase()

internal fun workerSnapshotText(stage:File,path:String,expected:String):String{
    require(isAiWorkspaceTextFile(remoteDevPath(path)))
    val file=File(stage,path)
    require(file.canonicalFile==file.absoluteFile)
    val attrs=Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    val bytes=exactWorkerBytes(file.toPath(),attrs)
    require(cacheDigest(bytes.inputStream())==expected){"Staged worker text changed."}
    return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
}
