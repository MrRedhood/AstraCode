package com.astracode.connectors

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityOperationEvidenceTest {
    @Test fun transientDiffNeverEntersStoredActionPages() {
        val event = MessageActivity(ActivityKind.EDITED,"Main.kt",changePreview="private source preview")
        assertEquals("private source preview",event.safe().changePreview)
        val stored = MessageActivity.encode(listOf(event))
        assertFalse(stored.contains("private source preview"))
        assertNull(MessageActivity.decode(stored).single().changePreview)
        assertNull(event.copy(succeeded=false).safe().changePreview)
    }
    @Test fun persistedSkillOperationsKeepLabelAndElapsedTime() {
        val skill = MessageActivity(ActivityKind.OTHER, "Compose previews", 41, operationLabel = "Read skill")
        assertEquals(skill, MessageActivity.decode(MessageActivity.encode(listOf(skill))).single())
    }

    @Test fun legacyRowsAndUnsafeLabelsDoNotPolluteActivityDetails() {
        val old = """[{"kind":"OTHER","detail":"Tool","ms":-1,"ok":true}]"""
        assertNull(MessageActivity.decode(old).single().operationLabel)
        val output = MessageActivity(ActivityKind.OTHER, "Example", operationLabel = "tool\ncommand")
        assertNull(MessageActivity.decode(MessageActivity.encode(listOf(output))).single().operationLabel)
    }

    @Test fun deniedPolicyDecisionNeverDecodesAsSuccessfulOrRetainsAnOldPath() {
        val denied = MessageActivity(ActivityKind.MOVED,"Approval declined",succeeded = true,
            previousPath = "never-record-this-path.kt", operationLabel = "Move file",
            policyDecision = ToolPolicyDecision.Declined)
        val restored = MessageActivity.decode(MessageActivity.encode(listOf(denied))).single()
        org.junit.Assert.assertFalse(restored.succeeded)
        assertNull(restored.previousPath)
        assertEquals(ToolPolicyDecision.Declined,restored.policyDecision)
    }
}
