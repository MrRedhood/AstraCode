package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AgentRankingTest {
    private val agent=AgentRecipe("Fixture","Inspect files","LIST")
    @Test fun onlyActualLiteralAcceptanceEvidenceCounts() {
        val ok=agentRankingSample(agent,"expected",ToolOutcome("expected",true),1,100,123)
        assertNotNull(ok)
        assertTrue(requireNotNull(ok).passed)
        assertFalse(requireNotNull(agentRankingSample(agent,"expected",ToolOutcome("different",true),1,200,124)).passed)
        assertFalse(requireNotNull(agentRankingSample(agent,"expected",ToolOutcome("expected",false),1,200,124)).passed)
        assertNull(agentRankingSample(agent,"",ToolOutcome("expected"),1,100,123))
        assertNull(agentRankingSample(agent,"expected",null,1,100,123))
        assertNull(agentRankingSample(agent,"expected",ToolOutcome("expected",true,true),1,100,123))
        assertNull(agentRankingSample(agent,"expected",ToolOutcome("expected"),0,100,123))
        val revised=agentRankingSample(agent.copy(recipe="READ sample.txt"),"expected",ToolOutcome("expected"),1,100,123)
        assertNotEquals(ok!!.revision,revised!!.revision)
    }
    @Test fun durableAggregateRanksOnlySufficientSampleRevisions() {
        val sample=requireNotNull(agentRankingSample(agent,"expected",ToolOutcome("expected"),1,100,123))
        var records=emptyMap<String,String>()
        repeat(2) { records=updateAgentRankings(records,sample) }
        records=updateAgentRankings(records,sample.copy(passed=false,elapsedMs=400,at=125))
        val other=sample.copy(name="Other",revision="a".repeat(64),passed=true,elapsedMs=10)
        records=updateAgentRankings(records,other)
        val ranked=rankAgentRows(decodeAgentRankings(records))
        assertEquals("Fixture",ranked.first().name)
        assertEquals(3,ranked.first().attempts)
        assertEquals(2,ranked.first().passed)
        assertEquals(66,ranked.first().rate)
        assertEquals(200L,ranked.first().averageMs)
        assertEquals("Other",ranked.last().name)
        assertFalse(records.values.joinToString().contains("expected"))
    }
}
