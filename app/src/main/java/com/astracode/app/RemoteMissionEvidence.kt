package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun remoteMissionPackageScript(module:String,bundle:Boolean):String{
    require(module.matches(Regex("[A-Za-z0-9_-]{1,64}")))
    return """python3 - <<'PY'
import glob, os, zipfile
module = '$module'
apk = f'{module}/build/outputs/apk/debug/{module}-debug.apk'
bundle = f'{module}/build/outputs/bundle/debug/{module}-debug.aab'
reports = sorted(glob.glob(f'{module}/build/test-results/testDebugUnitTest/TEST-*.xml'))
assert 0 < len(reports) <= 2000, 'No fresh XML test reports'
artifacts = [apk]${if(bundle)" + [bundle]" else ""}
paths = artifacts + reports
assert len(set(paths)) == len(paths)
assert sum(os.path.getsize(p) for p in reports) <= 8*1024*1024
for p in paths:
    assert os.path.isfile(p) and not os.path.islink(p) and os.path.realpath(p) == os.path.abspath(p) and os.path.getsize(p)>0
os.makedirs('build',exist_ok=True)
with zipfile.ZipFile('build/astracode-mission-output.zip','x',compression=zipfile.ZIP_DEFLATED) as z:
    for p in paths:
        z.write(p,p)
PY"""
}
internal fun remoteMissionEntryAllowed(name:String,module:String,bundle:Boolean):Boolean{
    val apk="$module/build/outputs/apk/debug/$module-debug.apk"
    val aab="$module/build/outputs/bundle/debug/$module-debug.aab"
    val report=Regex(Regex.escape("$module/build/test-results/testDebugUnitTest/")+"""TEST-[A-Za-z0-9_.$-]{1,200}\.xml""")
    return name==apk||(bundle&&name==aab)||report.matches(name)
}
internal fun unpackRemoteMissionEvidence(archive:File,newRoot:File,module:String,bundle:Boolean):Int{
    require(module.matches(Regex("[A-Za-z0-9_-]{1,64}"))&&archive.isFile&&archive.length() in 1..128L*1024*1024)
    require(!newRoot.exists()&&newRoot.parentFile!!.canonicalFile==newRoot.parentFile!!.absoluteFile)
    Files.createDirectory(newRoot.toPath())
    var success=false
    try{
        ZipFile(archive).use{zip->
            val entries=zip.entries().asSequence().toList()
            require(entries.size in 2..2002&&entries.map{it.name}.distinct().size==entries.size)
            var total=0L;var reportBytes=0L
            entries.forEach{entry->
                require(!entry.isDirectory&&remoteMissionEntryAllowed(entry.name,module,bundle)&&entry.size in 1..128L*1024*1024)
                total+=entry.size;require(total<=160L*1024*1024)
                if(entry.name.endsWith(".xml")){reportBytes+=entry.size;require(entry.size<=1024*1024&&reportBytes<=8L*1024*1024)}
                val target=File(newRoot,entry.name);target.parentFile!!.mkdirs();require(target.canonicalFile==target.absoluteFile&&!target.exists())
                zip.getInputStream(entry).use{input->target.outputStream().use{out->
                    val buffer=ByteArray(32768);var written=0L
                    while(true){val n=input.read(buffer);if(n<0)break;written+=n;require(written<=entry.size);out.write(buffer,0,n)}
                    require(written==entry.size)
                }}
            }
        }
        require(File(newRoot,"$module/build/outputs/apk/debug/$module-debug.apk").isFile)
        if(bundle)require(File(newRoot,"$module/build/outputs/bundle/debug/$module-debug.aab").isFile)
        val count=testReport(newRoot,module,0)
        success=true;return count
    }finally{if(!success)eraseCanvasPreview(newRoot)}
}
internal data class RemoteMissionEvidence(val root:File,val worker:String,val passingTests:Int)
internal suspend fun DevelopmentRun.remoteMissionEvidence(spec:MissionSpec):RemoteMissionEvidence{
    require(spec.remoteBuild&&spec.android)
    val worker=BuildWorkerDestination.decode(org.json.JSONObject(spec.remoteWorker))
    check(gate.review("Probe selected remote mission build environment?",worker.label+"\nCheck JDK, Android SDK and Python 3 availability only; no source sent.","Probe"))
    val probe=commandOnline(worker.command(probeScript(DevProfile.NATIVE)+"\ncommand -v python3 >/dev/null || echo MISSING-python3"),privateOutput=true)
    require(probe.ok&&workerProbeCompatible(probe.text)){"Compatible remote Android build runtime not verified."}
    val output="build/astracode-mission-output.zip"
    val evidence=runWorkerArtifact(mapOf("host" to worker.host,"image" to worker.image,"engine" to worker.engine,"compile" to build,
        "verify" to tests+"\n"+remoteMissionPackageScript(spec.module,spec.target==GoalTarget.BUNDLE),"output" to output))
    return withContext(Dispatchers.IO){
        val root=projectRoot()
        val archive=freshFile(root,evidence.path,0);require(archive.inputStream().use{digestStream(it)}==evidence.sha256)
        val directory=File(root,"build/astracode/remote-mission-"+java.util.UUID.randomUUID().toString().replace("-","").take(12))
        val count=unpackRemoteMissionEvidence(archive,directory,spec.module,spec.target==GoalTarget.BUNDLE)
        RemoteMissionEvidence(directory,worker.label,count)
    }
}

internal fun configuredMissionWorkers(settings:Map<String,String>):List<BuildWorkerDestination>{
    val list=runCatching{parseBuildWorkerList(settings["hybrid-worker-list"].orEmpty())}.getOrDefault(emptyList())
    val single=runCatching{BuildWorkerDestination(settings["host"].orEmpty(),settings["image"].orEmpty(),settings["engine"].orEmpty().ifBlank{"podman"})}.getOrNull()
    return (list+listOfNotNull(single)).distinct().take(6)
}
