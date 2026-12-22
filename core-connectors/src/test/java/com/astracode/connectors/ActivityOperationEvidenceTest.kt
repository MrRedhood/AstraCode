package com.astracode.connectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityOperationEvidenceTest {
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
