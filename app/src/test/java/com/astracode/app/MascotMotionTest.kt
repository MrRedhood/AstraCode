package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import org.junit.Assert.*
import org.junit.Test

class MascotMotionTest {
    @Test fun aReplyOrOrdinaryStatusDoesNotCertifyExecutedWork() {
        val ordinary = MessageActivity(ActivityKind.OTHER, "Build complete")
        val command = MessageActivity(ActivityKind.COMMAND, "Verified build", succeeded = true)
        val failed = MessageActivity(ActivityKind.EDITED, "Rejected", succeeded = false)
        assertFalse(hasVerifiedMascotOutcome(emptyList()))
        assertFalse(hasVerifiedMascotOutcome(listOf(ordinary)))
        assertTrue(hasVerifiedMascotOutcome(listOf(command)))
        assertFalse(hasVerifiedMascotOutcome(listOf(command, failed)))
    }

    @Test fun idleNeverSimulatesAConfirmedOutcome() {
        val success = setOf(MascotPose.Success, MascotPose.Glow, MascotPose.Proud, MascotPose.Dance, MascotPose.Spin)
        assertTrue(mascotIdlePoses.none { it in success })
        assertEquals(mascotIdlePoses.size, mascotIdlePoses.toSet().size)
        repeat(10) { assertEquals(MascotPose.Blink, verifiedCelebration(false, it)) }
        assertEquals(success, (0..4).map { verifiedCelebration(true, it) }.toSet())
    }

    @Test fun existingToolActivityMapsToDistinctLocalPoses() {
        val work = listOf(Expression.Reading, Expression.Coding, Expression.Scanning, Expression.Thinking,
            Expression.Idea, Expression.Terminal, Expression.Team, Expression.Building, Expression.Confused)
        assertEquals(work.size, work.map(::mascotPoseFor).toSet().size)
        assertEquals(MascotPose.Build, mascotPoseFor(Expression.Building))
        assertEquals(MascotPose.Success, mascotPoseFor(Expression.Happy))
    }
}
