package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class IdlePoseSequenceTest {
    @Test fun safeCustomBeatsPersistAndCanBeReordered() {
        val beats = listOf(IdlePoseBeat(MascotPose.Yawn),IdlePoseBeat(MascotPose.Wave,4700))
        val reordered = moveIdlePoseBeat(beats,1,-1)
        assertEquals(beats.reversed(),reordered)
        assertEquals(reordered,idlePoseSequenceDecode(idlePoseSequenceEncode(reordered)))
        assertEquals(beats,moveIdlePoseBeat(beats,0,-1))
    }

    @Test fun noCustomIdleScriptCanImplyVerifiedSuccessOrUseUnsafeTiming() {
        for (input in listOf("Success:3300","Build:3300","Wave:500000","Wave:3300;","Wave:-1")) {
            assertEquals(defaultIdlePoseSequence,idlePoseSequenceDecode(input))
        }
        assertTrue(runCatching { idlePoseSequenceEncode(emptyList()) }.isFailure)
    }
}
