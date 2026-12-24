package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
class SafeLocalAuditTest{
    @Test fun resourceConstraintsStopUnsafeScheduledWork(){
        val okay=SafeAuditResource(false,false,80,0,128L*1024*1024)
        assertNull(safeAuditResourceBlock(okay))
        assertNotNull(safeAuditResourceBlock(okay.copy(memoryLow=true)))
        assertNotNull(safeAuditResourceBlock(okay.copy(powerSave=true)))
        assertNotNull(safeAuditResourceBlock(okay.copy(battery=10)))
        assertNotNull(safeAuditResourceBlock(okay.copy(thermal=3)))
        assertNotNull(safeAuditResourceBlock(okay.copy(freeBytes=1024)))
    }
    @Test fun sourceScanProducesOnlyEvidenceAndSuggestedTests(){
        val old=OfflineTestBaseline.from(mapOf("a.py" to "old")).hashes
        val result=computeSafeLocalAudit(mapOf("a.py" to "new","data.json" to "{bad","readme.txt" to "same","copy.txt" to "same"),old)
        assertTrue(result.report.contains("data.json"))
        assertTrue(result.report.contains("Exact duplicate eligible-text groups: 1"))
        assertTrue(result.report.contains("python -m unittest discover"))
        assertTrue(result.report.contains("not executed"))
        assertFalse(result.report.contains("{bad"))
        assertEquals(4,result.hashes.size)
    }
}
