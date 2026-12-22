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
}
