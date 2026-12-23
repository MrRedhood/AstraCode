package com.astracode.app

import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

internal enum class DevProfile(
    val title:String, val tools:String, val skills:String, val roles:String, val target:GoalTarget,
    val compile:String, val verify:String, val output:String
) {
    NATIVE("Android Native","JDK 17 · SDK 36 · Gradle","android|kotlin|gradle","Android developer, tester",GoalTarget.APK,
        "sh gradlew --rerun-tasks :app:assembleDebug \${PREFIX:+-Pandroid.aapt2FromMavenOverride=\$PREFIX/bin/aapt2}","sh gradlew :app:testDebugUnitTest \${PREFIX:+-Pandroid.aapt2FromMavenOverride=\$PREFIX/bin/aapt2}","app/build/outputs/apk/debug/app-debug.apk"),
    FLUTTER("Flutter","Flutter · Dart · Android SDK","flutter|dart","Flutter developer, widget tester",GoalTarget.CUSTOM,
        "flutter pub get && flutter build apk --debug","flutter test","build/app/outputs/flutter-apk/app-debug.apk"),
    REACT("React Native","Node.js · JDK · SDK · Gradle","react|typescript|android","React developer, QA",GoalTarget.CUSTOM,
        "npm ci && cd android && sh gradlew :app:assembleDebug","npm test -- --runInBand","android/app/build/outputs/apk/debug/app-debug.apk"),
    WEB("Web Full Stack","Node.js · npm","web|javascript|typescript|node","Frontend, backend, tests",GoalTarget.NODE,
        "npm ci && npm run build --if-present","npm test","dist/index.html"),
    PYTHON("Python Backend","Python · pip","python|api|sql","API developer, tester",GoalTarget.PYTHON,
        "mkdir -p build && python -c \"import py_compile; py_compile.compile('server.py', 'build/server.pyc', doraise=True)\"","python -m unittest discover","build/server.pyc");
    companion object {
        fun detect(paths:Set<String>) = when {
            "pubspec.yaml" in paths -> FLUTTER
            "package.json" in paths && paths.any { it.startsWith("android/") || it == "metro.config.js" } -> REACT
            paths.any { it.endsWith("AndroidManifest.xml") || it.startsWith("settings.gradle") } -> NATIVE
            "package.json" in paths || "index.html" in paths -> WEB
            paths.any { it.endsWith(".py") } -> PYTHON
            else -> null
        }
    }
}

internal fun shellQuote(value:String) = "'" + value.replace("'","'\"'\"'") + "'"
internal fun envScript(settings:Map<String,String>):String = buildString {
    for ((key,variable) in mapOf("jdk" to "JAVA_HOME","sdk" to "ANDROID_HOME","gradle" to "GRADLE_HOME","node" to "NODE_HOME","python" to "VIRTUAL_ENV")) {
        val value = settings[key].orEmpty().trim()
        if (value.isBlank()) continue
        require(value.startsWith('/') && value.matches(Regex("[A-Za-z0-9_./+ -]+"))) { "Use an absolute $key installation directory" }
        appendLine("export $variable=" + shellQuote(value))
        if (key=="sdk") appendLine("export ANDROID_SDK_ROOT=\"${'$'}ANDROID_HOME\" PATH=\"${'$'}ANDROID_HOME/platform-tools:${'$'}PATH\"")
        else appendLine("export PATH=\"${'$'}$variable/bin:${'$'}PATH\"")
    }
    append(projectEnvironmentScript(settings))
}

internal const val VERSION_CHECK = """for tool in java javac node npm python gradle flutter; do
if command -v "${'$'}tool" >/dev/null; then
echo "${'$'}tool $(command -v "${'$'}tool")"
"${'$'}tool" --version 2>&1 | head -6
fi
done
echo "SDK ${'$'}ANDROID_HOME"
ls "${'$'}ANDROID_HOME/platforms" 2>/dev/null || true"""

