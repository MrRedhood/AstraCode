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
    val configured = cfg + benchSettings.filterKeys { it in setOf(ENV_PROFILE_KEY,ENV_ACTIVE_KEY) }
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

// A tar stream carries only explicitly reviewed files. The returned stream is the requested artifact.
internal fun workerScript(host:String,image:String,engine:String,paths:List<String>,script:String,output:String,receipt:String):String {
    require(host.isNotEmpty() || image.isNotEmpty()) { "Set a trusted SSH worker or a local container image" }
    require(host.isEmpty() || Regex("""(?:[A-Za-z0-9_][\w.-]*@)?[A-Za-z0-9][A-Za-z0-9.-]*""").matches(host))
    require(engine in setOf("docker","podman"))
    require(image.isEmpty() || image.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9./_:@-]{0,240}")))
    require(paths.isNotEmpty() && paths.size <= 2000 && paths.sumOf { it.length } < 60000)
    require(script.isNotBlank() && script.length <= 4000 && cleaned(script)==script)
    require(receipt.matches(Regex("[a-f0-9]{12}")))
    val destination = "build/astracode/worker-$receipt-"+checkedOutput(output).substringAfterLast('/')
    val archive = paths.joinToString(" ") { path ->
        require(path.matches(Regex("[a-zA-Z0-9_./ @+-]+")) && path.split('/').none { it==".." || it.startsWith(".") && it!=".gitignore" })
        shellQuote("./$path")
    }
    val job = """set -eu
work=$(mktemp -d)
trap 'rm -rf "${'$'}work"' EXIT
cd "${'$'}work"
tar -xf -
sh -ec ${shellQuote(script)} >&2
test -s '$output'
cat '$output'"""
    val action = if (image.isEmpty()) "sh -c " + shellQuote(job) else
        "$engine run --rm -i --cap-drop=ALL --security-opt=no-new-privileges --entrypoint sh $image -c " + shellQuote(job)
    val transport = if (host.isEmpty()) action else
        "ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=15 $host " + shellQuote(action)
    return """set -eo pipefail
mkdir -p build/astracode
temp=$(mktemp build/astracode/run-XXXXXXXX)
trap 'rm -f "${'$'}temp"' EXIT
tar -cf - $archive | $transport > "${'$'}temp"
test -s "${'$'}temp"
mv "${'$'}temp" '$destination'
sha256sum '$destination'"""
}

internal suspend fun DevelopmentRun.runWorker(cfg:Map<String,String>):String {
    val root = projectRoot()
    val host = cfg["host"].orEmpty().trim()
    val image = cfg["image"].orEmpty().trim()
    val files = withContext(Dispatchers.IO) {
        val chosen = projectSources(storage).keys.filter { !it.startsWith(".") && !it.contains("/.") &&
            it.substringAfterLast('/') !in setOf("google-services.json","gradle.properties.private","service-account.json") }.toMutableList()
        for (wrapper in listOf("gradlew","gradle/wrapper/gradle-wrapper.jar","android/gradlew","android/gradle/wrapper/gradle-wrapper.jar")) {
            if (File(root,wrapper).isFile) chosen.add(wrapper)
        }
        chosen.filter { val f = File(root,it); f.canonicalFile == f && f.isFile }.distinct()
    }
    val cmd = workerScript(host,image,cfg["engine"] ?: "podman",files,cfg.getValue("compile")+"\n"+cfg.getValue("verify"),
        cfg.getValue("output"),java.util.UUID.randomUUID().toString().replace("-","").take(12))
    require(gate.review("Send ${files.size} files to ${host.ifEmpty { "local container" }}?",
        "Use a trusted disposable worker. Build scripts can access the worker and network. Review files for secrets. Binary assets other than the wrapper are excluded.\n"+
            image+"\n"+cfg["compile"]+"\n"+cfg["verify"]+"\n"+files.joinToString("\n"),"Run build"))
    val result = command(cmd)
    check(result.ok) { result.text.takeLast(450) }
    return result.text.take(2500)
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
    listOf("Sources","Dependencies","Manifests","Commands","Toolchain","Outputs","SourceAfter","InputIntegrity").forEach { field ->
        record[field]?.let { evidence.put(field,it) }
    }
    return JSONObject().put("format","astracode-build-receipt-1").put("issuer","AstraCode local recorder")
        .put("verified","Observed local command success and artifact digest; not a signed or remote attestation")
        .put("scope","Bounded eligible saved sources and observed tool version output. Untracked, generated, binary and unexamined inputs are not guaranteed.")
        .put("sourceIntegrity",record["InputIntegrity"] ?: "Unknown: older receipt without a post-build source check")
        .put("evidence",evidence).toString(2)
}
