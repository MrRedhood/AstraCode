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
    @Test fun providerMeteredSubsetIncludesFailedAttemptWithoutInventingUnknownUsage() {
        val label="API / model"
        var rows=updateDevelopmentUsage(emptyMap(),label,100,false)
        rows=updateDevelopmentOutcome(rows,label,0,false,com.astracode.connectors.AiTokenUsage(80,10,estimatedCostUsd=.004))
        rows=updateDevelopmentUsage(rows,label,50,false)
        rows=updateDevelopmentOutcome(rows,label,12,true,null)
        val count=DevelopmentUsageCount.decode(rows.values.single())
        assertEquals(2L,count.attempted)
        assertEquals(2L,count.settled)
        assertEquals(1L,count.replies)
        assertEquals(80L,count.inputReported)
        assertEquals(1L,count.inputCount)
        assertEquals(10L,count.outputReported)
        assertEquals(1L,count.pricedCount)
        assertEquals(.004,count.costUsd,0.0)
        assertTrue(renderDevelopmentUsage(rows).contains("for 1/2 requests"))
        val old=DevelopmentUsageCount.decode("""{"attempted":2,"replies":1,"input":30,"output":7}""")
        assertEquals(1L,old.settled)
        assertEquals(0L,old.pricedCount)
        assertTrue(runCatching { updateDevelopmentOutcome(rows,label,0,false,null) }.isFailure)
    }
    @Test fun overflowsNewRoutesWithoutDroppingAttemptsAndRejectsUnmatchedReplies() {
        var rows = emptyMap<String,String>()
        repeat(60) { i -> rows=updateDevelopmentUsage(rows,"route $i",1,false) }
        assertEquals(49,rows.size)
        assertEquals(60L,rows.values.sumOf { DevelopmentUsageCount.decode(it).attempted })
        assertTrue(runCatching { updateDevelopmentUsage(emptyMap(),"missing",1,true) }.isFailure)
    }
}
