package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class UnifiedProjectHealthTest{
    private val files=mapOf("src/Main.kt" to "class Main { /* TODO fix */ }","src/main/AndroidManifest.xml" to "<application android:debuggable=\"true\"/>")
    private val contract="matching"
    private val results=mapOf(HealthCheckKind.Build to true,HealthCheckKind.Tests to false)
    private fun evidence(at:Long,source:String,check:String=contract,stable:Boolean=true,checks:Map<HealthCheckKind,Boolean> = results)=HealthSample(at,source,check,2,0,0,checks,stable)
    @Test fun stableSourceContractAndHistoricalReliability(){
        val id=sourceFingerprint(files)
        val current=evidence(3,id)
        val historical=evidence(2,"older",checks=mapOf(HealthCheckKind.Build to false,HealthCheckKind.Tests to true))
        val unproven=evidence(4,id,stable=false)
        val different=evidence(5,id,check="different")
        val mark=unifiedHealth(files,listOf(current,historical,unproven,different),contract,6)
        assertEquals(results,mark.currentChecks)
        assertEquals(2,mark.buildRuns);assertEquals(1,mark.buildPassed)
        assertEquals(2,mark.testRuns);assertEquals(1,mark.testPassed)
        assertEquals(1,mark.securityHigh)
        assertEquals(mark,readUnifiedHealth(appendUnifiedHealth(null,mark)).first())
        val changed=unifiedHealth(files+("src/New.kt" to "class New"),listOf(current),contract,7)
        assertTrue(changed.currentChecks.isEmpty())
        assertEquals(1,changed.buildRuns)
    }
    @Test fun oldHealthRecordsDoNotAssertStableSource(){
        val sample=evidence(3,sourceFingerprint(files),stable=false)
        assertFalse(readHealth(encodeHealth(listOf(sample))).first().stableSource)
    }
}
