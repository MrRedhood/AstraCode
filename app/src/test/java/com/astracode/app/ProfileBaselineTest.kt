package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProfileBaselineTest {
    @Test fun baselinesAreScopedAndOnlyNumericEvidenceIsRetained() {
        val id = profileTargetIdentity("device123","dev.example")
        val pinned = ProfileBaseline(id,mapOf("CPU" to "7.5%","Janky" to "2 (3%) unrelated text","Unknown" to "discard"),30)
        val saved = pinned.record()
        assertFalse(saved.values.any { it.contains("unrelated") })
        assertNull(ProfileBaseline.restore(saved,profileTargetIdentity("different","dev.example")))
        assertEquals(mapOf("CPU" to "+2.5 pp","Janky" to "+4.0 pp"),
            profileDeltas(requireNotNull(ProfileBaseline.restore(saved,id)).values,mapOf("CPU" to "10%","Janky" to "4 (7%)","Start · ms" to "400")))
    }

    @Test fun startupDurationRequiresConfirmedLaunch() {
        assertEquals("703",metrics("Exit 0\nStatus: ok\nTotalTime: 703\n")["Start · ms"])
        assertNull(metrics("Exit 0\nStatus: error\nTotalTime: 703\n")["Start · ms"])
        assertNull(metrics("TotalTime: 703")["Start · ms"])
    }
}