internal fun buildRecord(sources:Map<String,String>,script:String,versions:String,artifacts:Map<String,String>):Map<String,String> {
    val deps = sources.filterKeys { path ->
        path.substringAfterLast('/').let { name ->
            name.contains("gradle") || name.contains("lock") || name in setOf("requirements.txt","pyproject.toml","package.json","pubspec.yaml","libs.versions.toml")
        }
    }
    return mapOf("Sources" to sourceFingerprint(sources),"Dependencies" to sourceFingerprint(deps),
        "Manifests" to deps.toSortedMap().entries.joinToString("\n") { (path,s) -> "$path · "+contentId(s.toByteArray()) },
        "Commands" to cleaned(script),"Toolchain" to cleaned(versions),
        "Outputs" to artifacts.toSortedMap().map { (k,v) -> "$k · $v" }.joinToString("\n"))
}

internal fun compareRecords(old:Map<String,String>,new:Map<String,String>) =
    if (old.isEmpty()) "First recorded build" else (old.keys+new.keys).filter { old[it]!=new[it] }
        .joinToString(prefix="Changed fields · ").takeIf { it!="Changed fields · " } ?: "All recorded fields match"

internal fun checkedOutput(path:String):String {
    require(path.matches(Regex("[A-Za-z0-9_./+-]{1,240}")) && path.split('/').none { it.isEmpty() || it==".." || it=="." } &&
        !path.startsWith("-") && !isSigningMaterial(path) && path.split('/').none { it.startsWith('.') }) { "Use a relative build output path" }
    return path
}

internal suspend fun DevelopmentRun.recordedBuild(cfg:Map<String,String>,reproduce:Boolean):String {
    val root = projectRoot()
    val sources = withContext(Dispatchers.IO) { projectSources(storage).filterKeys { it !in setOf("astra-build-receipt.json","astra-build-provenance.dsse.json") } }
    val old = withContext(Dispatchers.IO) { records.read("build-record") }
    val path = checkedOutput(cfg.getValue("output"))
    val configured = benchSettings.filterKeys { it in setOf(ENV_PROFILE_KEY,ENV_ACTIVE_KEY) } + cfg
    val script = envScript(configured) + "set -e\n" + cfg.getValue("compile") + "\n" + cfg.getValue("verify")
    val tools = command(envScript(configured)+VERSION_CHECK)
    check(tools.ok) { tools.text }
    val pre = buildRecord(sources,script,tools.text,emptyMap())
    if (reproduce) {
        require(old.isNotEmpty()) { "Record a baseline first" }
        require(old["InputIntegrity"] == "Unchanged at observed pre/post snapshots") { "Record a new baseline with unchanged checked inputs." }
        val changed = pre.keys.filter { it!="Outputs" && old[it]!=pre[it] }
        require(changed.isEmpty()) { "Restore baseline inputs · " + changed.joinToString() }
        require(old["Outputs"]?.startsWith("$path · ") == true) { "Restore the original artifact path" }
    }
    val start = System.currentTimeMillis()
    val result = command(script)
    require(result.ok) { result.text.takeLast(500) }
    val current = withContext(Dispatchers.IO) {
        val output = freshFile(root,path,start)
        val digest = output.inputStream().use { digestStream(it) }
        val after = projectSources(storage).filterKeys { it !in setOf("astra-build-receipt.json","astra-build-provenance.dsse.json") }
        buildRecord(sources,script,tools.text,mapOf(path to digest)) +
            ("InputIntegrity" to if (sourceFingerprint(sources)==sourceFingerprint(after)) "Unchanged at observed pre/post snapshots" else "Changed during build; not a reproducibility baseline") +
            ("SourceAfter" to sourceFingerprint(after))
    }
    if (reproduce) require(current["InputIntegrity"] == "Unchanged at observed pre/post snapshots") { "Build changed checked sources; reproduction is not verified." }
    if (!reproduce) withContext(Dispatchers.IO) { records.save("build-record",current) }
    return compareRecords(old,current) + "\n" + JSONObject(current).toString(2)
}

