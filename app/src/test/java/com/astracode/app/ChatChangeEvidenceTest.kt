package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import org.junit.Assert.*
import org.junit.Test

class ChatChangeEvidenceTest {
    @Test fun countsActualChangeOutcomesWithoutBelievingModelNarrationOrExitLabels() {
        val noise = listOf(
            MessageActivity(ActivityKind.SUMMARY,"Built and verified all 100 tests",null,true),
            MessageActivity(ActivityKind.COMMAND,"Exit 0",5,true),
        )
        assertNull(changeEvidence(noise))
        val good = MessageActivity(ActivityKind.MOVED,"src/Next.kt",15,true,previousPath = "src/Old.kt")
        val failed = MessageActivity(ActivityKind.EDITED,"src/B.kt",null,false)
        assertEquals(ChangeEvidence(1,1),changeEvidence(noise + good + failed))
        assertEquals("No successful changes recorded",requireNotNull(changeEvidence(listOf(failed))).description)
    }
}
