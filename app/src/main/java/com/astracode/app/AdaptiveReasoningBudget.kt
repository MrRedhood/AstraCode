package com.astracode.app

internal enum class ReasoningTier(val requests: Int,val tokens: Int) {
    QUICK(8,40_000), STANDARD(16,100_000), COMPLEX(24,480_000)
}
internal data class ReasoningAllowance(val tier: ReasoningTier,val maxTokens: Int) {
    val requestLimit get()=tier.requests
    val tokenLimit get()=minOf(tier.tokens,maxTokens)
    init { require(maxTokens in 10_000..480_000) }
    fun fit(nextRequests: Int,estimatedTokens: Long): ReasoningAllowance {
        require(nextRequests>=0 && estimatedTokens>=0)
        var current=this
        val boundedNeed=minOf(estimatedTokens,maxTokens.toLong())
        while((nextRequests>current.requestLimit || boundedNeed>current.tokenLimit) && current.tier!=ReasoningTier.COMPLEX) {
            current=current.copy(tier=ReasoningTier.entries[current.tier.ordinal+1])
        }
        return current
    }
}

/** Local structural estimate, not provider reasoning traces or a prediction of billing/accuracy. */
internal fun initialReasoningAllowance(request:String,spec:MissionSpec,maxTokens:Int):ReasoningAllowance {
    val size=request.length+spec.criteria.length
    val criteria=spec.criteria.lines().count { it.isNotBlank() }
    val structuralSignals=Regex("(?i)\\b(?:architecture|migration|refactor|database|security|authentication|multi-agent|multiple|integration|performance|release)\\b")
        .findAll(request+"\n"+spec.criteria).map{it.value.lowercase()}.distinct().take(8).count()
    val tier=when {
        size>1800 || criteria>=7 || structuralSignals>=3 || spec.target==GoalTarget.BUNDLE && spec.device -> ReasoningTier.COMPLEX
        size>450 || criteria>=3 || structuralSignals>=1 || spec.android || spec.device -> ReasoningTier.STANDARD
        else -> ReasoningTier.QUICK
    }
    return ReasoningAllowance(tier,maxTokens)
}
