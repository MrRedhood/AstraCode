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
    val missing = buildList {
        if (unmetExplicitRequirements(requirements).isNotEmpty()) add("Explicit acceptance checks")
        if (spec.consensusReview && !consensusSatisfied(consensusReviews,authorRoutes)) add("Agreement of two distinct independent reviewer routes")
        if (!checks.buildExited) add("Successful build command")
        if (!checks.testsExited) add("Successful test command")
        if(spec.remoteBuild&&checks.remoteWorker.isNullOrBlank())add("Selected remote worker evidence")
        if (spec.android && (checks.unitCount ?: 0) < 1) add("Fresh passing unit-test report")
        if (spec.android && artifacts.none { (path, _) -> path.endsWith(".apk") }) add("Debug APK evidence")
        if (spec.target == GoalTarget.BUNDLE && artifacts.none { (path, _) -> path.endsWith(".aab") }) add("Bundle evidence")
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