// Transfer a reviewed snapshot, receive an explicitly bounded digest-framed artifact.
internal fun workerScript(host:String,image:String,engine:String,paths:List<String>,script:String,output:String,receipt:String,stageRoot:String?=null):String {
    val worker=BuildWorkerDestination(host,image,engine)
    require(paths.isNotEmpty() && paths.size <= 2000 && paths.sumOf { it.length } < 60000)
    require(script.isNotBlank() && script.length <= 4000 && cleaned(script)==script)
    require(receipt.matches(Regex("[a-f0-9]{12}")))
    val checked=checkedOutput(output)
    val destination = "build/astracode/worker-$receipt-"+checked.substringAfterLast('/')
    val archive = paths.joinToString(" ") { path -> shellQuote("./"+remoteDevPath(path)) }
    val d='$'
    val job = """set -eu
work=${d}(mktemp -d)
trap 'rm -rf "${d}work"' EXIT
cd "${d}work"
tar -xf -
versions=${d}( (set +u; $VERSION_CHECK) 2>&1 | head -100 | head -c 8192 | base64 | tr -d '\n')
sh -ec ${shellQuote(script)} >&2
test -s ${shellQuote(checked)}
test ! -L ${shellQuote(checked)}
test "${d}(realpath -e -- ${shellQuote(checked)})" = "${d}work/$checked"
test "${d}(wc -c < ${shellQuote(checked)})" -le 134217728
sha256sum -- ${shellQuote(checked)} | cut -d ' ' -f 1
printf '%s\n' "${d}versions"
cat -- ${shellQuote(checked)}"""
    val transport=worker.command(job)
    val tarRoot=stageRoot?.let{"-C "+shellQuote(it)+" "}.orEmpty()
    return """set -eo pipefail
umask 077
test ! -L build
test ! -L build/astracode
mkdir -p build/astracode
frame=${d}(mktemp build/astracode/frame-XXXXXXXX)
temp=${d}(mktemp build/astracode/run-XXXXXXXX)
trap 'rm -f -- "${d}frame" "${d}temp"' EXIT
tar -cf - ${tarRoot}$archive | $transport | head -c 134234112 > "${d}frame"
hash=${d}(head -c 65 "${d}frame")
versions=${d}(head -c 11066 "${d}frame" | sed -n '2p')
printf '%s\n' "${d}hash" | grep -Eq '^[a-f0-9]{64}$'
test "${d}(printf '%s' "${d}versions" | wc -c)" -le 11000
tail -n +3 "${d}frame" > "${d}temp"
test -s "${d}temp"
test "${d}(wc -c < "${d}temp")" -le 134217728
test "${d}(sha256sum -- "${d}temp" | cut -d ' ' -f 1)" = "${d}hash"
ln -- "${d}temp" ${shellQuote(destination)}
printf 'ASTRA_WORKER_ARTIFACT %s %s\n' ${shellQuote(destination)} "${d}hash"
printf 'ASTRA_WORKER_TOOLCHAIN %s\n' "${d}versions"
"""
}

