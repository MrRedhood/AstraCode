package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class AdaptiveAgentResourceTest{
    @Test fun schedulerLimitsByActualResourcesWithoutIncreasingRequested(){
        val plentiful=AgentResourceObservation(8,3000,false,false,80,true)
        assertEquals(4,adaptiveAgentAllocation(4,plentiful).concurrent)
        assertEquals(2,adaptiveAgentAllocation(2,plentiful).concurrent)
        assertEquals(1,adaptiveAgentAllocation(4,plentiful.copy(processors=1)).concurrent)
        assertEquals(2,adaptiveAgentAllocation(4,plentiful.copy(availableMemoryMiB=600)).concurrent)
        assertEquals(1,adaptiveAgentAllocation(4,plentiful.copy(availableMemoryMiB=200)).concurrent)
        assertEquals(1,adaptiveAgentAllocation(4,plentiful.copy(lowMemory=true)).concurrent)
        assertEquals(1,adaptiveAgentAllocation(4,plentiful.copy(batterySaver=true)).concurrent)
        assertEquals(1,adaptiveAgentAllocation(4,plentiful.copy(batteryPercent=20,charging=false)).concurrent)
    }
}
