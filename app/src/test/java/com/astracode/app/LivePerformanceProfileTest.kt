package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class LivePerformanceProfileTest{
    @Test fun actualMetricsAndCounterReset(){
        fun sample(at:Long,frames:Int,pid:Int=123)=parseLiveProfile("""ASTRA_PROFILE_PID:$pid
TOTAL PSS: 8192
TOTAL RSS: 16384
Total frames rendered: $frames
Janky frames: 3 (4%)
90th percentile: 16ms
99th percentile: 25ms
12.5% 123/demo: 10% user
""",at)
        val a=sample(100,10);val b=sample(2200,16)
        assertEquals(12.5,a.values["CPU"]!!,0.0)
        assertEquals(8192.0,a.values["PSS KiB"]!!,0.0)
        val trace=LiveProfileTrace("target",1,listOf(a,b))
        assertEquals(6.0,trace.counterDelta("Frames")!!,0.0)
        assertEquals(trace,LiveProfileTrace.decode(trace.encode()))
        assertNull(LiveProfileTrace("target",1,listOf(a,sample(2200,5))).counterDelta("Frames"))
        assertTrue(runCatching{LiveProfileTrace("target",1,listOf(a,sample(2200,16,999)))}.isFailure)
        assertTrue(runCatching{parseLiveProfile("TOTAL PSS: 100",0)}.isFailure)
    }
}
