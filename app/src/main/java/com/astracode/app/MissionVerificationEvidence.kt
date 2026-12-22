package com.astracode.app

internal enum class MissionDeviceEvidence {
    NotRecorded, SignedLaunch, SignedJourney,
}

internal data class MissionCheckEvidence(
    val buildExited: Boolean = false,
    val testsExited: Boolean = false,
    val unitCount: Int? = null,
    val device: MissionDeviceEvidence = MissionDeviceEvidence.NotRecorded,
)

internal fun MissionState.verificationLabels(): List<String> {
    if (checks == MissionCheckEvidence() && artifacts.isEmpty() && phase == MissionPhase.DONE)
        return listOf("This older run has no structured evidence. See the recorded details below.")
    return buildList {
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
