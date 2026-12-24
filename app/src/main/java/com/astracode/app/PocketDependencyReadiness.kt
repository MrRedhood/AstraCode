package com.astracode.app

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val pocketReadinessInitName="pocket-dependency-readiness.gradle"
private val pocketReadinessConfigurations=listOf("debugCompileClasspath","debugRuntimeClasspath","debugUnitTestRuntimeClasspath")

/** Require one exact bounded payload count per checked configuration (zero is valid). */
internal fun pocketAndroidArtifactCounts(output:String):Map<String,Int>?{
    val counts=linkedMapOf<String,Int>()
    for(line in output.lineSequence()){
        val marker=line.trim()
        if(!marker.startsWith("ASTRA_DEPENDENCY_ARTIFACTS_OK:"))continue
        val parts=marker.split(':')
        if(parts.size!=3||parts[1] !in pocketReadinessConfigurations||parts[1] in counts)return null
        val number=parts[2].takeIf{it.matches(Regex("[0-9]{1,4}"))}?.toIntOrNull()?:return null
        if(number !in 0..4096)return null
        counts[parts[1]]=number
    }
    return counts.takeIf{it.keys==pocketReadinessConfigurations.toSet()}
}

internal fun pocketReadinessStatusText(saved:Map<String,String>,currentSource:String):String{
    if(saved.isEmpty())return "No successful local dependency preflight recorded."
    val status=when{
        saved["status"] in setOf("checking","incomplete")->"Latest attempt has no verified completion."
        saved["schema"]=="2"&&saved["status"]!="completed"->"Unknown readiness state; no verified completion."
        saved["source"]==currentSource->"Checked source fingerprint matches; installed caches/runtime may still have changed."
        else->"Source changed since readiness check."
    }
    val legacy=if(saved["target"]==PocketTarget.ANDROID.name&&saved["schema"]!="2")
        "\nLegacy graph-only report: this does not establish cached artifact payload readiness. Re-run actual local dependency readiness."
        else ""
    return saved["target"].orEmpty()+" · "+java.util.Date(saved["at"]?.toLongOrNull()?:0)+"\n"+status+legacy+"\n"+saved["summary"].orEmpty()
}

