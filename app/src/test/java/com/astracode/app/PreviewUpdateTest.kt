package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewUpdateTest {
    @Test fun matchesCurrentSignersAndChecksVersionCode() {
        val installed = PreviewIdentity(20, setOf("first"))
        assertEquals(PreviewUpdate.NoVisibleInstall, previewUpdate(installed, null))
        assertEquals(PreviewUpdate.SameSigner, previewUpdate(PreviewIdentity(21, setOf("first")), installed))
        assertTrue(previewUpdate(PreviewIdentity(19, setOf("first")), installed).blocked)
        assertTrue(previewUpdate(PreviewIdentity(21, setOf("wrong")), installed).blocked)
    }

    @Test fun leavesActualRotationApprovalToAndroidAndDoesNotMatchPartialSignerSets() {
        val existing = PreviewIdentity(20, setOf("old"))
        val next = PreviewIdentity(21, setOf("new"), setOf("old", "new"))
        assertEquals(PreviewUpdate.PossibleRotation, previewUpdate(next, existing))
        assertFalse(previewUpdate(next, existing).blocked)
        assertEquals(PreviewUpdate.DifferentSigner, previewUpdate(next, PreviewIdentity(20, setOf("old", "other"))))
        assertEquals(PreviewUpdate.UnknownSigner, previewUpdate(next.copy(signers = emptySet()), existing))
    }
}