internal suspend fun DevelopmentRun.runWorker(cfg:Map<String,String>):String {
    val evidence=runWorkerArtifact(cfg)
    return "Verified worker artifact "+evidence.path+" · SHA-256 "+evidence.sha256+"\nObserved remote tools:\n"+evidence.versions.take(2000)
}
internal suspend fun DevelopmentRun.runWorkerArtifact(cfg:Map<String,String>):WorkerArtifactEvidence {
    val root=projectRoot()
    val worker=BuildWorkerDestination(cfg["host"].orEmpty().trim(),cfg["image"].orEmpty().trim(),cfg["engine"] ?: "podman")
    val script=cfg.getValue("compile")+"\n"+cfg.getValue("verify")
    val output=checkedOutput(cfg.getValue("output"))
    val sources=withContext(Dispatchers.IO){
        projectSources(storage).filterKeys{runCatching{remoteDevPath(it)}.isSuccess && it !in setOf("astra-build-receipt.json","astra-build-provenance.dsse.json")}
    }
    val stage=withContext(Dispatchers.IO){java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(),"astra-worker-snapshot-").toFile().canonicalFile}
    try{
        val manifest=withContext(Dispatchers.IO){
            val files=linkedMapOf<String,String>();var total=0L
            sources.forEach{(path,text)->
                val bytes=text.toByteArray();total+=bytes.size;require(total<=16L*1024*1024)
                val dest=File(stage,remoteDevPath(path));dest.parentFile?.mkdirs();dest.writeBytes(bytes);if(File(root,path).canExecute())dest.setExecutable(true,true)
                files[path]=cacheDigest(bytes.inputStream())
            }
            listOf("gradlew","gradle/wrapper/gradle-wrapper.jar","android/gradlew","android/gradle/wrapper/gradle-wrapper.jar").forEach{path->
                val source=File(root,path);if(source.isFile && source.canonicalFile==source.absoluteFile && source.length() in 1..1024*1024){
                    val bytes=source.readBytes();total+=bytes.size;require(total<=16L*1024*1024)
                    val dest=File(stage,path);dest.parentFile?.mkdirs();dest.writeBytes(bytes);if(source.canExecute())dest.setExecutable(true,true);files[path]=cacheDigest(bytes.inputStream())
                }
            }
            val entries=requireNotNull(chatSnapshot(storage)){"Could not inspect binary source assets."}
            entries.forEach{(path,entry)->
                val extension=path.substringAfterLast('.',"").lowercase()
                if(path !in files && extension in setOf("png","jpg","jpeg","webp","gif","ttf","otf","woff","woff2","mp3","wav","ogg","mp4","aar") && runCatching{remoteDevPath(path)}.isSuccess){
                    val source=File(root,path)
                    require(source.canonicalFile==source.absoluteFile && source.isFile && entry.sizeBytes in 1..4L*1024*1024){"Unsupported or oversized binary build input: $path"}
                    val bytes=java.nio.file.Files.newInputStream(source.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS).use{it.readBytes()}
                    require(bytes.size.toLong()==entry.sizeBytes);total+=bytes.size;require(total<=16L*1024*1024)
                    val dest=File(stage,path);dest.parentFile?.mkdirs();dest.writeBytes(bytes);files[path]=cacheDigest(bytes.inputStream())
                }
            }
            require(files.isNotEmpty() && files.size<=2000)
            files
        }
        val receipt=java.util.UUID.randomUUID().toString().replace("-","").take(12)
        val cmd=workerScript(worker.host,worker.image,worker.engine,manifest.keys.toList(),script,output,receipt,stage.absolutePath)
        check(gate.review("Send "+manifest.size+" reviewed files to "+worker.label+"?",
            "Trusted disposable worker; build scripts may access worker/network. Exact staged content fingerprint "+sourceFingerprint(sources)+"\n"+
                script+"\n"+manifest.entries.joinToString("\n"){it.key+" · "+it.value}+
                "\nIncludes bounded common image/font/media/AAR assets and Gradle wrapper when present; unsupported binary inputs excluded. No local project source mutation.","Run build"))
        withContext(Dispatchers.IO){manifest.forEach{(path,sha)->val file=File(stage,path);require(file.canonicalFile==file.absoluteFile && file.inputStream().use{cacheDigest(it)}==sha)}}
        val result=dispatchReviewedWorkerScript(root,stage,cmd)
        require(result.ok){"Worker build or artifact verification failed. No automatic retry."}
        val evidence=parseWorkerResult(result.text)
        require(ChatTool.READ in enabled()){"Read scope changed; evidence not inspected."}
        val expected="build/astracode/worker-$receipt-"+output.substringAfterLast('/')
        require(evidence.path==expected)
        withContext(Dispatchers.IO){
            val artifact=freshFile(root,evidence.path,0)
            require(artifact.inputStream().use{digestStream(it)}==evidence.sha256)
            manifest.forEach{(path,sha)->val current=File(root,path);require(current.canonicalFile==current.absoluteFile&&current.isFile&&current.length()<=16L*1024*1024&&current.inputStream().use{cacheDigest(it)}==sha){"Local input changed during remote build: $path"}}
            val record=buildRecord(sources,script,evidence.versions,mapOf(evidence.path to evidence.sha256))+
                mapOf("InputIntegrity" to "Exact reviewed snapshot transferred; checked local input hashes unchanged after return; remote build input mutation not independently observed",
                    "Worker" to worker.label,"SourceTransferManifest" to manifest.toSortedMap().entries.joinToString("\n"){it.key+" · "+it.value}.let{full->"Snapshot manifest SHA-256 "+cacheDigest(full.byteInputStream())+" · "+manifest.size+" entries\n"+full.take(90000)+(if(full.length>90000)"\n[Manifest excerpt; digest covers complete reviewed manifest.]" else "")})
            records.save("build-record",record)
        }
        return evidence
    }finally{withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
}

