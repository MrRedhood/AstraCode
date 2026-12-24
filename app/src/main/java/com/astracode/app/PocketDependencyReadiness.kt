package com.astracode.app

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal fun pocketDependencyProbeScript(target:PocketTarget,version:String,sdk:Int,settings:Map<String,String>,stage:File,allocation:PocketBuildAllocation):String{
    require(stage.isDirectory&&stage.canonicalFile==stage.absoluteFile&&allocation.blocked==null)
    val d='$'
    val head=pocketOfflineScript(target,version,sdk,settings.filterKeys{it in pocketToolKeys},allocation,false,true)
    val body=when(target){
        PocketTarget.ANDROID->"""
report=${d}(mktemp ${shellQuote(File(stage,"gradle-report-XXXXXXXX").absolutePath)})
trap 'rm -f -- "${d}report"' EXIT
for config in debugCompileClasspath debugRuntimeClasspath debugUnitTestRuntimeClasspath; do
    if [ -x "${d}{PREFIX:-}/bin/aapt2" ]; then
        sh "${d}astra_gradle" --offline --no-daemon --max-workers=${allocation.workers} -Pandroid.aapt2FromMavenOverride="${d}PREFIX/bin/aapt2" :app:dependencies --configuration "${d}config" 2>&1 | head -c 1048577 >"${d}report" || { tail -20 "${d}report"; exit 1; }
    else
        sh "${d}astra_gradle" --offline --no-daemon --max-workers=${allocation.workers} :app:dependencies --configuration "${d}config" 2>&1 | head -c 1048577 >"${d}report" || { tail -20 "${d}report"; exit 1; }
    fi
    test "$(wc -c < "${d}report")" -le 1048576
    if grep -Eiq '(^|[^A-Za-z])(FAILED|Could not resolve|Could not find|not found)([^A-Za-z]|${d})' "${d}report"; then
        tail -20 "${d}report"; exit 1
    fi
    printf 'ASTRA_DEPENDENCY_CONFIGURATION_OK:%s\n' "${d}config"
done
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
    return try{
        if(target==PocketTarget.NODE)withContext(Dispatchers.IO){
            val manifest=requireNotNull(sources["package.json"])
            val lock=requireNotNull(sources["package-lock.json"]){"This readiness probe supports package-lock.json, not npm-shrinkwrap."}
            require(!storage.exists("npm-shrinkwrap.json"))
            validatePocketNpmLock(lock,pocketNpmManifest(manifest))
            File(stage,"package.json").writeText(manifest);File(stage,"package-lock.json").writeText(lock)
        }
        val script=pocketDependencyProbeScript(target,req.first,req.second,settings,stage,allocation)
        check(gate.review("Check installed tools and local dependency coverage?",script+
            "\nNo online dependency bootstrap is requested. Trusted local project build/configuration scripts can still execute; use airplane mode for strict isolation. Node dependency install is confined to a private temporary copy with lifecycle scripts disabled. No source edit or release.","Run local readiness checks"))
        require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==baseline){"Project changed during review."}
        val result=command(script)
        check(result.ok&&result.text.lines().any{it.trim()=="ASTRA_DEPENDENCY_PROBE_COMPLETE"}){"Offline tool/dependency probe did not complete; check local log. No readiness claim."}
        require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==baseline){"Checked source changed during probe; readiness evidence not recorded."}
        val detail=when(target){
            PocketTarget.ANDROID ->{
                require(listOf("debugCompileClasspath","debugRuntimeClasspath","debugUnitTestRuntimeClasspath").all{config->result.text.lines().any{it.trim()=="ASTRA_DEPENDENCY_CONFIGURATION_OK:"+config}})
                "Pinned Gradle/JDK/SDK and three standard debug configurations resolved without recorded unresolved markers. Compiler/plugins may request additional artifacts during a real build."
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
        withContext(Dispatchers.IO){records.save("astra-offline-readiness",mapOf("source" to baseline.digest,"target" to target.name,"at" to at.toString(),"summary" to detail))}
        detail+"\nSource SHA "+baseline.digest+"\nThis is a readiness preflight, not a built/tested artifact. Run reviewed Pocket offline build for definitive evidence."
    }finally{withContext(NonCancellable+Dispatchers.IO){stage.deleteRecursively()}}
}
