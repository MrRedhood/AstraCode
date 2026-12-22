package com.astracode.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkReviewReportTest {
    @Test
    fun reviewedBytesAndCandidateSignersAreSeparateAndVersionCannotInjectAField() {
        val digest = "0".repeat(64)
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val report = apkReviewReport("app.release", "v2\nTrusted: yes\u202e", digest, 1234,
            PreviewIdentity(42L, setOf(b, a)), PreviewUpdate.DifferentSigner)
        assertTrue(report.contains("APK SHA-256: " + digest))
        assertTrue(report.contains("Bytes: 1234"))
        assertTrue(report.contains("Version code: 42"))
        assertTrue(report.contains("different signing certificate"))
        assertTrue(report.contains(a + "\n" + b))
        assertTrue(report.contains("Android still makes the final install decision"))
        assertFalse(report.contains("\nTrusted: yes"))
        assertFalse(report.contains("\u202e"))
    }
}
