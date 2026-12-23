package com.astracode.app

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.astracode.connectors.ExternalInstructionGuard

internal data class DistributedProductScript(val slug:String,val command:String,val log:File){
    init{require(slug.matches(Regex("[a-z][a-z0-9_-]{0,31}"))&&command.length in 1..90000)}
}
internal fun parallelWorkerBatchScript(jobs:List<DistributedProductScript>):String{
    require(jobs.size in 2..3&&jobs.map{it.slug}.distinct().size==jobs.size)
    val d='$'
    return buildString{
        appendLine("set -eu")
        jobs.forEachIndexed{i,job->appendLine("bash -c "+shellQuote(job.command)+" > "+shellQuote(job.log.absolutePath)+" 2>&1 &");appendLine("pid"+i+"="+d+"!")}
        appendLine("trap 'kill "+jobs.indices.joinToString(" "){d+"pid"+it}+" 2>/dev/null || true' INT TERM EXIT")
        appendLine("overall=0")
        jobs.forEachIndexed{i,job->
            appendLine("status=0; wait \""+d+"pid"+i+"\" || status="+d+"?")
            appendLine("printf 'ASTRA_BATCH_BEGIN %s\\n' "+shellQuote(job.slug))
            appendLine("tail -c 18000 "+shellQuote(job.log.absolutePath))
            appendLine("printf '\\nASTRA_BATCH_END %s %s\\n' "+shellQuote(job.slug)+" \""+d+"status\"")
            appendLine("if test \""+d+"status\" -ne 0; then overall=1; fi")
        }
        appendLine("trap - INT TERM EXIT")
        appendLine("exit \""+d+"overall\"")
    }
}
internal data class DistributedProductResult(val slug:String,val exit:Int,val evidence:WorkerArtifactEvidence?)
internal fun parseDistributedProduct(output:String,slug:String):DistributedProductResult{
    val lines=output.lines();val begins=lines.withIndex().filter{it.value=="ASTRA_BATCH_BEGIN "+slug}
    val ends=lines.withIndex().filter{it.value.startsWith("ASTRA_BATCH_END "+slug+" ")}
    require(begins.size==1&&ends.size==1&&begins.single().index<ends.single().index)
    val exit=ends.single().value.substringAfterLast(' ').toInt().also{require(it in 0..255)}
    val evidence=if(exit==0)parseWorkerResult(lines.subList(begins.single().index+1,ends.single().index).joinToString("\n")) else null
    return DistributedProductResult(slug,exit,evidence)
}
private data class DistributedSnapshot(val product:FactoryProduct,val original:File,val stage:File,val manifest:Map<String,String>,val worker:BuildWorkerDestination,val receipt:String)
private fun stageDistributedProduct(product:FactoryProduct,original:File,stage:File,worker:BuildWorkerDestination):DistributedSnapshot{
    require(original.canonicalFile==original.absoluteFile&&original.isDirectory)
    val manifest=linkedMapOf<String,String>();var total=0L
    Files.walkFileTree(original.toPath(),object:java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
        override fun preVisitDirectory(dir:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{
            if(dir!=original.toPath()&&runCatching{remoteDevPath(original.toPath().relativize(dir).toString())}.isFailure)return java.nio.file.FileVisitResult.SKIP_SUBTREE
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun visitFile(file:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{
            val path=original.toPath().relativize(file).toString()
            if(!attrs.isRegularFile||runCatching{remoteDevPath(path)}.isFailure)return java.nio.file.FileVisitResult.CONTINUE
            val extension=path.substringAfterLast('.').lowercase()
            if(!isAiWorkspaceTextFile(path)&&extension !in setOf("jar","png","jpg","jpeg","webp","gif","ttf","otf","woff","woff2","mp3","wav","ogg","mp4","aar")&&path!="gradlew")return java.nio.file.FileVisitResult.CONTINUE
            require(attrs.size()<=4L*1024*1024&&manifest.size<2000)
            total+=attrs.size();require(total<=16L*1024*1024)
            val bytes=Files.newInputStream(file,java.nio.file.LinkOption.NOFOLLOW_LINKS).use{it.readBytes()};require(bytes.size.toLong()==attrs.size())
            if(isAiWorkspaceTextFile(path)||path=="gradlew"){
                val text=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                require(cleaned(text)==text){"Potential secret or unsupported text: "+path}
            }
            val dest=File(stage,path);dest.parentFile?.mkdirs();dest.writeBytes(bytes);if(file.toFile().canExecute())dest.setExecutable(true,true)
            manifest[path]=cacheDigest(bytes.inputStream())
            return java.nio.file.FileVisitResult.CONTINUE
        }
    })
    require("app/build.gradle.kts" in manifest&&"gradlew" in manifest&&"gradle/wrapper/gradle-wrapper.jar" in manifest)
    return DistributedSnapshot(product,original,stage,manifest,worker,java.util.UUID.randomUUID().toString().replace("-","").take(12))
}
internal suspend fun DevelopmentRun.distributedFactoryBuild(batch:String,slugs:List<String>,workers:List<BuildWorkerDestination>):String{
    val root=projectRoot();require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    check(!dirty()&&!pending)
    require(batch.matches(Regex("[a-z][a-z0-9_-]{0,31}"))&&slugs.size in 2..3&&slugs.distinct()==slugs&&workers.size==slugs.size&&workers.distinct()==workers)
    val factory=File(root,"factory-batches/"+batch);require(factory.canonicalFile==factory.absoluteFile&&factory.isDirectory)
    val plan=withContext(Dispatchers.IO){val f=File(factory,"factory-plan.json");require(f.canonicalFile==f.absoluteFile&&f.length() in 1..10000);FactoryPlan.decode(f.readText())}
    val selected=slugs.map{slug->plan.products.single{it.slug==slug}}
    for(worker in workers){
        check(gate.review("Probe independent remote product worker?",worker.label+"\nOnly JDK/SDK/Python capability metadata; no files transferred.","Probe"))
        val probe=commandOnline(worker.command(probeScript(DevProfile.NATIVE)+"\ncommand -v python3 >/dev/null || echo MISSING-python3"),privateOutput=true)
        require(probe.ok&&workerProbeCompatible(probe.text)){"Selected worker is not confirmed compatible."}
    }
    val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.toPath(),"astra-distributed-").toFile().canonicalFile}
    try{
        val snapshots=withContext(Dispatchers.IO){selected.zip(workers).map{(product,worker)->
            stageDistributedProduct(product,File(factory,"products/"+product.slug),File(stage,product.slug).apply{mkdir()},worker)
        }}
        val build="sh gradlew --no-daemon --max-workers=2 assembleDebug"
        val tests="sh gradlew --no-daemon --max-workers=2 testDebugUnitTest"
        val scripts=snapshots.map{s->
            DistributedProductScript(s.product.slug,workerScript(s.worker.host,s.worker.image,s.worker.engine,s.manifest.keys.toList(),
                build+"\n"+tests+"\n"+remoteMissionPackageScript("app",false),"build/astracode-mission-output.zip",s.receipt,s.stage.absolutePath),File(stage,s.product.slug+".log"))
        }
        check(gate.review("Dispatch independent product builds concurrently?",
            snapshots.joinToString("\n\n"){it.product.slug+" → "+it.worker.label+"\n"+it.manifest.entries.joinToString("\n"){e->e.key+" · "+e.value}}+
                "\nActual separate reviewed source snapshots and disposable workers. Commands: "+build+"; "+tests+". Returned APK and XML reports individually verified. No shared product source writes, no auto retry. Cancel may leave remote work; inspect worker before restarting.","Start distributed batch"))
        withContext(Dispatchers.IO){snapshots.forEach{s->s.manifest.forEach{(path,sha)->require(File(s.stage,path).inputStream().use{cacheDigest(it)}==sha)}}}
        val result=dispatchReviewedWorkerScript(root,stage,parallelWorkerBatchScript(scripts))
        val outcomes=mutableListOf<String>()
        for(s in snapshots){
            val parsed=runCatching{parseDistributedProduct(result.text,s.product.slug)}.getOrNull()
            if(parsed==null||parsed.exit!=0||parsed.evidence==null){outcomes+=s.product.slug+" · not confirmed successful; inspect worker";continue}
            val evidence=requireNotNull(parsed.evidence)
            val verified=try{require(ChatTool.READ in enabled()){"Read scope changed; evidence not inspected."};withContext(Dispatchers.IO){
                val expected="build/astracode/worker-"+s.receipt+"-astracode-mission-output.zip";require(evidence.path==expected)
                val archive=freshFile(root,evidence.path,0);require(archive.inputStream().use{digestStream(it)}==evidence.sha256)
                s.manifest.forEach{(path,sha)->val file=File(s.original,path);require(file.canonicalFile==file.absoluteFile&&file.isFile&&file.length()<=4L*1024*1024&&file.inputStream().use{cacheDigest(it)}==sha)}
                val output=File(root,"build/astracode/remote-mission-"+s.receipt)
                val count=unpackRemoteMissionEvidence(archive,output,"app",false)
                val apk=freshFile(output,"app/build/outputs/apk/debug/app-debug.apk",0)
                val preview=stagePreview(app){apk.inputStream()};preview.file.delete()
                s.product.slug+" · "+s.worker.label+" · "+count+" passing tests · "+apk.relativeTo(root).invariantSeparatorsPath+" · SHA "+preview.digest
            }}catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(_:Exception){s.product.slug+" · returned evidence not verified"}
            outcomes+=verified
        }
        withContext(Dispatchers.IO){records.save("distributed-factory-build",mapOf("at" to System.currentTimeMillis().toString(),"batch" to batch,"result" to outcomes.joinToString("\n")))}
        return (if(result.ok&&outcomes.none{"not confirmed" in it||"not verified" in it})"All independent product build/test evidence verified" else "Partial distributed batch; inspect individual results")+"\n"+outcomes.joinToString("\n")
    }finally{withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
}
