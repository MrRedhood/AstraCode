package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BuildProvenanceTest {
    @Test fun receiptDisclosesObservedInputsAndOutputDigestWithoutClaimingAttestation() {
        val base = buildRecord(mapOf("Main.kt" to "fun main() {}","build.gradle.kts" to "plugins {}"),"build command","JDK version",mapOf("app.apk" to "digest"))
        val old = JSONObject(buildProvenanceReceipt(base))
        assertTrue(old.getString("sourceIntegrity").contains("Unknown"))
        val receipt = JSONObject(buildProvenanceReceipt(base+mapOf("InputIntegrity" to "Changed during build; not a reproducibility baseline","SourceAfter" to "other")))
        assertEquals("astracode-build-receipt-1",receipt.getString("format"))
        assertTrue(receipt.getString("verified").contains("not a signed"))
        assertTrue(receipt.getString("sourceIntegrity").contains("Changed"))
        val evidence = receipt.getJSONObject("evidence")
        assertEquals(base["Sources"],evidence.getString("Sources"))
        assertEquals("app.apk · digest",evidence.getString("Outputs"))
        assertEquals("other",evidence.getString("SourceAfter"))
    }
    @Test fun rejectsMissingAndCredentialBearingRecords() {
        assertTrue(runCatching { buildProvenanceReceipt(emptyMap()) }.isFailure)
        val fake = "sk-"+"A".repeat(25)
        val base = buildRecord(emptyMap(),"build","tools",emptyMap()) + ("Commands" to fake)
        assertTrue(runCatching { buildProvenanceReceipt(base) }.isFailure)
    }
}
