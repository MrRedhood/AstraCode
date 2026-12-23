package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AdaptiveReasoningBudgetTest {
    @Test fun structuralDifficultySelectsDifferentInitialEnvelopes() {
        val quick=initialReasoningAllowance("Fix typo",MissionSpec(target=GoalTarget.CUSTOM),120000)
        assertEquals(ReasoningTier.QUICK,quick.tier)
        assertEquals(8,quick.requestLimit)
        assertEquals(40000,quick.tokenLimit)
        val normal=initialReasoningAllowance("Build screen",MissionSpec(),120000)
        assertEquals(ReasoningTier.STANDARD,normal.tier)
        val complex=initialReasoningAllowance("Migrate architecture, database, authentication and release",MissionSpec(),120000)
        assertEquals(ReasoningTier.COMPLEX,complex.tier)
        assertEquals(120000,complex.tokenLimit)
    }
    @Test fun observedUsageExpandsButNeverRaisesHardLimits() {
        val plan=ReasoningAllowance(ReasoningTier.QUICK,130000)
        assertEquals(plan,plan.fit(8,40000))
        assertEquals(ReasoningTier.STANDARD,plan.fit(9,40000).tier)
        assertEquals(ReasoningTier.STANDARD,plan.fit(3,50000).tier)
        val expanded=plan.fit(17,110000)
        assertEquals(ReasoningTier.COMPLEX,expanded.tier)
        assertEquals(24,expanded.requestLimit)
        assertEquals(130000,expanded.tokenLimit)
        assertEquals(expanded,expanded.fit(100,9_000_000))
        val tiny=ReasoningAllowance(ReasoningTier.QUICK,10000)
        assertEquals(tiny,tiny.fit(3,500000))
        assertEquals(10000,tiny.fit(18,70000).tokenLimit)
    }
    @Test fun savedAdaptiveMissionKeepsTierAndLegacyDefaultsStillRestore() {
        val state=MissionState(MissionSpec(adaptiveBudget=true),"Goal","identity",reasoningTier=ReasoningTier.STANDARD)
        assertEquals(state,MissionState.restore(state.snapshot()))
        val legacy=MissionState(MissionSpec(),"Goal","identity")
        assertEquals(legacy,MissionState.restore(legacy.snapshot()-"adaptiveBudget"-"reasoningTier"))
    }
}
