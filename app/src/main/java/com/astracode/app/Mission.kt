package com.astracode.app

import java.io.File
import org.json.JSONObject

internal enum class GoalTarget(val title: String) {
    APK("Android APK"), BUNDLE("APK + AAB"), NODE("Node.js"), PYTHON("Python"), CUSTOM("Custom")
}

internal enum class MissionPhase(val title: String) {
    PREPARE("Check environment"), PLAN("Plan tasks"), IMPLEMENT("Delegate"), APPLY("Apply edits"),
    BUILD("Build"), TEST("Test"), DEVICE("Check device"), REVIEW("Verify"), DONE("Verified")
}

internal data class MissionSpec(
    val target: GoalTarget = GoalTarget.APK,
    val setup: Boolean = false,
    val resume: Boolean = false,
    val device: Boolean = false,
    val journey: String = "",
    val module: String = "app",
    val criteria: String = "",
    val suggestChecks: Boolean = false,
    val adaptiveBudget: Boolean = false,
    val consensusReview: Boolean = false,
    val allowFailover:Boolean=false,
    val capabilityRouter:Boolean=false,
    val remoteWorker:String="",
    val visualBaselineSha:String="",val visualChannelTolerance:Int=12,val visualChangedBps:Int=200
) {
    val android get() = target == GoalTarget.APK || target == GoalTarget.BUNDLE
    val remoteBuild get()=remoteWorker.isNotBlank()
    fun validate() {
        require(module.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Use a single Android module name" }
        require(!device || android)
        require(visualChannelTolerance in 0..100 && visualChangedBps in 0..10000)
        if(visualBaselineSha.isNotBlank())require(android&&device&&visualBaselineSha.matches(Regex("[a-f0-9]{64}"))){ "Visual regression requires a pinned baseline and an Android device check." }
        else require(visualChannelTolerance==12 && visualChangedBps==200)
        if(remoteBuild){require(android&&!setup&&remoteWorker.length<=600);BuildWorkerDestination.decode(JSONObject(remoteWorker))}
        require(!suggestChecks || (device && journey.isBlank()))
        require(!device || journey.isBlank() || journey.lines().filter(String::isNotBlank).let { lines ->
            lines.size in 1..10 && lines.all { it.matches(Regex("(Tap|Expect) [^\\p{Cntrl}]{1,100}")) } && lines.last().startsWith("Expect ")
        }) { "Use Tap or Expect followed by a visible label. End with Expect. Maximum 10 steps." }
        require(cleaned(journey) == journey && cleaned(criteria) == criteria) { "Remove sensitive values from the mission" }
    }
    fun commands(wrapper: Boolean, customBuild: String, customTest: String): Pair<String,String> {
        validate()
        val gradle = if (wrapper) "sh gradlew" else "gradle"
        val flags = "--no-daemon --max-workers=2 --rerun-tasks"+if(remoteBuild)"" else " -Pandroid.aapt2FromMavenOverride=\"\$PREFIX/bin/aapt2\""
        return when (target) {
            GoalTarget.APK, GoalTarget.BUNDLE -> "$gradle $flags :$module:assembleDebug" +
                (if (target == GoalTarget.BUNDLE) " :$module:bundleDebug" else "") to "$gradle $flags :$module:testDebugUnitTest"
            GoalTarget.NODE -> "if test -f package-lock.json; then npm ci; else npm install --no-package-lock; fi && npm run build --if-present" to "npm test"
            GoalTarget.PYTHON -> "python -m compileall -q -x '(/venv/|/.venv/)' ." to
                "python -c 'import unittest,sys; r=unittest.TextTestRunner().run(unittest.defaultTestLoader.discover(\".\")); sys.exit(0 if r.wasSuccessful() and r.testsRun>len(r.skipped) else 1)'"
            GoalTarget.CUSTOM -> customBuild to customTest
        }
    }
    fun packages(wrapper: Boolean): Map<String,String> = buildMap {
        if (android) {
            put("javac","openjdk-17")
            put("aapt2","aapt2")
            if (!wrapper) put("gradle","gradle")
            if (device) put("adb","android-tools")
        }
        if (target == GoalTarget.NODE) { put("node","nodejs-lts"); put("npm","nodejs-lts") }
        if (target == GoalTarget.PYTHON) put("python","python")
    }
}

// The session is scoped to an encrypted ProjectRecords directory. No keys or tool approvals are serialized.
internal data class MissionState(
    val spec: MissionSpec, val request: String, val identity: String,
    val phase: MissionPhase = MissionPhase.PREPARE, val pass: Int = 0,
    val plan: String = "", val wave: Int = 0, val staged: Map<String,String> = emptyMap(),
    val sourceId: String = "", val failure: String = "", val evidence: List<String> = emptyList(),
    val running: Boolean = true, val calls: Int = 0, val commands: Int = 0, val tokens: Long = 0,
    val recovery: Boolean = false, val build: String = "", val tests: String = "",
    val artifacts: Map<String,String> = emptyMap(),
    val checks: MissionCheckEvidence = MissionCheckEvidence(),
    val validatedWorkers: Set<Int> = emptySet(),
    val assignmentGraph: List<MissionGraphTask> = emptyList(),
    val requirements: List<MissionRequirementEvidence> = emptyList(),
    val reasoningTier: ReasoningTier? = null,
    val authorRoutes: Set<String> = emptySet(),
    val consensusReviews: List<MissionConsensusEvidence> = emptyList(),
    val failovers:Int=0,
    val handoffReceipts:List<MissionHandoffReceipt> = emptyList(),
    val authorProvenanceId:String = "",
    val reviewChecklist:MissionReviewChecklist? = null,
    val singleChecklistReview:MissionConsensusEvidence? = null,
    val reviewChecklistInvalidated:Boolean = false,
    val reviewChecklistConfirmed:Boolean = false,
    val usageJournalRequired:Boolean = false,
) {
    init {
        validateMissionBusReceipts(handoffReceipts,assignmentGraph,validatedWorkers)
        require(authorProvenanceId.isEmpty()||validMissionAuthorProvenanceId(authorProvenanceId))
        require(!usageJournalRequired||validMissionAuthorProvenanceId(authorProvenanceId))
    }
    val canResumeAutomatically get() = running && spec.resume && usageJournalRequired && authorProvenanceId.isNotBlank() && phase in setOf(
        MissionPhase.PLAN, MissionPhase.IMPLEMENT)
    fun snapshot(): Map<String,String> = mapOf(
        "target" to spec.target.name,"setup" to spec.setup.toString(),"auto" to spec.resume.toString(),
        "suggestChecks" to spec.suggestChecks.toString(),"adaptiveBudget" to spec.adaptiveBudget.toString(),"consensusReview" to spec.consensusReview.toString(),"allowFailover" to spec.allowFailover.toString(),"capabilityRouter" to spec.capabilityRouter.toString(),"device" to spec.device.toString(),"journey" to spec.journey,"module" to spec.module,"criteria" to spec.criteria,
        "remoteWorker" to spec.remoteWorker,"request" to request,"identity" to identity,"phase" to phase.name,"pass" to pass.toString(),
        "plan" to plan,"wave" to wave.toString(),"staged" to JSONObject(staged).toString(),
        "source" to sourceId,"failure" to failure,"evidence" to org.json.JSONArray(evidence).toString(),
        "running" to running.toString(),"calls" to calls.toString(),"commands" to commands.toString(),
        "tokens" to tokens.toString(),"recovered" to recovery.toString(),"build" to build,"tests" to tests,
        "artifacts" to JSONObject(artifacts).toString(),
        "checkBuild" to checks.buildExited.toString(),"checkTests" to checks.testsExited.toString(),
        "checkUnitCount" to (checks.unitCount?.toString() ?: ""),"checkDevice" to checks.device.name,"checkWorker" to checks.remoteWorker.orEmpty(),
        "validatedWorkers" to validatedWorkers.sorted().joinToString(","),
        "assignmentGraph" to encodeMissionGraph(assignmentGraph),
        "requirements" to encodeMissionRequirements(requirements),"reasoningTier" to reasoningTier?.name.orEmpty(),
        "authorRoutes" to authorRoutes.sorted().joinToString(","),"authorProvenanceId" to authorProvenanceId,"reviewChecklist" to reviewChecklist?.encode().orEmpty(),"singleChecklistReview" to encodeConsensusEvidence(listOfNotNull(singleChecklistReview)),
        "reviewChecklistInvalidated" to reviewChecklistInvalidated.toString(),"reviewChecklistConfirmed" to reviewChecklistConfirmed.toString(),
        "usageJournalRequired" to usageJournalRequired.toString(),
        "consensusReviews" to encodeConsensusEvidence(consensusReviews),"failovers" to failovers.toString(),"handoffReceipts" to encodeMissionBusReceipts(handoffReceipts)) +
        (if(spec.visualBaselineSha.isNotBlank())mapOf("visualBaseline" to spec.visualBaselineSha,"visualTolerance" to spec.visualChannelTolerance.toString(),"visualAllowed" to spec.visualChangedBps.toString())else emptyMap())+
        (checks.visual?.let{mapOf("checkVisual" to it.encode())} ?:emptyMap())
    companion object {
        fun restore(map: Map<String,String>): MissionState? {
            if (map.isEmpty()) return null
            fun get(key: String) = map.getValue(key)
            val spec = MissionSpec(GoalTarget.valueOf(get("target")),get("setup").toBoolean(),get("auto").toBoolean(),
                get("device").toBoolean(),get("journey"),get("module"),get("criteria"),map["suggestChecks"].toBoolean(),map["adaptiveBudget"]=="true",map["consensusReview"]=="true",map["allowFailover"]=="true",map["capabilityRouter"]=="true",map["remoteWorker"].orEmpty(),map["visualBaseline"].orEmpty(),map["visualTolerance"]?.toInt() ?:12,map["visualAllowed"]?.toInt() ?:200)
            spec.validate()
            val files = JSONObject(get("staged"))
            val artifacts = JSONObject(map["artifacts"] ?: "{}")
            val proof = org.json.JSONArray(get("evidence"))
            return MissionState(spec,get("request"),get("identity"),MissionPhase.valueOf(get("phase")),get("pass").toInt(),
                get("plan"),get("wave").toInt(),files.keys().asSequence().associateWith(files::getString),
                get("source"),get("failure"),List(proof.length()) { proof.getString(it) },get("running").toBoolean(),
                get("calls").toInt(),get("commands").toInt(),get("tokens").toLong(),get("recovered").toBoolean(),get("build"),get("tests"),
                artifacts.keys().asSequence().associateWith(artifacts::getString),
                MissionCheckEvidence(map["checkBuild"] == "true",map["checkTests"] == "true",
                    map["checkUnitCount"]?.toIntOrNull()?.takeIf { it > 0 },
                    MissionDeviceEvidence.entries.firstOrNull { it.name == map["checkDevice"] } ?: MissionDeviceEvidence.NotRecorded,map["checkWorker"]?.takeIf{it.isNotBlank()},map["checkVisual"]?.let{MissionVisualEvidence.decode(it)}),
                map["validatedWorkers"].orEmpty().split(",").filter(String::isNotEmpty)
                    .map { it.toInt().also { ordinal -> require(ordinal in 0..3) } }.toSet(),
                decodeMissionGraph(map["assignmentGraph"]),decodeMissionRequirements(map["requirements"]),
                map["reasoningTier"]?.takeIf(String::isNotBlank)?.let { ReasoningTier.valueOf(it) },
                map["authorRoutes"].orEmpty().split(',').filter { it.isNotBlank() }.toSet().also { routes ->
                    require(routes.size<=24 && routes.all { it.matches(Regex("[a-f0-9]{64}")) })
                },decodeConsensusEvidence(map["consensusReviews"]),map["failovers"]?.toInt()?.also { require(it in 0..MAX_MISSION_FALLBACKS) } ?:0,decodeMissionBusReceipts(map["handoffReceipts"]),map["authorProvenanceId"].orEmpty(),
                map["reviewChecklist"]?.takeIf(String::isNotBlank)?.let{MissionReviewChecklist.decode(it)},
                decodeConsensusEvidence(map["singleChecklistReview"]).also{require(it.size<=1)}.singleOrNull(),map["reviewChecklistInvalidated"]=="true",map["reviewChecklistConfirmed"]=="true",map["usageJournalRequired"]=="true")
        }
    }
}

internal fun sourceFingerprint(sources: Map<String,String>) = contentId(
    sources.toSortedMap().entries.joinToString("\n") { (path,text) ->
        path.length.toString() + ":" + path + ":" + contentId(text.toByteArray())
    }.toByteArray())

internal fun dependencyRetry(script: String, output: String): String? {
    val reason = output.lowercase()
    if (listOf("unauthorized","forbidden","credentials","certificate","401","403","no space left","out of memory","permission denied","java heap space","command not found","sdk location not found").any { it in reason }) return null
    val dependency = listOf("could not resolve","could not download","zip end header","corrupt","could not find",
        "econnreset","timed out","eai_again","eintegrity").any { it in reason }
    if (!dependency) return null
    return when {
        script.startsWith("sh gradlew ") || script.startsWith("gradle ") -> "$script --refresh-dependencies"
        script.startsWith("if test -f package-lock.json;") -> "npm cache verify && { $script; }"
        else -> null
    }
}

internal fun freshFile(root: File,path: String,since: Long): File {
    val file = File(root,path)
    require(file.canonicalFile == file && file.isFile && file.length() > 0 && file.lastModified() >= since - 1500) {
        "Missing or stale output · $path"
    }
    return file
}

internal fun testReport(root: File, module: String, since: Long): Int {
    val folder = File(root,"$module/build/test-results/testDebugUnitTest")
    require(folder == folder.canonicalFile)
    val files = folder.listFiles().orEmpty().filter { it.name.startsWith("TEST-") && it.extension == "xml" }
    require(files.size <= 2000)
    var passed = 0
    for (file in files) {
        if (file.lastModified() < since-1500) continue
        require(file.canonicalFile == file && file.isFile)
        val header = file.bufferedReader().use { it.readTextPrefix(4096) }
        val suite = requireNotNull(Regex("<testsuite\\s+[^>]*>").find(header)) { "Invalid test report" }.value
        fun count(name: String): Int = requireNotNull(Regex("""\s$name="(\d+)"""").find(suite)?.groupValues?.get(1)?.toIntOrNull())
        require(count("failures") == 0 && count("errors") == 0) { "Test report contains failures" }
        val executed = count("tests") - count("skipped")
        require(executed in 0..100000)
        passed += executed
    }
    require(passed > 0) { "No passing unit tests found. Add runnable regression tests in $module/src/test and a test dependency." }
    return passed
}

private fun java.io.Reader.readTextPrefix(size: Int): String {
    val chars = CharArray(size)
    var n = 0
    while (n < size) {
        val read = read(chars,n,size-n)
        if (read <= 0) break
        n += read
    }
    return String(chars,0,n)
}

internal suspend fun checkBundle(file: File) {
    verifyReturnedBuildArchive(file, "aab")
}

internal fun MissionSpec.proposedChecks(reply: String): String {
    require(suggestChecks && device)
    val steps = jsonReply(reply).getJSONArray("steps")
    require(steps.length() in 1..10) { "Expected one to ten screen checks." }
    val checks = List(steps.length()) { index ->
        val step = steps.get(index) as String
        require(step.isNotBlank() && step.lines().size == 1)
        step
    }.joinToString("\n")
    copy(suggestChecks = false,journey = checks).validate()
    return checks
}
