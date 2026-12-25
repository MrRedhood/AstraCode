package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class PocketTarget(val label:String,val output:String){
    ANDROID("Android Gradle", "app/build/outputs/apk/debug/app-debug.apk"),
    NODE("Node npm lock", "dist/index.html"),
    PYTHON("Python server.py", "build/server.pyc"),
    CMAKE("CMake and CTest", "build/astra-offline/hello");
}
internal val pocketToolKeys=setOf("jdk","sdk","gradle","node","python")
internal fun pocketGradleVersion(wrapper:String):String?{
    val matches=wrapper.lineSequence().map(String::trim).filter{it.startsWith("distributionUrl=")}.toList()
    if(matches.size!=1)return null
    return Regex("""distributionUrl=.*/gradle-([0-9]+(?:\.[0-9]+){1,2})-(?:bin|all)\.zip""")
        .matchEntire(matches.single())?.groupValues?.get(1)
}
internal fun pocketSdkVersion(build:String):Int?{
    val matches=Regex("""(?m)^\s*compileSdk(?:Version)?\s*(?:=\s*|\s+)([0-9]{2,3})\s*(?://[^\n]*)?$""").findAll(build).map{it.groupValues[1].toInt()}.toList()
    return matches.distinct().singleOrNull()?.takeIf{it in 21..100}
}
/** npm prefers a root shrinkwrap over package-lock. Never validate the
 * ordinary lock while a different (or unreadable) effective one is present. */
internal fun pocketNodeLockName(sources:Map<String,String>)=
    if("npm-shrinkwrap.json" in sources)"npm-shrinkwrap.json" else "package-lock.json"

internal fun pocketValidateNodeInputs(sources:Map<String,String>){
    val manifest=requireNotNull(sources["package.json"]){"A readable package.json is required."}
    val lock=requireNotNull(sources[pocketNodeLockName(sources)]){"A readable effective npm lockfile is required."}
    try{validatePocketNpmLock(lock,pocketNpmManifest(manifest))}
    catch(cancelled:CancellationException){throw cancelled}
    catch(_:Exception){
        error("Pocket offline Node builds support public registry-only semver dependencies and an integrity-declared npm lock (v2/v3). File, Git, other URL, linked, workspace or unsupported locks cannot be resolved offline.")
    }
}

/** Node CI inputs are read directly by exact names, not from a bounded project
 * source search that could omit the higher-precedence shrinkwrap. */
internal suspend fun pocketBuildInputs(target:PocketTarget,storage:WorkspaceStorage,root:File):Map<String,String>{
    if(target!=PocketTarget.NODE)return projectSources(storage)
    require(storage is FileManagementSystem){"Use a private project for local npm builds."}
    val coroutine=kotlinx.coroutines.currentCoroutineContext()
    fun read(path:String,limit:Long)=storage.readBytesBounded(path,limit){
        coroutine.ensureActive()
    }.decodeToString(throwOnInvalidSequence=true)
    val shrinkwrap=File(root,"npm-shrinkwrap.json").toPath()
    val effective=if(Files.exists(shrinkwrap,LinkOption.NOFOLLOW_LINKS))"npm-shrinkwrap.json" else {
        require(Files.notExists(shrinkwrap,LinkOption.NOFOLLOW_LINKS)){"Cannot verify npm shrinkwrap absence."}
        "package-lock.json"
    }
    return mapOf("package.json" to read("package.json",128L*1024),effective to read(effective,512L*1024))
}

