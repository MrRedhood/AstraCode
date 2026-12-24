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
        appendLine("pids=()")
        appendLine("cleanup() { for child in \""+d+"{pids[@]}\"; do kill \""+d+"child\" 2>/dev/null || true; done; }")
        appendLine("trap cleanup EXIT")
        appendLine("trap 'exit 130' INT")
        appendLine("trap 'exit 143' TERM")
        jobs.forEachIndexed{i,job->
            appendLine("bash -c "+shellQuote(job.command)+" > "+shellQuote(job.log.absolutePath)+" 2>&1 &")
            appendLine("pid"+i+"="+d+"!")
            appendLine("pids+=(\""+d+"pid"+i+"\")")
        }
        appendLine("overall=0")
        jobs.forEachIndexed{i,job->
            appendLine("status=0; wait \""+d+"pid"+i+"\" || status="+d+"?")
            appendLine("unset 'pids["+i+"]'")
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
private data class DistributedSnapshot(val product:FactoryProduct,val original:File,val stage:File,val input:WorkerInputManifest,val worker:BuildWorkerDestination,val receipt:String){
    val manifest get()=input.digests
}
private fun stageDistributedProduct(product:FactoryProduct,original:File,stage:File,worker:BuildWorkerDestination):DistributedSnapshot{
    val exact=workerSnapshotManifest(original,stage)
    require("app/build.gradle.kts" in exact.digests&&"gradlew" in exact.digests&&"gradle/wrapper/gradle-wrapper.jar" in exact.digests)
    return DistributedSnapshot(product,original,stage,exact,worker,java.util.UUID.randomUUID().toString().replace("-","").take(12))
}
internal suspend fun DevelopmentRun.distributedFactoryBuild(batch:String,slugs:List<String>,workers:List<BuildWorkerDestination>):String{
    val root=projectRoot();require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    check(!dirty()&&!pending)
    require(batch.matches(Regex("[a-z][a-z0-9_-]{0,31}"))&&slugs.size in 2..3&&slugs.distinct()==slugs&&workers.size==slugs.size&&workers.distinct()==workers&&workers.map(::workerExclusiveKey).distinct().size==workers.size){"Choose distinct configured worker hosts (one local container route at most)."} 
    val factory=File(root,"factory-batches/"+batch);require(factory.canonicalFile==factory.absoluteFile&&factory.isDirectory)
    val plan=withContext(Dispatchers.IO){val f=File(factory,"factory-plan.json");require(f.canonicalFile==f.absoluteFile&&f.length() in 1..10000);FactoryPlan.decode(f.readText())}
    val selected=slugs.map{slug->plan.products.single{it.slug==slug}}
    for(worker in workers){
        check(gate.review("Probe independent remote product worker?",worker.label+"\nOnly JDK/SDK/Python capability metadata; no files transferred.","Probe"))
        val probe=commandOnline(worker.command(probeScript(DevProfile.NATIVE)+"\ncommand -v python3 >/dev/null || echo MISSING-python3"),privateOutput=true)
        require(probe.ok&&workerProbeCompatible(probe.text)){"Selected worker is not confirmed compatible."}
    }
    var allocated:File?=null
    try{
        withContext(Dispatchers.IO){allocated=Files.createTempDirectory(app.cacheDir.toPath(),"astra-distributed-").toFile().canonicalFile}
        val stage=requireNotNull(allocated)
        val snapshots=withContext(Dispatchers.IO){selected.zip(workers).map{(product,worker)->
            stageDistributedProduct(product,File(factory,"products/"+product.slug),File(stage,product.slug).apply{require(mkdir())},worker)
        }}
        val build="sh gradlew --no-daemon --max-workers=2 assembleDebug"
        val tests="sh gradlew --no-daemon --max-workers=2 testDebugUnitTest"
        val scripts=snapshots.map{s->
            DistributedProductScript(s.product.slug,workerScript(s.worker.host,s.worker.image,s.worker.engine,s.manifest.keys.toList(),
                build+"\n"+tests+"\n"+remoteMissionPackageScript("app",false),"build/astracode-mission-output.zip",s.receipt,s.stage.absolutePath),File(stage,s.product.slug+".log"))
        }
        check(gate.review("Dispatch independent product builds concurrently?",
            snapshots.joinToString("\n\n"){it.product.slug+" → "+it.worker.label+" · input "+it.input.fingerprint+"\n"+it.manifest.entries.joinToString("\n"){e->e.key+" · "+e.value+(if(e.key in it.input.executable) " · executable" else "")}}+
                "\nActual separate reviewed source snapshots and disposable workers. Includes supported binary assets not text scanned; inspect their contents before sending. Commands: "+build+"; "+tests+". Returned APK and XML reports individually verified. Distinct configured hosts do not prove distinct physical hardware. No shared product source writes, no auto retry. Cancel may leave remote work; inspect worker before restarting.","Start distributed batch"))
        withContext(Dispatchers.IO){snapshots.forEach{s->
            require(workerSnapshotManifest(s.stage)==s.input&&workerSnapshotManifest(s.original)==s.input){"Reviewed product input set/bytes/mode changed before dispatch: "+s.product.slug}
            require(!File(root,"build/astracode/worker-"+s.receipt+"-astracode-mission-output.zip").exists())
        }}
        val result=dispatchReviewedWorkerScript(root,stage,parallelWorkerBatchScript(scripts))
        val outcomes=mutableListOf<String>()
        for(s in snapshots){
            val parsed=runCatching{parseDistributedProduct(result.text,s.product.slug)}.getOrNull()
            if(parsed==null||parsed.exit!=0||parsed.evidence==null){outcomes+=s.product.slug+" · not confirmed successful; inspect worker";continue}
            val evidence=requireNotNull(parsed.evidence)
            val verified=try{require(ChatTool.READ in enabled()){"Read scope changed; evidence not inspected."};withContext(Dispatchers.IO){
                val expected="build/astracode/worker-"+s.receipt+"-astracode-mission-output.zip";require(evidence.path==expected)
                val archive=freshFile(root,evidence.path,0);require(archive.inputStream().use{digestStream(it)}==evidence.sha256)
                require(workerSnapshotManifest(s.original)==s.input){"Product input set/bytes/mode changed while building: "+s.product.slug}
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
    }finally{withContext(NonCancellable+Dispatchers.IO){allocated?.let{eraseCanvasPreview(it)}}}
}
