package com.astracode.app

internal enum class MissionRecoveryKind { RepairSource, PauseEnvironment, PauseEvidence, PauseUnknown }
internal data class MissionRecoveryDecision(val kind:MissionRecoveryKind,val explanation:String)

// Decisions use observed results, not a model's claim that another command succeeded.
internal fun recoveryDecision(failure:String,reviews:List<MissionConsensusEvidence> = emptyList()):MissionRecoveryDecision {
    val text=failure.lowercase()
    fun any(vararg phrases:String)=phrases.any { it in text }
    if(reviews.any { it.verdict==ConsensusVerdict.UNAVAILABLE || it.verdict==ConsensusVerdict.INVALID })
        return MissionRecoveryDecision(MissionRecoveryKind.PauseEvidence,"A required reviewer was unavailable or returned invalid evidence.")
    if(reviews.any{row->row.assessments.any{it.verdict==MissionChecklistVerdict.INSUFFICIENT}})
        return MissionRecoveryDecision(MissionRecoveryKind.PauseEvidence,"A natural-language criterion lacks supporting evidence. Review the checks or scope before retrying; no speculative source edits.")
    if(any("permission denied","unauthorized","forbidden","authentication failed","invalid api key","certificate verify",
            "pkix path building","no space left on device","out of memory","java heap space","not enough memory",
            "sdk location not found","java_home is not set","command not found","no connected devices","device offline",
            "more than one device","device unauthorized","rate limit","too many requests","http 429","connection reset",
            "connection timed out","could not resolve all","could not download","could not resolve host","network is unreachable"))
        return MissionRecoveryDecision(MissionRecoveryKind.PauseEnvironment,"Resolve the observed permission, dependency, device, network or resource condition before retrying. No speculative source edits.")
    if(text.startsWith("independent acceptance checks not satisfied")) {
        if(any("unverified","device check","signed journey","signed launch"))
            return MissionRecoveryDecision(MissionRecoveryKind.PauseEvidence,"A requested check lacks evidence. Review the verification configuration.")
        return MissionRecoveryDecision(MissionRecoveryKind.RepairSource,"Replan against the unmet explicit acceptance checks; repeat all verification.")
    }
    if(text.startsWith("review did not pass"))
        return MissionRecoveryDecision(MissionRecoveryKind.RepairSource,"Replan against the recorded reviewer objections; repeat all verification.")
    if(any("no passing unit tests found","unresolved reference","cannot find symbol","syntaxerror","syntax error","type mismatch",
            "compilation error","compilation failed","assertionerror","assertion failed","tests failed:","there were failing tests",
            " test failed.","test report contains failures","failed assertion","expected:<","expected: <"))
        return MissionRecoveryDecision(MissionRecoveryKind.RepairSource,"Diagnose the recorded compiler or test failure, propose narrowly scoped edits and verify again.")
    if(any("output verification failed","missing or stale output","device test failed","reviewer evidence missing"))
        return MissionRecoveryDecision(MissionRecoveryKind.PauseEvidence,"The expected artifact or device evidence is missing or invalid. Review the verified output before retrying.")
    return MissionRecoveryDecision(MissionRecoveryKind.PauseUnknown,"No recognized source failure. Inspect the actual output; no speculative automatic repair.")
}