internal fun pocketProjectRequirements(target:PocketTarget,sources:Map<String,String>):Pair<String,Int>{
    return when(target){
        PocketTarget.ANDROID ->{
            require("app/build.gradle.kts" in sources || "app/build.gradle" in sources){"Only the supported single app module is handled."}
            val wrapper=requireNotNull(pocketGradleVersion(sources["gradle/wrapper/gradle-wrapper.properties"].orEmpty())){"Pin a supported numeric Gradle wrapper version first."}
            val sdk=requireNotNull(pocketSdkVersion(sources["app/build.gradle.kts"]?:sources["app/build.gradle"].orEmpty())){"Literal compileSdk required."}
            wrapper to sdk
        }
        PocketTarget.NODE ->{
            pocketValidateNodeInputs(sources)
            "" to 0
        }
        PocketTarget.PYTHON ->{require("server.py" in sources){"This offline starter build expects server.py."};"" to 0}
        PocketTarget.CMAKE ->{require("CMakeLists.txt" in sources){"CMakeLists.txt is required."};"" to 0}
    }
}
internal fun pocketGradleChooser(version:String):String{
    require(version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}")))
    val d='$'
    return """set -eu
export GRADLE_USER_HOME="${d}{GRADLE_USER_HOME:-${d}HOME/.gradle}"
astra_gradle=
if [ -n "${d}{GRADLE_HOME:-}" ]; then
    # An explicit saved distribution must not silently select another tool.
    if [ ! -f "${d}GRADLE_HOME/bin/gradle" ] || [ -L "${d}GRADLE_HOME/bin/gradle" ]; then
        printf '%s\n' 'Saved Gradle home is missing its ordinary bin/gradle launcher. Review Toolchains or clear the saved Gradle choice.' >&2
        exit 1
    fi
    astra_gradle="${d}GRADLE_HOME/bin/gradle"
else
    found=0
    for candidate in "${d}GRADLE_USER_HOME"/wrapper/dists/gradle-$version-bin/*/gradle-$version/bin/gradle "${d}GRADLE_USER_HOME"/wrapper/dists/gradle-$version-all/*/gradle-$version/bin/gradle; do
        if [ -f "${d}candidate" ] && [ ! -L "${d}candidate" ]; then
            found=${d}((found+1))
            astra_gradle="${d}candidate"
        fi
    done
    test "${d}found" -le 1
    if [ "${d}found" = 0 ]; then astra_gradle=${d}(command -v gradle || true); fi
fi
test -n "${d}astra_gradle"
test -f "${d}astra_gradle"
observed=${d}(sh "${d}astra_gradle" --offline --version | sed -n 's/^Gradle //p')
if [ "${d}observed" != '$version' ]; then
    printf '%s\n' 'Selected local Gradle does not report required version $version. Review Toolchains.' >&2
    exit 1
fi
printf 'ASTRA_LOCAL_GRADLE:%s\n' "${d}observed"
"""
}
internal fun pocketOfflineScript(target:PocketTarget,version:String,sdk:Int,settings:Map<String,String>,allocation:PocketBuildAllocation,
    lowMode:Boolean,checkOnly:Boolean=false):String{
    require(allocation.blocked==null && allocation.workers in 1..4)
    require(settings.keys.all{it in pocketToolKeys}&&settings.values.all{it==cleaned(it)})
    val d='$'
    val header=envScript(settings)+"set -euo pipefail\nexport npm_config_offline=true npm_config_audit=false npm_config_fund=false PIP_NO_INDEX=1 PIP_DISABLE_PIP_VERSION_CHECK=1 PYTHONDONTWRITEBYTECODE=1\n"
    val body=when(target){
        PocketTarget.ANDROID -> {
            require(sdk in 21..100)
            pocketGradleChooser(version)+"""
command -v javac >/dev/null
test -f "${d}{ANDROID_HOME:?Android SDK absent}/platforms/android-$sdk/android.jar"
test -f app/build.gradle.kts || test -f app/build.gradle
printf 'ASTRA_LOCAL_ANDROID_SDK:%s\n' '$sdk'
"""+if(checkOnly)"" else {
                val args="--offline --no-daemon --build-cache --max-workers="+allocation.workers+
                    if(lowMode)" -Dorg.gradle.jvmargs=-Xmx"+allocation.heapMiB+"m" else ""
                "if [ -x \"${d}{PREFIX:-}/bin/aapt2\" ]; then\n"+
                "  sh \"${d}astra_gradle\" $args -Pandroid.aapt2FromMavenOverride=\"${d}PREFIX/bin/aapt2\" :app:assembleDebug :app:testDebugUnitTest\n"+
                "else\n  sh \"${d}astra_gradle\" $args :app:assembleDebug :app:testDebugUnitTest\nfi\n"
            }
        }
        PocketTarget.NODE -> """command -v node >/dev/null
command -v npm >/dev/null
test -f package.json
test ! -L package.json
if [ -e npm-shrinkwrap.json ] || [ -L npm-shrinkwrap.json ]; then
    test -f npm-shrinkwrap.json
    test ! -L npm-shrinkwrap.json
else
    test -f package-lock.json
    test ! -L package-lock.json
fi
node --version
npm --version
"""+if(checkOnly)"" else
            (if(lowMode)"export NODE_OPTIONS=--max-old-space-size="+allocation.heapMiB+"\n" else "")+
            "npm ci --offline --ignore-scripts --no-audit --no-fund --git=/dev/null\nnpm run build\nnpm test\n"
        PocketTarget.PYTHON -> """command -v python >/dev/null
test -f server.py
python --version
"""+if(checkOnly)"" else """test ! -L build
mkdir -p build
test ! -L build/server.pyc
python -c "import py_compile; py_compile.compile('server.py','build/server.pyc',doraise=True)"
python -m unittest discover
"""
        PocketTarget.CMAKE -> """command -v cmake >/dev/null
command -v ctest >/dev/null
test -f CMakeLists.txt
cmake --version
"""+if(checkOnly)"" else """test ! -L build
mkdir -p build
test ! -L build/astra-offline
cmake -S . -B build/astra-offline -DFETCHCONTENT_FULLY_DISCONNECTED=ON -DFETCHCONTENT_UPDATES_DISCONNECTED=ON
cmake --build build/astra-offline --parallel ${allocation.workers}
ctest --test-dir build/astra-offline --output-on-failure --no-tests=error
"""
    }
    return header+body+(if(checkOnly)"printf 'ASTRA_OFFLINE_PREFLIGHT_OK\\n'\n" else "printf 'ASTRA_OFFLINE_COMMANDS_OK\\n'\n")
}
internal enum class PocketBuildPhase{QUEUED,RUNNING,COMPLETE,BLOCKED,INTERRUPTED}
internal data class PocketBuildJob(val id:String,val target:PocketTarget,val version:String,val sdk:Int,
    val settings:Map<String,String>,val output:String,val source:String,val low:Boolean,
    val phase:PocketBuildPhase=PocketBuildPhase.QUEUED,val receipt:String=""){
    init{
        require(id.matches(Regex("[a-f0-9]{12}"))&&source.matches(Regex("[a-f0-9]{64}")))
        require(settings.keys.all{it in pocketToolKeys}&&settings.values.all{it.length<=512&&it==cleaned(it)})
        require(checkedOutput(output)==output&&output.split('/').any{it in setOf("build","dist","target")})
        require(!output.contains("release",true))
        require(target==PocketTarget.CMAKE||output==target.output){"Use the expected artifact path for this supported target."}
        if(target==PocketTarget.ANDROID){require(version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}"))&&sdk in 21..100)}
        else require(version.isEmpty()&&sdk==0)
        require(receipt.length<=1500&&receipt==cleaned(receipt))
    }
    fun encode()=JSONObject().put("id",id).put("target",target.name).put("version",version).put("sdk",sdk)
        .put("settings",JSONObject(settings)).put("output",output).put("source",source).put("low",low).put("phase",phase.name).put("receipt",receipt)
    companion object{
        fun decode(o:JSONObject):PocketBuildJob{
            val values=o.getJSONObject("settings")
            return PocketBuildJob(o.getString("id"),PocketTarget.valueOf(o.getString("target")),o.getString("version"),o.getInt("sdk"),
                values.keys().asSequence().associateWith(values::getString),o.getString("output"),o.getString("source"),o.getBoolean("low"),
                PocketBuildPhase.valueOf(o.getString("phase")),o.getString("receipt"))
        }
    }
}
internal fun encodePocketQueue(items:List<PocketBuildJob>):String{
    require(items.size<=12&&items.distinctBy{it.id}.size==items.size)
    return JSONArray(items.map{it.encode()}).toString()
}
internal fun decodePocketQueue(raw:String):List<PocketBuildJob>{
    if(raw.isBlank())return emptyList()
    require(raw.length<=80000&&ContractJson(raw).parse() is List<*>)
    val a=JSONArray(raw);require(a.length()<=12)
    return (0 until a.length()).map{PocketBuildJob.decode(a.getJSONObject(it))}.also{require(it.distinctBy{job->job.id}.size==it.size)}
}
internal fun recoverPocketQueue(items:List<PocketBuildJob>)=items.map{
    if(it.phase==PocketBuildPhase.RUNNING)it.copy(phase=PocketBuildPhase.INTERRUPTED,receipt="Last process interrupted. Inspect output; explicitly requeue to run again.") else it
}
private const val pocketQueueSlot="pocket-offline-build-queue"
internal suspend fun DevelopmentRun.pocketQueue()=withContext(Dispatchers.IO){
    recoverPocketQueue(decodePocketQueue(records.read(pocketQueueSlot)["queue"].orEmpty()))
}
internal suspend fun DevelopmentRun.savePocketQueue(items:List<PocketBuildJob>)=withContext(Dispatchers.IO){records.save(pocketQueueSlot,mapOf("queue" to encodePocketQueue(items)))}
internal suspend fun DevelopmentRun.queuePocketBuild(target:PocketTarget,settings:Map<String,String>,output:String,low:Boolean):List<PocketBuildJob>{
    require(ChatTool.READ in enabled());check(!dirty()&&!pending)
    authorize(ChatTool.READ,"Fingerprint current private project for a queued local build.")
    val root=projectRoot()
    val fingerprint=withContext(Dispatchers.IO){artifactInputFingerprint(root)}
    val requirements=withContext(Dispatchers.IO){pocketProjectRequirements(target,pocketBuildInputs(target,storage,root))}
    require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==fingerprint){"Project changed during requirements inspection."}
    val job=PocketBuildJob(UUID.randomUUID().toString().replace("-","").take(12),target,requirements.first,requirements.second,
        settings.filterKeys{it in pocketToolKeys},output,fingerprint.digest,low)
    val items=pocketQueue();require(items.size<12)
    require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==fingerprint){"Project changed before queue persistence."}
    return (items+job).also{savePocketQueue(it)}
}
internal suspend fun DevelopmentRun.runPocketBuild(id:String,update:(List<PocketBuildJob>)->Unit):List<PocketBuildJob>{
    require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled());check(!dirty()&&!pending)
    val root=projectRoot();var all=pocketQueue()
    val request=all.single{it.id==id};require(request.phase==PocketBuildPhase.QUEUED)
    val allocation=pocketBuildAllocation(pocketResourceSample(app),request.low)
    check(allocation.blocked==null){allocation.blocked.orEmpty()}
    require(withContext(Dispatchers.IO){artifactInputFingerprint(root).digest}==request.source){"Source changed; enqueue a fresh request."}
    if(request.target==PocketTarget.NODE)withContext(Dispatchers.IO){
        pocketValidateNodeInputs(pocketBuildInputs(request.target,storage,root))
    }
    val script=pocketOfflineScript(request.target,request.version,request.sdk,request.settings,allocation,request.low)
    check(gate.review("Run reviewed local offline build?",request.target.label+" · "+request.source+"\n"+allocation.reason+" · "+allocation.workers+" workers\n"+
        script+"\nStandard tool offline switches are set. Project code/build hooks are trusted executable code; disconnect networking yourself for strict airplane-mode operation. No automatic retry. Output "+request.output,"Run locally"))
    require(withContext(Dispatchers.IO){artifactInputFingerprint(root).digest}==request.source){"Source changed during review."}
    // Recheck legacy queued Node jobs and effective lock precedence after review.
    if(request.target==PocketTarget.NODE)withContext(Dispatchers.IO){
        pocketValidateNodeInputs(pocketBuildInputs(request.target,storage,root))
    }
    val current=pocketBuildAllocation(pocketResourceSample(app),request.low)
    check(current.blocked==null&&current.workers>=allocation.workers&&(!request.low||current.heapMiB>=allocation.heapMiB)){"Resources changed; review a fresh run."}
    suspend fun save(phase:PocketBuildPhase,receipt:String){
        all=all.map{if(it.id==id)it.copy(phase=phase,receipt=cleaned(receipt).take(1500)) else it}
        savePocketQueue(all);update(all)
    }
    save(PocketBuildPhase.RUNNING,"Starting reviewed local build")
    try{
        val resourceBefore=withContext(Dispatchers.IO){pocketResourceSample(app)}
        var peakThermal=resourceBefore.thermal
        var lowestAvailable=resourceBefore.availableMiB
        var peakPss=resourceBefore.appPssKiB
        val taskStarted=android.os.SystemClock.elapsedRealtime()
        val before=withContext(Dispatchers.IO){File(root,request.output).let{if(it.isFile&&it.canonicalFile==it.absoluteFile&&it.length() in 1..cacheArtifactLimit)it.inputStream().use{cacheDigest(it)} else null}}
        val result=coroutineScope{
            val watch=launch{
                while(isActive){
                    delay(2500)
                    val sample=withContext(Dispatchers.IO){pocketResourceSample(app)}
                    lowestAvailable=minOf(lowestAvailable,sample.availableMiB)
                    peakPss=maxOf(peakPss,sample.appPssKiB)
                    sample.thermal?.let{temperature->peakThermal=maxOf(temperature,peakThermal?:temperature)}
                    val now=pocketBuildAllocation(sample,request.low)
                    check(now.blocked==null){now.blocked.orEmpty()}
                    check(now.workers>=allocation.workers&&(!request.low||now.heapMiB>=allocation.heapMiB)){"Device resource envelope reduced. Stop and requeue under the new policy."}
                }
            }
            try{command(script)}finally{watch.cancelAndJoin()}
        }
        check(result.ok&&result.text.lines().any{it.trim()=="ASTRA_OFFLINE_COMMANDS_OK"}){"Build/test failed; output not verified."}
        val taskElapsed=(android.os.SystemClock.elapsedRealtime()-taskStarted).coerceAtLeast(0L)
        val resourceAfter=withContext(Dispatchers.IO){pocketResourceSample(app)}
        lowestAvailable=minOf(lowestAvailable,resourceAfter.availableMiB)
        peakPss=maxOf(peakPss,resourceAfter.appPssKiB)
        resourceAfter.thermal?.let{temperature->peakThermal=maxOf(temperature,peakThermal?:temperature)}
        val receipt=withContext(Dispatchers.IO){
            require(artifactInputFingerprint(root).digest==request.source){"Checked input files changed during build; output not verified."}
            val file=File(root,request.output)
            require(file.isFile&&file.canonicalFile==file.absoluteFile&&file.length() in 1..cacheArtifactLimit){"Expected bounded output missing."}
            if(request.output.endsWith(".apk",true))verifyReturnedBuildArchive(file,"apk")
            if(request.output.endsWith(".aab",true))verifyReturnedBuildArchive(file,"aab")
            val digest=file.inputStream().use{cacheDigest(it)}
            val matchingPrior=all.any{it.id!=id&&it.phase==PocketBuildPhase.COMPLETE&&it.target==request.target&&it.source==request.source&&it.output==request.output&&it.settings==request.settings&&it.receipt.contains("Output SHA-256 "+digest)}
            require(digest!=before||matchingPrior){"Existing artifact bytes unchanged and no matching verified prior queue receipt. Inspect or relocate the old output before retrying; no fresh artifact claim."}
            "Build and test commands exited successfully. Output SHA-256 "+digest+
                (if(request.target==PocketTarget.CMAKE)" · user-selected generated CMake artifact" else " · expected target output")+
                (if(digest==before)" · exact matching prior verified bytes; no fresh compile claim." else " · new/changed output bytes.")+
                "\nMeasured local run: "+taskElapsed+" ms · "+allocation.workers+" workers · minimum sampled free RAM "+lowestAvailable+" MiB · peak sampled app PSS "+peakPss/1024+" MiB · battery "+(resourceBefore.battery?:"unknown")+" / "+(resourceAfter.battery?:"unknown")+"% · peak thermal "+(peakThermal?:"unknown")+". Device-wide readings are not build-only energy or compiler-memory attribution."
        }
        save(PocketBuildPhase.COMPLETE,receipt)
    }catch(cancelled:CancellationException){
        withContext(NonCancellable){save(PocketBuildPhase.INTERRUPTED,"Stopped or interrupted. Inspect process/output before explicitly requeueing.")}
        throw cancelled
    }catch(error:Exception){
        save(PocketBuildPhase.BLOCKED,error.message.orEmpty()+"\nNo automatic retry. Review output before requeueing.")
    }
    return all
}
