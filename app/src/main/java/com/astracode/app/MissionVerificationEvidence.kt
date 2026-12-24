package com.astracode.app

internal enum class MissionDeviceEvidence {
    NotRecorded, SignedLaunch, SignedJourney,
}

internal data class MissionCheckEvidence(
    val buildExited: Boolean = false,
    val testsExited: Boolean = false,
    val unitCount: Int? = null,
    val device: MissionDeviceEvidence = MissionDeviceEvidence.NotRecorded,
    val remoteWorker:String?=null,
    val visual:MissionVisualEvidence?=null,
)

internal fun MissionState.verificationLabels(): List<String> {
    if (checks == MissionCheckEvidence() && artifacts.isEmpty() && phase == MissionPhase.DONE)
        return listOf("This older run has no structured evidence. See the recorded details below.")
    return buildList {
        if(checks.remoteWorker!=null)add("Observed remote worker "+checks.remoteWorker+" · returned files independently checked locally")
        if (checks.buildExited) add("Build command exited 0")
        if (checks.testsExited) add("Test command exited 0")
        if (checks.unitCount != null) add("${checks.unitCount} passing unit tests in fresh reports")
        if (artifacts.isNotEmpty()) add("${artifacts.size} debug artifact digests recorded")
        when (checks.device) {
            MissionDeviceEvidence.SignedLaunch -> add("Matching APK launched on the authorized test device")
            MissionDeviceEvidence.SignedJourney -> add("Matching APK passed the UI checks on the authorized test device")
            MissionDeviceEvidence.NotRecorded -> if (spec.android) add(
                if (spec.device) "Requested device check has no passing result yet" else "Device checks not requested")
        }
        checks.visual?.let{visual->add((if(visual.passed)"Sampled visual comparison passed" else "Visual regression detected")+" · "+visual.changedBasisPoints/100.0+"% changed · baseline "+visual.baselineSha.take(12)+" · actual "+visual.actualSha.take(12))}
        if(spec.visualBaselineSha.isNotBlank() && checks.visual==null)add("Requested sampled visual comparison has no recorded result.")
        if (!checks.buildExited && !checks.testsExited && checks.unitCount == null && artifacts.isEmpty())
            add("No successful build or test result recorded yet")
        else if (checks.testsExited && checks.unitCount == null)
            add("An exit code does not prove how many tests ran")
    }
}

internal fun MissionState.requiresDeviceJourney(): Boolean =
    spec.android && spec.device && (spec.journey.isNotBlank() || spec.suggestChecks)

internal data class VerificationCoverage(val label: String, val missing: List<String>)

internal fun MissionState.verificationCoverage(): VerificationCoverage {
    val reviewerChecklistSatisfied=missionChecklistSatisfied(this)
    val missing = buildList {
        if (unmetExplicitRequirements(requirements).isNotEmpty()||
            !explicitMissionRequirementCoverageSatisfied(spec.criteria,requirements)) add("Explicit acceptance checks")
        if(!reviewerChecklistSatisfied)add(
            if(reviewChecklist!=null&&!reviewChecklistConfirmed&&!reviewChecklistInvalidated)
                "Final source and artifact confirmation of reviewer assessments"
            else "Complete natural-language reviewer assessments for the recorded source evidence")
        if (spec.consensusReview && !consensusSatisfied(consensusReviews,authorRoutes)) add("Agreement of two distinct independent reviewer routes")
        if (!checks.buildExited) add("Successful build command")
        if (!checks.testsExited) add("Successful test command")
        if(spec.remoteBuild&&checks.remoteWorker.isNullOrBlank())add("Selected remote worker evidence")
        if (spec.android && (checks.unitCount ?: 0) < 1) add("Fresh passing unit-test report")
        if (spec.android && artifacts.none { (path, _) -> path.endsWith(".apk") }) add("Debug APK evidence")
        if (spec.target == GoalTarget.BUNDLE && artifacts.none { (path, _) -> path.endsWith(".aab") }) add("Bundle evidence")
        if(spec.visualBaselineSha.isNotBlank() && !missionVisualSatisfied(spec,checks))add("Pinned device visual regression check")
        if (spec.device) {
            if (requiresDeviceJourney() && checks.device != MissionDeviceEvidence.SignedJourney) add("Matching-APK UI checks")
            else if (checks.device == MissionDeviceEvidence.NotRecorded) add("Matching-APK launch")
        }
    }
    val label = when {
        missing.isNotEmpty() && !checks.buildExited && !checks.testsExited -> "No successful checks recorded"
        missing.isNotEmpty() -> "Partial verification"
        phase != MissionPhase.DONE || running -> "Checks recorded · mission not finished"
        checks.device == MissionDeviceEvidence.SignedJourney -> "Configured checks and device journey passed"
        checks.device == MissionDeviceEvidence.SignedLaunch -> "Configured checks and device launch passed"
        checks.unitCount == null -> "Configured commands passed · test count unknown"
        else -> "Configured checks passed"
    }
    return VerificationCoverage(label, missing)
}

internal data class MissionVisualEvidence(val baselineSha:String,val actualSha:String,val device:String,val pkg:String,
    val width:Int,val height:Int,val changedBasisPoints:Int,val meanChannelBasisPoints:Int,val tolerance:Int,val allowedBasisPoints:Int){
    init{
        require(baselineSha.matches(Regex("[a-f0-9]{64}"))&&actualSha.matches(Regex("[a-f0-9]{64}")))
        adbPrefix(device);checkedPackage(pkg)
        require(width in 1..16000 && height in 1..16000 && changedBasisPoints in 0..10000 && meanChannelBasisPoints in 0..10000 && tolerance in 0..100 && allowedBasisPoints in 0..10000)
    }
    val passed get()=changedBasisPoints<=allowedBasisPoints
    fun encode()=org.json.JSONObject().put("baseline",baselineSha).put("actual",actualSha).put("device",device).put("pkg",pkg).put("width",width).put("height",height)
        .put("changed",changedBasisPoints).put("mean",meanChannelBasisPoints).put("tolerance",tolerance).put("allowed",allowedBasisPoints).toString()
    companion object{
        fun decode(raw:String):MissionVisualEvidence{
            require(raw.length<=1000 && ContractJson(raw,maxChars=1000).parse() is Map<*,*>)
            val o=org.json.JSONObject(raw);require(o.keys().asSequence().toSet()==setOf("baseline","actual","device","pkg","width","height","changed","mean","tolerance","allowed"))
            return MissionVisualEvidence(o.getString("baseline"),o.getString("actual"),o.getString("device"),o.getString("pkg"),o.getInt("width"),o.getInt("height"),o.getInt("changed"),o.getInt("mean"),o.getInt("tolerance"),o.getInt("allowed"))
        }
    }
}
internal fun missionVisualSatisfied(spec:MissionSpec,checks:MissionCheckEvidence):Boolean{
    val evidence=checks.visual ?:return false
    return spec.device && spec.visualBaselineSha.isNotBlank() && evidence.baselineSha==spec.visualBaselineSha &&
        evidence.tolerance==spec.visualChannelTolerance && evidence.allowedBasisPoints==spec.visualChangedBps &&
        checks.device!=MissionDeviceEvidence.NotRecorded && evidence.passed
}
