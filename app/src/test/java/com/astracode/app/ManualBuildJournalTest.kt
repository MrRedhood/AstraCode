package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ManualBuildJournalTest {
    @Test fun exactReceiptRoundtripAndHonestComparison(){
        val first=ManualBuildReceipt("a",listOf(":app:assembleDebug"),1,ManualBuildPhase.SUCCEEDED,100,0,0,"a".repeat(64),"a".repeat(64),listOf(ManualArtifactEvidence("app.apk","b".repeat(64),10)))
        val second=first.copy(id="b",at=2,elapsed=150,before="c".repeat(64),after="d".repeat(64))
        assertEquals(first,ManualBuildReceipt.decode(first.encode()))
        assertTrue(comparisonManualBuild(second,first).contains("+50 ms"))
        assertTrue(comparisonManualBuild(second,first).contains("1 matching output SHA"))
        assertEquals("Eligible saved sources changed",second.sourceRelation)
        assertFalse(first.encode().contains("console"))
        assertFalse(runCatching{first.copy(tasks=listOf("assemble;touch bad"))}.isSuccess)
        assertFalse(runCatching{first.copy(exit=1)}.isSuccess)
    }
    @Test fun aiRepairDraftUsesBoundedParsedEvidenceNotRawLog(){
        val issue=com.astracode.buildengine.BuildDiagnostic("src/Main.kt",12,4,com.astracode.buildengine.BuildDiagnosticSeverity.ERROR,
            "Unresolved reference: Example","RAW_BUILD_OUTPUT_SHOULD_NOT_LEAK")
        val draft=compactBuildRepairBrief(listOf(":app:assembleDebug"),listOf(issue,issue,issue.copy(path="../outside.kt")))
        assertNotNull(draft)
        assertTrue(draft!!.contains("src/Main.kt:12:4"))
        assertTrue(draft.contains(":app:assembleDebug"))
        assertFalse(draft.contains("RAW_BUILD_OUTPUT_SHOULD_NOT_LEAK"))
        assertFalse(draft.contains("../outside.kt"))
        assertEquals(1,Regex("src/Main.kt:12:4").findAll(draft).count())
        assertNull(compactBuildRepairBrief(emptyList(),emptyList()))
    }
    @Test fun interruptedReceiptDoesNotImplySuccessOrReplay(){
        val active=ManualBuildReceipt("running",listOf("assembleDebug"),1)
        assertEquals(ManualBuildPhase.STARTED,recoveredManualBuild(active,setOf(active.id)).phase)
        assertEquals(ManualBuildPhase.INTERRUPTED,recoveredManualBuild(active,emptySet()).phase)
        assertTrue(recoveredManualBuild(active,emptySet()).artifacts.isEmpty())
    }
}
