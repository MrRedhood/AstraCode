package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class InterventionLedgerTest {
    @Test fun distinguishesLiveAndInterruptedWithoutPersistingReviewBody() {
        val old = Intervention("old","Build request","Development",100L,"previous",false)
        val live = Intervention("live","Read source","Chat",200L,"current",false)
        val cancelled = Intervention("cancelled","Tool review","Development",300L,"current",true)
        val rows = listOf(old,live,cancelled).associate { it.id to it.encode() }
        val restored = unresolvedInterventions(rows,"current")
        assertEquals(listOf("cancelled","live","old"),restored.map { it.id })
        assertEquals(listOf(true,false,true),restored.map { it.interrupted })
        assertFalse(rows.values.any { it.contains("body") })
        val fake = "sk-" + "A".repeat(25)
        assertFalse(interventionTitle("Approve $fake").contains(fake))
    }
}
