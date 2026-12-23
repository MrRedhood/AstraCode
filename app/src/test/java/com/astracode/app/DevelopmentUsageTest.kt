package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DevelopmentUsageTest {
    @Test fun recordsAttemptsAndReturnedRepliesSeparatelyAndRetainsOnlyAggregateEstimates() {
        var rows = updateDevelopmentUsage(emptyMap(),"Provider / model · specialist",10,false)
        rows = updateDevelopmentUsage(rows,"Provider / model · specialist",20,false)
        rows = updateDevelopmentUsage(rows,"Provider / model · specialist",7,true)
        val count = DevelopmentUsageCount.decode(rows.values.single())
        assertEquals(2L,count.attempted)
        assertEquals(1L,count.replies)
        assertEquals(30L,count.input)
        assertEquals(7L,count.output)
        assertTrue(renderDevelopmentUsage(rows).contains("2 attempts, 1 returned replies"))
        assertEquals(3L,developmentTokenEstimate("123456789"))
    }
    @Test fun overflowsNewRoutesWithoutDroppingAttemptsAndRejectsUnmatchedReplies() {
        var rows = emptyMap<String,String>()
        repeat(60) { i -> rows=updateDevelopmentUsage(rows,"route $i",1,false) }
        assertEquals(49,rows.size)
        assertEquals(60L,rows.values.sumOf { DevelopmentUsageCount.decode(it).attempted })
        assertTrue(runCatching { updateDevelopmentUsage(emptyMap(),"missing",1,true) }.isFailure)
    }
}
