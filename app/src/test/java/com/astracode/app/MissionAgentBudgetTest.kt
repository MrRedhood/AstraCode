package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class MissionAgentBudgetTest{
    @Test fun reservesBeforeRequestsAndResumeCannotReset(){
        val key="a".repeat(64)
        val config=AgentBudgetConfig(2,32000,60,10000,4)
        val original=MissionAgentBudgetLedger(key,config)
        val a=original.reserve("pass0:worker0",4000,4000,5000)
        val b=a.reserve("pass0:worker0",1000,2000,3000)
        assertEquals(2,b.agents.getValue("pass0:worker0").requests)
        assertEquals(11000L,b.agents.getValue("pass0:worker0").tokens)
        assertTrue(runCatching{b.reserve("pass0:worker0",1,1,1)}.isFailure)
        assertTrue(runCatching{b.reserve("pass0:worker1",1,1,2001)}.isFailure)
        assertTrue(runCatching{b.reserve("pass0:worker1",1,1,null)}.isFailure)
        assertEquals(b,MissionAgentBudgetLedger.restore(key,config,b.encode()))
        assertTrue(runCatching{MissionAgentBudgetLedger.restore(key,config.copy(requests=3),b.encode())}.isFailure)
    }
    @Test fun optionalUnknownCostAndTokenEnvelope(){
        val config=AgentBudgetConfig(4,8000,60,0)
        val state=MissionAgentBudgetLedger("b".repeat(64),config).reserve("control:plan",3000,4000,null)
        assertEquals(0L,state.agents.getValue("control:plan").costMicros)
        assertTrue(runCatching{state.reserve("control:plan",1000,1000,null)}.isFailure)
        assertEquals(1L,estimatedMicros(0.0000001))
        assertNull(estimatedMicros(Double.NaN))
    }
}