internal fun pocketDependencyProbeScript(target:PocketTarget,version:String,sdk:Int,settings:Map<String,String>,stage:File,allocation:PocketBuildAllocation):String{
    require(stage.isDirectory&&stage.canonicalFile==stage.absoluteFile&&allocation.blocked==null)
    val d='$'
    val head=pocketOfflineScript(target,version,sdk,settings.filterKeys{it in pocketToolKeys},allocation,false,true)
    val body=when(target){
        PocketTarget.ANDROID->"""
report=${d}(mktemp ${shellQuote(File(stage,"gradle-report-XXXXXXXX").absolutePath)})
trap 'rm -f -- "${d}report"' EXIT
test -f ${shellQuote(File(stage,pocketReadinessInitName).absolutePath)}
test ! -L ${shellQuote(File(stage,pocketReadinessInitName).absolutePath)}
if [ -x "${d}{PREFIX:-}/bin/aapt2" ]; then
    sh "${d}astra_gradle" --offline --no-daemon --no-configuration-cache --no-build-cache --console=plain --max-workers=${allocation.workers} -Pandroid.aapt2FromMavenOverride="${d}PREFIX/bin/aapt2" --init-script ${shellQuote(File(stage,pocketReadinessInitName).absolutePath)} :app:astraOfflineArtifactReadiness 2>&1 | head -c 1048577 >"${d}report" || { tail -20 "${d}report"; exit 1; }
else
    sh "${d}astra_gradle" --offline --no-daemon --no-configuration-cache --no-build-cache --console=plain --max-workers=${allocation.workers} --init-script ${shellQuote(File(stage,pocketReadinessInitName).absolutePath)} :app:astraOfflineArtifactReadiness 2>&1 | head -c 1048577 >"${d}report" || { tail -20 "${d}report"; exit 1; }
fi
test "${d}(wc -c < "${d}report")" -le 1048576
grep '^ASTRA_DEPENDENCY_ARTIFACTS_OK:' "${d}report"
"""
        PocketTarget.NODE->pocketNpmIsolation(stage)+
            "npm ci --offline --ignore-scripts --no-audit --no-fund "+pocketNpmConfigFlags(stage)+"\n"+
            "printf 'ASTRA_NODE_LOCK_DEPENDENCIES_OK\\n'\n"
        PocketTarget.PYTHON->"""python -m pip check
python -I - <<'PY'
import importlib.metadata as md
from pathlib import Path
try:
    from packaging.requirements import Requirement
except ImportError:
    from pip._vendor.packaging.requirements import Requirement
path = Path("requirements.txt")
if not path.exists():
    print("ASTRA_PYTHON_NO_DECLARED_REQUIREMENTS")
else:
    if path.is_symlink() or not path.is_file() or path.stat().st_size > 65536:
        raise SystemExit("Unsupported requirements path/size")
    count = 0
    for row in path.read_text(encoding="utf-8").splitlines():
        row = row.strip()
        if not row or row.startswith("#"):
            continue
        if row.startswith("-") or "\\" in row or "--hash=" in row:
            raise SystemExit("Unsupported requirements options; use verified offline wheel pool separately")
        req = Requirement(row)
        if req.url or req.extras:
            raise SystemExit("Unsupported direct URL or extras for readiness probe")
        if req.marker and not req.marker.evaluate():
            continue
        try:
            installed = md.version(req.name)
        except md.PackageNotFoundError:
            raise SystemExit("Missing installed package: " + req.name)
        if req.specifier and installed not in req.specifier:
            raise SystemExit("Installed version does not satisfy requirement: " + req.name)
        count += 1
        if count > 200:
            raise SystemExit("Requirement count exceeds bound")
    print("ASTRA_PYTHON_REQUIREMENTS_OK:" + str(count))
PY
"""
        PocketTarget.CMAKE->"cmake -S . -B "+shellQuote(File(stage,"cmake").absolutePath)+" -DFETCHCONTENT_FULLY_DISCONNECTED=ON -DFETCHCONTENT_UPDATES_DISCONNECTED=ON\n"+
            "printf 'ASTRA_CMAKE_OFFLINE_CONFIG_OK\\n'\n"
    }
    return head+body+"printf 'ASTRA_DEPENDENCY_PROBE_COMPLETE\\n'\n"
}
internal suspend fun DevelopmentRun.pocketDependencyReadiness(target:PocketTarget,settings:Map<String,String>,low:Boolean):String{
    authorize(ChatTool.READ,"Inspect exact saved project requirements and local cache prerequisites.")
    require(ChatTool.TERMINAL in enabled()&&!dirty()&&!pending)
    val root=projectRoot()
    val baseline=withContext(Dispatchers.IO){artifactInputFingerprint(root)}
    val sources=withContext(Dispatchers.IO){projectSources(storage)}
    val req=pocketProjectRequirements(target,sources)
    require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==baseline)
    val allocation=pocketBuildAllocation(pocketResourceSample(app),low)
    check(allocation.blocked==null){allocation.blocked.orEmpty()}
    val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.canonicalFile.toPath(),"astra-readiness-").toFile()}
    var attemptStarted=false
    return try{
        val initText=if(target==PocketTarget.ANDROID)withContext(Dispatchers.IO){
            val text=app.assets.open(pocketReadinessInitName).bufferedReader().use{it.readText()}
            require(text.length in 1..16384)
            val init=File(stage,pocketReadinessInitName)
            require(!init.exists())
            init.writeText(text)
            text
        }else ""
        if(target==PocketTarget.NODE)withContext(Dispatchers.IO){
            val manifest=requireNotNull(sources["package.json"])
            val lock=requireNotNull(sources["package-lock.json"]){"This readiness probe supports package-lock.json, not npm-shrinkwrap."}
            require(!storage.exists("npm-shrinkwrap.json"))
            validatePocketNpmLock(lock,pocketNpmManifest(manifest))
            File(stage,"package.json").writeText(manifest);File(stage,"package-lock.json").writeText(lock)
        }
        val script=pocketDependencyProbeScript(target,req.first,req.second,settings,stage,allocation)
        check(gate.review("Check installed tools and local dependency coverage?",script+
            (if(initText.isEmpty())"" else "\nTemporary Gradle artifact-resolution task (local cache updates possible):\n"+initText)+
            "\nNo online dependency bootstrap is requested. Trusted local project build/configuration scripts can still execute; use airplane mode for strict isolation. Node dependency install is confined to a private temporary copy with lifecycle scripts disabled. No source edit or release.","Run local readiness checks"))
        require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==baseline){"Project changed during review."}
        if(initText.isNotEmpty())withContext(Dispatchers.IO){
            val init=File(stage,pocketReadinessInitName)
            require(init.isFile&&init.canonicalFile==init.absoluteFile&&init.length()<=16384L&&init.readText()==initText){"Temporary readiness task changed during review."}
        }
        val attemptAt=System.currentTimeMillis()
        withContext(Dispatchers.IO){records.save("astra-offline-readiness",mapOf(
            "source" to baseline.digest,"target" to target.name,"at" to attemptAt.toString(),
            "status" to "checking","schema" to "2","summary" to "Readiness check started; no completed evidence yet."
        ))}
        attemptStarted=true
        val result=command(script)
        check(result.ok&&result.text.lines().any{it.trim()=="ASTRA_DEPENDENCY_PROBE_COMPLETE"}){"Offline tool/dependency probe did not complete; check local log. No readiness claim."}
        require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==baseline){"Checked source changed during probe; readiness evidence not recorded."}
        val detail=when(target){
            PocketTarget.ANDROID ->{
                val counts=requireNotNull(pocketAndroidArtifactCounts(result.text)){"Missing, duplicate or invalid Gradle artifact evidence. No readiness claim."}
                "Pinned Gradle/JDK/SDK and readable local dependency payloads resolved in three standard debug configurations: "+
                    pocketReadinessConfigurations.joinToString("; "){it+" "+counts.getValue(it)}+
                    ". Counts can overlap; no full archive integrity check, Kotlin compiler/other configurations, signed build or test claim."
            }
            PocketTarget.NODE ->{require(result.text.lines().any{it.trim()=="ASTRA_NODE_LOCK_DEPENDENCIES_OK"});"Actual npm lock dependency closure installed from local cache into disposable project. Lifecycle scripts deliberately skipped."}
            PocketTarget.PYTHON ->{
                val evidence=result.text.lines().singleOrNull{it.startsWith("ASTRA_PYTHON_REQUIREMENTS_OK:")}
                require(evidence!=null||result.text.lines().any{it.trim()=="ASTRA_PYTHON_NO_DECLARED_REQUIREMENTS"})
                if(evidence==null)"Pip consistency passed but no declared requirements file. Dependency coverage unknown." else
                    "Pip consistency and supported declared installed package constraints checked ("+evidence.substringAfter(':')+"); no module behavior/test claim."
            }
            PocketTarget.CMAKE ->{require(result.text.lines().any{it.trim()=="ASTRA_CMAKE_OFFLINE_CONFIG_OK"});"Actual offline CMake configuration completed without dependency downloads requested. Compile/test still needed."}
        }
        val at=System.currentTimeMillis()
        withContext(Dispatchers.IO){records.save("astra-offline-readiness",mapOf("source" to baseline.digest,"target" to target.name,"at" to at.toString(),"summary" to detail,"status" to "completed","schema" to "2"))}
        detail+"\nSource SHA "+baseline.digest+"\nThis is a readiness preflight, not a built/tested artifact. Run reviewed Pocket offline build for definitive evidence."
    }catch(error:Exception){
        if(attemptStarted)withContext(NonCancellable+Dispatchers.IO){
            // Keep failed/interrupted runs from presenting previous same-source successes as current.
            // Retain only this controlled message, never command output or dependency names.
            runCatching{records.save("astra-offline-readiness",mapOf(
                "source" to baseline.digest,"target" to target.name,"at" to System.currentTimeMillis().toString(),
                "status" to "incomplete","schema" to "2","summary" to "Last reviewed readiness check failed or was interrupted. Inspect local task log; no completed dependency evidence. Re-run after addressing the issue."
            ))}
        }
        throw error
    }finally{withContext(NonCancellable+Dispatchers.IO){stage.deleteRecursively()}}
}
