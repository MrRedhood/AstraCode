package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class OfflineReleaseReceiptTest{
    @Test fun exactWorkflowReceiptCannotSignChangedOrIncompleteSource(){
        val head="a".repeat(40);val source="b".repeat(64)
        val receipt=mapOf("phase" to "COMPLETED","head" to head,"verifiedSource" to source,
            "actions" to "GIT_CHECKPOINT,CHECK,GRADLE_TEST,GRADLE_APK")
        assertTrue(verifiedOfflineReleaseWorkflow(receipt,head,source))
        assertFalse(verifiedOfflineReleaseWorkflow(receipt,head,"c".repeat(64)))
        assertFalse(verifiedOfflineReleaseWorkflow(receipt,"d".repeat(40),source))
        assertFalse(verifiedOfflineReleaseWorkflow(receipt+("actions" to "CHECK,GIT_CHECKPOINT,GRADLE_TEST,GRADLE_APK"),head,source))
        assertFalse(verifiedOfflineReleaseWorkflow(receipt+("phase" to "FAILED"),head,source))
        assertFalse(verifiedOfflineReleaseWorkflow(receipt+("actions" to "GIT_CHECKPOINT,CHECK,GRADLE_APK"),head,source))
    }
}