internal fun probeScript(profile:DevProfile):String {
    val required=when(profile) {
        DevProfile.NATIVE -> "java javac"
        DevProfile.FLUTTER -> "flutter"
        DevProfile.REACT -> "node npm java"
        DevProfile.WEB -> "node npm"
        DevProfile.PYTHON -> "python"
    }
    return "for tool in $required; do command -v \"\$tool\" >/dev/null || echo MISSING-\$tool; done\n"+
        (if (profile==DevProfile.NATIVE || profile==DevProfile.REACT)
            "test -d \"\${ANDROID_HOME:-\${ANDROID_SDK_ROOT:-/missing}}/platforms\" || test -f local.properties || echo MISSING-sdk\n" else "")+
        "echo ASTRA-PROBE-DONE"
}

internal suspend fun DevelopmentRun.hybridBuild(profile:DevProfile,settings:Map<String,String>):String {
    projectRoot()
    val probe=command(envScript(settings)+probeScript(profile))
    check(probe.ok && "ASTRA-PROBE-DONE" in probe.text) { "Local tool detection failed" }
    val missing=probe.text.lines().filter { it.startsWith("MISSING-") }.map { it.removePrefix("MISSING-") }
    if (missing.isEmpty()) {
        event("Hybrid build · local tools found")
        return "Built locally\n"+recordedBuild(settings,false)
    }
    require(!settings["host"].isNullOrBlank() || !settings["image"].isNullOrBlank()) {
        "Missing local tools · "+missing.joinToString()+". Install them or set a worker below."
    }
    event("Hybrid build · missing "+missing.joinToString())
    return "Worker result\n"+runWorker(settings)
}

/** Unsigned local receipt of observations, not a signed supply-chain attestation. */
internal fun buildProvenanceReceipt(record: Map<String,String>): String {
    require(record.keys.containsAll(setOf("Sources","Dependencies","Manifests","Commands","Toolchain","Outputs"))) { "Record a build first." }
    require(record.values.sumOf { it.length } <= 160_000 && record.values.all { cleaned(it) == it })
    val evidence = JSONObject()
    listOf("Sources","Dependencies","Manifests","Commands","Toolchain","Outputs","SourceAfter","InputIntegrity","Worker","SourceTransferManifest").forEach { field ->
        record[field]?.let { evidence.put(field,it) }
    }
    return JSONObject().put("format","astracode-build-receipt-1").put("issuer","AstraCode local recorder")
        .put("verified",if(record["Worker"]==null)"Observed local command success and artifact digest; not a signed or remote attestation" else "Observed selected worker success, remote-reported digest verified locally; no independent remote attestation")
        .put("scope","Bounded eligible saved sources and observed tool version output. Untracked, generated, unexamined binary and other inputs are not guaranteed. Worker remote source mutation is not independently observed.")
        .put("sourceIntegrity",record["InputIntegrity"] ?: "Unknown: older receipt without a post-build source check")
        .put("evidence",evidence).toString(2)
}
